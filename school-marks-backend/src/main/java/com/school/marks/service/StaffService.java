package com.school.marks.service;

import com.school.marks.model.*;
import com.school.marks.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Class teachers and headteachers, recorded PER TERM so documents keep the
 * names of whoever held the post that term. All staffing changes go through here.
 *
 * Changing term T also updates the later terms that were still a continuation
 * of term T (same person, or empty) — so setting Term 1 in January fills the
 * year, and replacing someone in Term 2 leaves Term 1 untouched.
 */
@Service
@RequiredArgsConstructor
public class StaffService {

    public static final int TERMS = 3;

    private final ClassTeacherTermRepository classTeacherTerms;
    private final HeadteacherTermRepository headteacherTerms;
    private final ClassRoomRepository classRoomRepository;
    private final TeacherRepository teacherRepository;
    private final UserRepository userRepository;
    private final AuditService audit;

    /** "Tr. Mary Wanjiru" — how names print beside signatures. */
    public static String titled(Teacher t) {
        return t == null ? null : "Tr. " + t.getFullName();
    }

    // ── Reading (used by reports) ─────────────────────────────────

    @Transactional(readOnly = true)
    public Optional<Teacher> classTeacher(Long classId, Integer term) {
        if (classId == null || term == null) return Optional.empty();
        return classTeacherTerms.findByClassRoom_ClassIdAndTerm(classId, term).map(ClassTeacherTerm::getTeacher);
    }

    @Transactional(readOnly = true)
    public Optional<Teacher> headteacher(String academicYear, Integer term) {
        if (academicYear == null || term == null) return Optional.empty();
        return headteacherTerms.findByAcademicYearAndTerm(academicYear, term).map(HeadteacherTerm::getTeacher);
    }

    /** classId → [T1, T2, T3] teacher ids (null where empty), for the School year page. */
    @Transactional(readOnly = true)
    public Map<Long, Long[]> classTeachersForYear(String academicYear) {
        Map<Long, Long[]> m = new HashMap<>();
        for (ClassTeacherTerm c : classTeacherTerms.findByClassRoom_AcademicYear(academicYear))
            m.computeIfAbsent(c.getClassRoom().getClassId(), k -> new Long[TERMS])[c.getTerm() - 1] =
                    c.getTeacher().getTeacherId();
        return m;
    }

    @Transactional(readOnly = true)
    public List<HeadteacherTerm> headteachersForYear(String academicYear) {
        return headteacherTerms.findByAcademicYearOrderByTermAsc(academicYear);
    }

    // ── Changing ──────────────────────────────────────────────────

    @Transactional
    public Long[] setClassTeacher(Long classId, int term, Long teacherId) {
        requireTerm(term);
        ClassRoom c = classRoomRepository.findById(classId)
                .orElseThrow(() -> new NoSuchElementException("Class not found"));
        Teacher t = teacherId == null ? null : teacherRepository.findById(teacherId)
                .orElseThrow(() -> new NoSuchElementException("Teacher not found"));

        Long before = classTeacher(classId, term).map(Teacher::getTeacherId).orElse(null);
        for (int k = term; k <= TERMS; k++) {
            Long held = classTeacher(classId, k).map(Teacher::getTeacherId).orElse(null);
            if (k > term && !Objects.equals(held, before)) break;     // a different person later on: stop
            final int kk = k;
            var row = classTeacherTerms.findByClassRoom_ClassIdAndTerm(classId, kk);
            if (t == null) row.ifPresent(classTeacherTerms::delete);
            else {
                ClassTeacherTerm r = row.orElseGet(() -> ClassTeacherTerm.builder().classRoom(c).term(kk).build());
                r.setTeacher(t);
                classTeacherTerms.save(r);
            }
        }
        classTeacherTerms.flush();
        audit.record(AuditService.CLASSES, "CLASS_TEACHER", "classes", classId,
                "Class teacher of " + c.getDisplayName() + " " + c.getAcademicYear() + " from Term " + term,
                before == null ? null : teacherRepository.findById(before).map(Teacher::getFullName).orElse(null),
                t == null ? null : t.getFullName());
        return classTeachersForYear(c.getAcademicYear()).getOrDefault(classId, new Long[TERMS]);
    }

