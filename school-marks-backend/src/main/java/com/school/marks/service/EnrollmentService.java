package com.school.marks.service;

import com.school.marks.model.ClassRoom;
import com.school.marks.model.Student;
import com.school.marks.model.StudentEnrollment;
import com.school.marks.model.StudentEnrollment.Outcome;
import com.school.marks.repository.StudentEnrollmentRepository;
import com.school.marks.repository.StudentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Keeps students.class_id / status and the enrollment history in step.
 * Every change to who is in which class goes through here.
 */
@Service
@RequiredArgsConstructor
public class EnrollmentService {

    private static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");

    private final StudentEnrollmentRepository enrollmentRepository;
    private final StudentRepository studentRepository;

    public static LocalDate today() {
        return LocalDate.now(NAIROBI);
    }

    // ── Who belongs on a class's lists ────────────────────────────

    /**
     * The students who belong on a report or marklist for this class:
     * everyone enrolled in it who did not leave, plus leavers who have
     * marks in the exam(s) being printed, plus (defensively) anyone with
     * marks in those exams even without an enrollment row.
     * Sorted by last name, then first name.
     */
    @Transactional(readOnly = true)
    public List<Student> rosterFor(Long classId, Set<Long> studentIdsWithMarks) {
        Map<Long, Student> roster = new LinkedHashMap<>();
        for (StudentEnrollment e : enrollmentRepository.findByClassIdWithStudent(classId)) {
            Long id = e.getStudent().getStudentId();
            if (e.getOutcome() != Outcome.LEFT || studentIdsWithMarks.contains(id)) {
                roster.put(id, e.getStudent());
            }
        }
        Set<Long> missing = new HashSet<>(studentIdsWithMarks);
        missing.removeAll(roster.keySet());
        if (!missing.isEmpty()) {
            studentRepository.findAllById(missing).forEach(s -> roster.put(s.getStudentId(), s));
        }
        List<Student> list = new ArrayList<>(roster.values());
        list.sort(Comparator.comparing((Student s) -> s.getLastName().toLowerCase())
                .thenComparing(s -> s.getFirstName().toLowerCase()));
        return list;
    }

    /** Everyone ever enrolled in this class, any outcome, sorted by name. */
    @Transactional(readOnly = true)
    public List<Student> everyoneIn(Long classId) {
        List<Student> list = new ArrayList<>(enrollmentRepository.findByClassIdWithStudent(classId).stream()
                .map(StudentEnrollment::getStudent).toList());
        list.sort(Comparator.comparing((Student s) -> s.getLastName().toLowerCase())
                .thenComparing(s -> s.getFirstName().toLowerCase()));
        return list;
    }

    /** Throws if any of these students was never enrolled in the class. */
    @Transactional(readOnly = true)
    public void requireEnrolled(Long classId, Map<Long, Student> students, String classLabel) {
        Set<Long> enrolled = new HashSet<>(enrollmentRepository.findEnrolledStudentIds(classId, students.keySet()));
        for (Student s : students.values()) {
            if (!enrolled.contains(s.getStudentId())) {
                throw new IllegalArgumentException(s.getFullName() + " was not in " + classLabel + ".");
            }
        }
    }

    // ── Lifecycle changes ─────────────────────────────────────────

    /** A newly admitted student starts an enrollment in their class today. */
    @Transactional
    public StudentEnrollment enrollNew(Student student, ClassRoom classRoom) {
        return enrollmentRepository.save(StudentEnrollment.builder()
                .student(student)
                .classRoom(classRoom)
                .academicYear(classRoom.getAcademicYear())
                .startDate(today())
                .outcome(Outcome.IN_PROGRESS)
                .build());
    }

    /** Student leaves the school today: status LEFT, enrollment closed. */
    @Transactional
    public void markLeft(Student student) {
        student.setStatus(Student.Status.LEFT);
        studentRepository.save(student);
        enrollmentRepository.findByStudent_StudentIdAndOutcome(student.getStudentId(), Outcome.IN_PROGRESS)
                .ifPresent(e -> {
                    e.setOutcome(Outcome.LEFT);
                    e.setEndDate(today());
                    enrollmentRepository.save(e);
                });
    }

    /**
     * Undo a leaving recorded by mistake. Only possible within the current
     * year: a student who left in an earlier year must be re-admitted.
     */
    @Transactional
    public void reactivate(Student student, String currentYear) {
        if (student.getStatus() == Student.Status.GRADUATED) {
            throw new IllegalArgumentException(student.getFullName()
                    + " has graduated and cannot be reactivated.");
        }
        StudentEnrollment e = enrollmentRepository
                .findByStudent_StudentIdAndAcademicYear(student.getStudentId(), currentYear)
                .orElseThrow(() -> new IllegalArgumentException(student.getFullName()
                        + " left in an earlier year. Re-admit them into a " + currentYear + " class instead."));
        if (e.getOutcome() == Outcome.LEFT) {
            e.setOutcome(Outcome.IN_PROGRESS);
            e.setEndDate(null);
            enrollmentRepository.save(e);
        }
        student.setStatus(Student.Status.ACTIVE);
        studentRepository.save(student);
    }
}
