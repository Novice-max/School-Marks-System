package com.school.marks.service;

import com.school.marks.model.AcademicYear;
import com.school.marks.model.Exam;
import com.school.marks.model.User;
import com.school.marks.repository.AcademicYearRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.NoSuchElementException;

/**
 * The year lock. Once a year is CLOSED (at promotion), its marks are
 * history: printed report cards must keep matching the database.
 * Only the superadmin can still correct a closed year's mark, and that
 * correction lands in the audit log like any other mark change.
 */
@Service
@RequiredArgsConstructor
public class AcademicYearService {

    private final AcademicYearRepository yearRepository;
    private final AuditService auditService;

    public AcademicYear current() {
        return yearRepository.findByIsCurrentTrue()
                .orElseThrow(() -> new NoSuchElementException("No current academic year is set"));
    }

    public String currentYear() {
        return current().getAcademicYear();
    }

    public boolean isClosed(String academicYear) {
        return yearRepository.findById(academicYear).map(AcademicYear::isClosed).orElse(false);
    }

    /** Exams and teacher assignments can't be created or deleted in a closed year (for anyone). */
    public void requireOpen(String academicYear, String what) {
        if (isClosed(academicYear))
            throw new IllegalArgumentException("Academic year " + academicYear + " is closed. " + what + " is not allowed.");
    }

    /** Refuses (and audits) a mark write into a closed year by anyone but the superadmin. */
    public void requireMarksWritable(Exam exam, User user) {
        if (!isClosed(exam.getAcademicYear())) return;
        if (user.getRole() == User.Role.SUPERADMIN) return;

        auditService.recordDenied(AuditService.MARKS, "MARK_DENIED", "marks", null,
                exam.getClassRoom().getDisplayName() + " · " + exam.getExamName()
                        + " T" + exam.getTerm() + " " + exam.getAcademicYear()
                        + " — refused: academic year " + exam.getAcademicYear() + " is closed");
        throw new AccessDeniedException("Academic year " + exam.getAcademicYear()
                + " is closed. Its marks can no longer be changed.");
    }
}
