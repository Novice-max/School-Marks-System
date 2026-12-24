package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

/** Links a learner to a guardian: how they're related and who to call first. */
@Entity
@Table(name = "student_guardians",
       uniqueConstraints = @UniqueConstraint(name = "uq_student_guardian", columnNames = {"student_id", "guardian_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudentGuardian {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "student_id", nullable = false)
    private Student student;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "guardian_id", nullable = false)
    private Guardian guardian;

    /** Mother, Father, Guardian, Grandparent, Other … (free text, short). */
    @Column(nullable = false, length = 30)
    private String relationship;

    /** The first person the school calls. One per learner. */
    @Column(nullable = false)
    @Builder.Default
    private Boolean isPrimary = false;
}
