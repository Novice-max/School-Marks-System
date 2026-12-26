package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/** One item a learner was charged for a term (tuition, transport, lunch, ...). Debit side of the black book. */
@Entity
@Table(name = "fee_charges",
       uniqueConstraints = @UniqueConstraint(name = "uq_fee_charge", columnNames = {"student_id", "academic_year", "term", "item"}),
       indexes = @Index(name = "ix_fee_charges_term", columnList = "academic_year, term"))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FeeCharge {

    public enum Item { REGISTRATION, TUITION, TRANSPORT, LUNCH, SATURDAY_CLASSES, PROJECT_TRIP, UNIFORM, OTHER }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long chargeId;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    @Column(name = "academic_year", nullable = false, length = 9)
    private String academicYear;

    @Column(nullable = false)
    private Integer term;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Item item;

    /** Whole shillings */
    @Column(nullable = false)
    private Long amount;

    @Column(length = 120)
    private String source;

    @Builder.Default
    private OffsetDateTime createdAt = OffsetDateTime.now();
}
