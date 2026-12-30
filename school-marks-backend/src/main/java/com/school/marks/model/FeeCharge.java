package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/**
 * One item a learner was charged for a term (tuition, transport, lunch, ...). Debit side of the black book.
 * Extras (Saturday classes, swimming, a trip, ...) are item EXTRA with their name in {@code label}; a learner
 * can have several in a term. Every other item has an empty label.
 */
@Entity
@Table(name = "fee_charges",
       uniqueConstraints = @UniqueConstraint(name = "uq_fee_charge_label", columnNames = {"student_id", "academic_year", "term", "item", "label"}),
       indexes = @Index(name = "ix_fee_charges_term", columnList = "academic_year, term"))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FeeCharge {

    /** SATURDAY_CLASSES, PROJECT_TRIP and OTHER are old codes, turned into EXTRA at start-up (FeeChargeUpgrade). */
    public enum Item { REGISTRATION, TUITION, TRANSPORT, LUNCH, SATURDAY_CLASSES, PROJECT_TRIP, UNIFORM, OTHER, EXTRA }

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

    /** The extra's name ("Swimming"); empty for every other item */
    @Builder.Default
    @Column(nullable = false, length = 60, columnDefinition = "varchar(60) NOT NULL DEFAULT ''")
    private String label = "";

    /** Whole shillings */
    @Column(nullable = false)
    private Long amount;

    @Column(length = 120)
    private String source;

    @Builder.Default
    private OffsetDateTime createdAt = OffsetDateTime.now();
}
