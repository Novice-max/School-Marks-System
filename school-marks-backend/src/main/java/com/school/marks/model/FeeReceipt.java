package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** A numbered paper receipt from the school's receipt book. Credit side of the black book. */
@Entity
@Table(name = "fee_receipts",
       uniqueConstraints = @UniqueConstraint(name = "uq_fee_receipt_no", columnNames = "receipt_no"),
       indexes = {@Index(name = "ix_fee_receipts_term", columnList = "academic_year, term"),
                  @Index(name = "ix_fee_receipts_student", columnList = "student_id")})
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FeeReceipt {

    public enum Method { CASH, MPESA_PAYBILL, MPESA_TILL, BANK, CHEQUE }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long receiptId;

    @Column(name = "receipt_no", nullable = false, length = 20)
    private String receiptNo;

    @Column(nullable = false)
    private LocalDate receiptDate;

    /** Whole shillings; 0 for a cancelled (spoilt) receipt */
    @Column(nullable = false)
    private Long amount;

    @Column(name = "student_id")
    private Long studentId;

    @Column(name = "academic_year", nullable = false, length = 9)
    private String academicYear;

    /** The term ticked on the receipt */
    @Column(nullable = false)
    private Integer term;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private Method method;

    /** M-Pesa code, cheque number, bank slip ... */
    @Column(length = 40)
    private String reference;

    @Builder.Default
    @Column(nullable = false)
    private Boolean cancelled = false;

    @Column(length = 160)
    private String cancelReason;

    @Column(length = 60)
    private String enteredBy;

    @Builder.Default
    private OffsetDateTime enteredAt = OffsetDateTime.now();
}
