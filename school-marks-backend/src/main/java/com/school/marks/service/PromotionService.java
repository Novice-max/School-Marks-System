package com.school.marks.service;

import com.school.marks.model.*;
import com.school.marks.model.StudentEnrollment.Outcome;
import com.school.marks.repository.*;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Year-end promotion. Superadmin only (see SuperAdminController).
 *
 *   preview()  read-only: what would happen, and anything that blocks it
 *   run()      one transaction: create next year's classes, move every
 *              in-progress student up one grade, graduate Grade 9,
 *              close the current year and open the next
 *   undo()     reverse run(), allowed only until anything happens in
 *              the new year (a mark, exam, assignment or new student)
 *
 * The school does not hold students back (CBE), so there is no repeat
 * option here. A one-off case is a superadmin correction afterwards.
 */
@Service
@RequiredArgsConstructor
public class PromotionService {

    public static final int FINAL_GRADE = 9;

    private final AcademicYearRepository yearRepository;
    private final ClassRoomRepository classRoomRepository;
    private final StudentEnrollmentRepository enrollmentRepository;
    private final StudentRepository studentRepository;
    private final ExamRepository examRepository;
    private final TeacherSubjectAssignmentRepository assignmentRepository;
    private final AuditService auditService;
    private final StaffService staffService;
    private final EntityManager em;

    // ── Results ───────────────────────────────────────────────────

    public record ClassMove(Long fromClassId, String fromClass, int gradeLevel, int students,
                            String action, String toClass, boolean toClassExists) {}

    public record Preview(String fromYear, String toYear, List<ClassMove> moves,
                          int toPromote, int toGraduate, int leftThisYear,
                          int classesToCreate, List<String> blockers, boolean canRun) {}

    public record Result(String fromYear, String toYear, int promoted, int graduated,
                         int classesCreated) {}

    public record UndoStatus(boolean canUndo, String fromYear, String toYear, List<String> reasons) {}

    // ── Preview ───────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public Preview preview() {
        AcademicYear current = yearRepository.findByIsCurrentTrue()
                .orElseThrow(() -> new NoSuchElementException("No current academic year is set"));
        String from = current.getAcademicYear();
        String to = nextYear(from);

        List<String> blockers = new ArrayList<>();
        if (current.isClosed()) blockers.add("Academic year " + from + " is already closed.");
        if (enrollmentRepository.countByAcademicYear(to) > 0)
            blockers.add("Students are already enrolled in " + to + ". Promotion has already run.");

        List<ClassRoom> fromClasses = sortByGrade(classRoomRepository.findByAcademicYear(from));
        if (fromClasses.isEmpty()) blockers.add("There are no " + from + " classes.");
        // A year that was never taught can't be closed. This is also what stops a
        // second promotion straight after the first (the new year has no exams yet).
        boolean anyExam = fromClasses.stream()
                .anyMatch(c -> !examRepository.findByClassRoom_ClassId(c.getClassId()).isEmpty());
        if (!fromClasses.isEmpty() && !anyExam)
            blockers.add(from + " has no exams yet. A year can only be closed after it has been taught.");

        Map<Integer, ClassRoom> toByGrade = byGrade(classRoomRepository.findByAcademicYear(to));
        List<StudentEnrollment> inProgress = enrollmentRepository.findByYearAndOutcome(from, Outcome.IN_PROGRESS);
        Map<Long, Integer> countByClass = new HashMap<>();
        for (StudentEnrollment e : inProgress) countByClass.merge(e.getClassRoom().getClassId(), 1, Integer::sum);

        // Every in-progress student must be in one of this year's classes
        long stray = inProgress.stream().filter(e -> !from.equals(e.getClassRoom().getAcademicYear())).count();
        if (stray > 0) blockers.add(stray + " in-progress enrollment(s) point at a class from another year.");

        List<ClassMove> moves = new ArrayList<>();
        int promote = 0, graduate = 0;
        for (ClassRoom c : fromClasses) {
            int n = countByClass.getOrDefault(c.getClassId(), 0);
            if (c.getGradeLevel() >= FINAL_GRADE) {
                moves.add(new ClassMove(c.getClassId(), c.getDisplayName(), c.getGradeLevel(), n,
                        "GRADUATE", null, false));
                graduate += n;
            } else {
                int g = c.getGradeLevel() + 1;
                ClassRoom target = toByGrade.get(g);
                moves.add(new ClassMove(c.getClassId(), c.getDisplayName(), c.getGradeLevel(), n,
                        "PROMOTE", displayName(g) + " " + to, target != null));
                promote += n;
            }
        }
        int toCreate = (int) fromClasses.stream().filter(c -> !toByGrade.containsKey(c.getGradeLevel())).count();
        int left = (int) enrollmentRepository.findAll().stream()
                .filter(e -> from.equals(e.getAcademicYear()) && e.getOutcome() == Outcome.LEFT).count();

