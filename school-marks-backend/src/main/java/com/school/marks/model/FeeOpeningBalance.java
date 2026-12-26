package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

/**
 * Balance a learner brought into the first term the system keeps books for (Term 1 2026):
 * positive = owed to the school, negative = credit. Later terms are worked out, never stored.
 */
@Entity
@Table(name = "fee_opening_balances",
       uniqueConstraints = @UniqueConstraint(name = "uq_fee_opening", columnNames = {"student_id", "academic_year", "term"}))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FeeOpeningBalance {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long openingId;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    @Column(name = "academic_year", nullable = false, length = 9)
    private String academicYear;

    @Column(nullable = false)
    private Integer term;

    @Column(nullable = false)
    private Long amount;

    @Column(length = 120)
    private String source;
}
