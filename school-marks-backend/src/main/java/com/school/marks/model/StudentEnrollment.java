package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * "Student X was in class Y during year Z, and the year ended like this."
 * One row per student per year. This — not students.class_id — is what
 * report cards and marklists use to answer "who was in Grade 4 in 2026".
 * students.class_id stays as a shortcut for "current class" only.
 */
@Entity
@Table(name = "student_enrollments",
    uniqueConstraints = @UniqueConstraint(
        name = "uq_enrollment_student_year",
        columnNames = {"student_id", "academic_year"}
    )
)
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudentEnrollment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long enrollmentId;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id")
    private Student student;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "class_id")
    private ClassRoom classRoom;

    @Column(name = "academic_year", nullable = false, length = 9)
    private String academicYear;

    @Column(nullable = false)
    private LocalDate startDate;

    // NULL while in progress. Also NULL for students who left before V4
    // (the system never recorded the date).
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    @Builder.Default
    private Outcome outcome = Outcome.IN_PROGRESS;

    @Column(nullable = false, updatable = false)
    @Builder.Default
    private OffsetDateTime createdAt = OffsetDateTime.now();

    public enum Outcome { IN_PROGRESS, PROMOTED, REPEATED, GRADUATED, LEFT }
}
