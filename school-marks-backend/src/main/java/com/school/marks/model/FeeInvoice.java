package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * A learner's printed invoice for a term: its number and date. The number is given the first
 * time the invoice is printed and never changes, so a reprint shows the same number and date.
 * The figures are not stored: they are read from the charges every time.
 */
@Entity
@Table(name = "fee_invoices",
       uniqueConstraints = {
           @UniqueConstraint(name = "uq_fee_invoice_learner", columnNames = {"student_id", "academic_year", "term"}),
           @UniqueConstraint(name = "uq_fee_invoice_no", columnNames = {"academic_year", "term", "invoice_no"})
       })
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FeeInvoice {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long invoiceId;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    @Column(name = "academic_year", nullable = false, length = 9)
    private String academicYear;

    @Column(nullable = false)
    private Integer term;

    @Column(name = "invoice_no", nullable = false)
    private Integer invoiceNo;

    @Column(nullable = false)
    private LocalDate invoiceDate;

    @Column(length = 60)
    private String issuedBy;

    @Builder.Default
    private OffsetDateTime issuedAt = OffsetDateTime.now();
}
