package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/** A closed term: its receipts and charges can no longer change. A term with no row is open. */
@Entity
@Table(name = "fee_terms_closed",
       uniqueConstraints = @UniqueConstraint(name = "uq_fee_term_closed", columnNames = {"academic_year", "term"}))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FeeTermStatus {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "academic_year", nullable = false, length = 9)
    private String academicYear;

    @Column(nullable = false)
    private Integer term;

    @Column(length = 60)
    private String closedBy;

    @Builder.Default
    private OffsetDateTime closedAt = OffsetDateTime.now();
}
