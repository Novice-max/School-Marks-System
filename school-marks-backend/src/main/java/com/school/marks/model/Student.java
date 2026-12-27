package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "students")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Student {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long studentId;

    @Column(nullable = false)
    private String firstName;

    @Column(nullable = false)
    private String lastName;

    @Column(unique = true, nullable = false)
    private String admissionNumber;

    private String gender;

    private LocalDate dateOfBirth;

    @ManyToOne
    @JoinColumn(name = "class_id", nullable = false)
    private ClassRoom classRoom;

    private String parentContact;

    // ── Records (stage 1) ──
    /** KEMIS learner number (ULI). Unique when present. */
    @Column(name = "kemis_uli", length = 30)
    private String kemisUli;

    /** KNEC assessment number. Unique when present. */
    @Column(length = 30)
    private String assessmentNumber;

    @Column(length = 30)
    private String birthCertificateNumber;

    /** Day the learner joined the school (not the day the record was typed). */
    private LocalDate admissionDate;

    @Column(length = 120)
    private String previousSchool;

    /** Class the learner joined in (grade level, -2 = Playgroup). Only needed when the system can't tell from its own history. */
    private Integer admissionGradeLevel;

    /** Fees paid by a sponsor: invoiced 0, shown with a SPONSORED tag */
    private Boolean sponsored;

    // Kept for the existing code: always equal to (status == ACTIVE).
    // Change it only through setStatus(), never directly.
    @Builder.Default
    private Boolean isActive = true;

    // Lifecycle: ACTIVE -> LEFT (transfer/leaving) or GRADUATED (finished Grade 9).
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    @Builder.Default
    private Status status = Status.ACTIVE;

    public enum Status { ACTIVE, LEFT, GRADUATED }

    /** Sets the lifecycle status and keeps isActive in step with it. */
    public void setStatus(Status status) {
        this.status = status;
        this.isActive = (status == Status.ACTIVE);
    }

    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    public String getFullName() {
        return firstName + " " + lastName;
    }
}