    /**
     * Headteacher from term T to the end of the year. The person set for the
     * year's last term holds the HEADTEACHER login role; everyone else is a teacher.
     */
    @Transactional
    public void setHeadteacher(String academicYear, int fromTerm, Long teacherId) {
        requireTerm(fromTerm);
        User target = null;
        if (teacherId != null) {
            target = userRepository.findByTeacher_TeacherId(teacherId)
                    .orElseThrow(() -> new IllegalArgumentException("This teacher has no login account."));
            if (!Boolean.TRUE.equals(target.getIsActive()))
                throw new IllegalArgumentException(target.getDisplayName() + " is deactivated. Reactivate them first.");
        }
        String before = headteacher(academicYear, fromTerm).map(Teacher::getFullName).orElse(null);
        for (int k = fromTerm; k <= TERMS; k++) {
            final int kk = k;
            var row = headteacherTerms.findByAcademicYearAndTerm(academicYear, kk);
            if (target == null) row.ifPresent(headteacherTerms::delete);
            else {
                HeadteacherTerm r = row.orElseGet(() -> HeadteacherTerm.builder().academicYear(academicYear).term(kk).build());
                r.setTeacher(target.getTeacher());
                headteacherTerms.save(r);
            }
        }
        headteacherTerms.flush();
        syncHeadteacherRole(academicYear);
        audit.record(AuditService.ADMINS, "HEADTEACHER", "users", target != null ? target.getUserId() : null,
                "Headteacher for " + academicYear + " from Term " + fromTerm, before,
                target != null ? target.getDisplayName() : null);
    }

    /** New year starts with last year's final-term headteacher, if none is set yet. */
    @Transactional
    public void carryHeadteacher(String fromYear, String toYear) {
        if (!headteacherTerms.findByAcademicYearOrderByTermAsc(toYear).isEmpty()) return;
        headteacher(fromYear, TERMS).ifPresent(t -> {
            for (int k = 1; k <= TERMS; k++)
                headteacherTerms.save(HeadteacherTerm.builder().academicYear(toYear).term(k).teacher(t).build());
        });
    }

    /** Remove a year's headteacher rows (promotion undo). */
    @Transactional
    public void clearYear(String academicYear) {
        headteacherTerms.deleteAll(headteacherTerms.findByAcademicYearOrderByTermAsc(academicYear));
        classTeacherTerms.deleteAll(classTeacherTerms.findByClassRoom_AcademicYear(academicYear));
        headteacherTerms.flush(); classTeacherTerms.flush();
    }

    /** The HEADTEACHER role goes to the current year's last-term headteacher only. */
    @Transactional
    public void syncHeadteacherRole(String currentYear) {
        Long headTeacherId = headteacher(currentYear, TERMS).map(Teacher::getTeacherId).orElse(null);
        for (User u : userRepository.findByRoleOrderByUsernameAsc(User.Role.HEADTEACHER)) {
            if (u.getTeacher() == null || !u.getTeacher().getTeacherId().equals(headTeacherId)) {
                u.setRole(User.Role.TEACHER);
                userRepository.save(u);
            }
        }
        if (headTeacherId != null) userRepository.findByTeacher_TeacherId(headTeacherId).ifPresent(u -> {
            if (u.getRole() == User.Role.TEACHER) { u.setRole(User.Role.HEADTEACHER); userRepository.save(u); }
        });
    }

    private static void requireTerm(int term) {
        if (term < 1 || term > TERMS) throw new IllegalArgumentException("Term must be 1, 2 or 3.");
    }
}