        return new Preview(from, to, moves, promote, graduate, left, toCreate, blockers, blockers.isEmpty());
    }

    // ── Run ───────────────────────────────────────────────────────

    @Transactional
    public Result run(String expectedFromYear, String username) {
        Preview p = preview();
        if (!p.canRun()) throw new IllegalStateException("Promotion blocked: " + String.join(" ", p.blockers()));
        // The screen must confirm the year it showed, so a stale page can't promote twice
        if (!p.fromYear().equals(expectedFromYear))
            throw new IllegalStateException("The current year is " + p.fromYear() + ", not " + expectedFromYear + ". Reload the page.");

        String from = p.fromYear(), to = p.toYear();
        LocalDate today = EnrollmentService.today();
        LocalDate newYearStart = LocalDate.of(Integer.parseInt(to), 1, 1);

        // 1. Next year exists (OPEN, not current yet)
        AcademicYear next = yearRepository.findById(to)
                .orElseGet(() -> yearRepository.save(AcademicYear.builder().academicYear(to).build()));

        // 2. Next year's classes mirror this year's (same grades, same level types, no class teacher yet)
        Map<Integer, ClassRoom> toByGrade = byGrade(classRoomRepository.findByAcademicYear(to));
        int created = 0;
        for (ClassRoom c : sortByGrade(classRoomRepository.findByAcademicYear(from))) {
            if (!toByGrade.containsKey(c.getGradeLevel())) {
                ClassRoom nc = classRoomRepository.save(ClassRoom.builder()
                        .gradeLevel(c.getGradeLevel()).levelType(c.getLevelType()).academicYear(to).build());
                toByGrade.put(nc.getGradeLevel(), nc);
                created++;
            }
        }

        // 3. Move every in-progress student
        int promoted = 0, graduated = 0;
        for (StudentEnrollment e : enrollmentRepository.findByYearAndOutcome(from, Outcome.IN_PROGRESS)) {
            Student s = e.getStudent();
            e.setEndDate(today);
            if (e.getClassRoom().getGradeLevel() >= FINAL_GRADE) {
                e.setOutcome(Outcome.GRADUATED);
                s.setStatus(Student.Status.GRADUATED);   // stays in their Grade 9 class, as history
                graduated++;
            } else {
                e.setOutcome(Outcome.PROMOTED);
                // Close the old enrollment in the database BEFORE opening the new one:
                // only one IN_PROGRESS enrollment per student is allowed, and Hibernate
                // would otherwise write the insert before the update.
                enrollmentRepository.saveAndFlush(e);
                ClassRoom target = toByGrade.get(e.getClassRoom().getGradeLevel() + 1);
                enrollmentRepository.save(StudentEnrollment.builder()
                        .student(s).classRoom(target).academicYear(to)
                        .startDate(newYearStart).outcome(Outcome.IN_PROGRESS).build());
                s.setClassRoom(target);
                promoted++;
            }
            enrollmentRepository.save(e);
            studentRepository.save(s);
        }

        // 4. Close this year, make next year current (two steps: only one row may be current)
        AcademicYear current = yearRepository.findById(from).orElseThrow();
        current.setIsCurrent(false);
        current.setStatus(AcademicYear.Status.CLOSED);
        current.setClosedAt(OffsetDateTime.now());
        current.setClosedBy(username);
        yearRepository.saveAndFlush(current);
        next.setIsCurrent(true);
        yearRepository.saveAndFlush(next);
        staffService.carryHeadteacher(from, to);   // same head carries on into the new year

        auditService.record(AuditService.STUDENTS, "PROMOTION", "academic_years", null,
                "Year-end promotion " + from + " → " + to + ": " + promoted + " promoted, "
                        + graduated + " graduated, " + created + " classes created, " + from + " closed");
        return new Result(from, to, promoted, graduated, created);
    }

    // ── Undo ──────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public UndoStatus undoStatus() {
        AcademicYear current = yearRepository.findByIsCurrentTrue().orElse(null);
        if (current == null) return new UndoStatus(false, null, null, List.of("No current academic year."));
        String to = current.getAcademicYear();
        String from = previousYear(to);
        List<String> reasons = new ArrayList<>();

        AcademicYear prev = yearRepository.findById(from).orElse(null);
        if (prev == null || !prev.isClosed()) reasons.add("There is no promotion to undo.");

        List<ClassRoom> toClasses = classRoomRepository.findByAcademicYear(to);
        List<Long> toIds = toClasses.stream().map(ClassRoom::getClassId).toList();
        if (!toIds.isEmpty()) {
            long exams = examRepository.findAll().stream()
                    .filter(x -> toIds.contains(x.getClassRoom().getClassId())).count();
            if (exams > 0) reasons.add(exams + " exam(s) already exist in " + to + ".");
            long assignments = assignmentRepository.findAll().stream()
                    .filter(a -> to.equals(a.getAcademicYear())).count();
            if (assignments > 0) reasons.add(assignments + " teacher assignment(s) already exist in " + to + ".");
        }
        // A student admitted straight into the new year has no previous-year enrollment to return to
        long admitted = enrollmentRepository.findAll().stream()
                .filter(e -> to.equals(e.getAcademicYear()))
                .filter(e -> enrollmentRepository.findByStudent_StudentIdAndAcademicYear(e.getStudent().getStudentId(), from).isEmpty())
                .count();
        if (admitted > 0) reasons.add(admitted + " student(s) were admitted directly into " + to + ".");
        long leftSince = enrollmentRepository.findAll().stream()
                .filter(e -> to.equals(e.getAcademicYear()) && e.getOutcome() == Outcome.LEFT).count();
        if (leftSince > 0) reasons.add(leftSince + " student(s) have been recorded as leaving in " + to + ".");

        return new UndoStatus(reasons.isEmpty(), from, to, reasons);
    }

    @Transactional
    public Result undo(String expectedToYear, String username) {
        UndoStatus st = undoStatus();
        if (!st.canUndo()) throw new IllegalStateException("Cannot undo: " + String.join(" ", st.reasons()));
        if (!st.toYear().equals(expectedToYear))
            throw new IllegalStateException("The current year is " + st.toYear() + ", not " + expectedToYear + ". Reload the page.");
        String from = st.fromYear(), to = st.toYear();

        // 1. Students back to their previous-year class; reopen those enrollments
        Map<Long, StudentEnrollment> prevByStudent = new HashMap<>();
        for (StudentEnrollment e : enrollmentRepository.findAll())
            if (from.equals(e.getAcademicYear())) prevByStudent.put(e.getStudent().getStudentId(), e);

        int promoted = 0, graduated = 0;
        List<StudentEnrollment> toDelete = new ArrayList<>();
        for (StudentEnrollment e : enrollmentRepository.findAll()) {
            if (!to.equals(e.getAcademicYear())) continue;
            StudentEnrollment prev = prevByStudent.get(e.getStudent().getStudentId());
            Student s = e.getStudent();
            s.setClassRoom(prev.getClassRoom());
            s.setStatus(Student.Status.ACTIVE);
            studentRepository.save(s);
            toDelete.add(e);
        }
        enrollmentRepository.deleteAll(toDelete);
        em.flush(); // new-year enrollments gone before old ones reopen (same one-open rule)
        for (StudentEnrollment prev : prevByStudent.values()) {
            if (prev.getOutcome() == Outcome.PROMOTED || prev.getOutcome() == Outcome.GRADUATED) {
                if (prev.getOutcome() == Outcome.GRADUATED) {
                    prev.getStudent().setStatus(Student.Status.ACTIVE);
                    studentRepository.save(prev.getStudent());
                    graduated++;
                } else promoted++;
                prev.setOutcome(Outcome.IN_PROGRESS);
                prev.setEndDate(null);
                enrollmentRepository.save(prev);
            }
        }
        em.flush();

        // 2. Remove the new year's (empty) classes and the year itself; reopen the old year
        staffService.clearYear(to);
        classRoomRepository.deleteAll(classRoomRepository.findByAcademicYear(to));
        AcademicYear next = yearRepository.findById(to).orElseThrow();
        next.setIsCurrent(false);
        yearRepository.saveAndFlush(next);
        yearRepository.delete(next);
        em.flush();
        AcademicYear prevYear = yearRepository.findById(from).orElseThrow();
        prevYear.setStatus(AcademicYear.Status.OPEN);
        prevYear.setIsCurrent(true);
        prevYear.setClosedAt(null);
        prevYear.setClosedBy(null);
        yearRepository.save(prevYear);

        auditService.record(AuditService.STUDENTS, "PROMOTION_UNDO", "academic_years", null,
                "Undid promotion " + from + " → " + to + ": " + promoted + " students returned, "
                        + graduated + " graduations reversed, " + from + " reopened");
        return new Result(from, to, promoted, graduated, 0);
    }

    // ── Helpers ───────────────────────────────────────────────────

    static String nextYear(String y) { return String.valueOf(Integer.parseInt(y) + 1); }
    static String previousYear(String y) { return String.valueOf(Integer.parseInt(y) - 1); }

    private static List<ClassRoom> sortByGrade(List<ClassRoom> cs) {
        List<ClassRoom> l = new ArrayList<>(cs);
        l.sort(Comparator.comparingInt(ClassRoom::getGradeLevel));
        return l;
    }

    private static Map<Integer, ClassRoom> byGrade(List<ClassRoom> cs) {
        Map<Integer, ClassRoom> m = new HashMap<>();
        for (ClassRoom c : cs) m.putIfAbsent(c.getGradeLevel(), c);
        return m;
    }

    private static String displayName(int g) {
        return ClassRoom.builder().gradeLevel(g).build().getDisplayName();
    }
}
