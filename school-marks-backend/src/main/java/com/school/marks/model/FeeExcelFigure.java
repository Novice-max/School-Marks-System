package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

/**
 * What the manager's invoice Excel said for a learner and term (BBF, invoiced, paid, balance),
 * kept only to check the receipts against it. The black book never uses these numbers.
 */
@Entity
@Table(name = "fee_excel_figures",
       uniqueConstraints = @UniqueConstraint(name = "uq_fee_excel", columnNames = {"student_id", "academic_year", "term"}))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class FeeExcelFigure {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long figureId;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    @Column(name = "academic_year", nullable = false, length = 9)
    private String academicYear;

    @Column(nullable = false)
    private Integer term;

    private Long bbf;
    private Long invoiced;
    private Long paid;
    private Long balance;

    /** Sheet and row in the Excel, and the name as written there */
    @Column(length = 120)
    private String excelRef;
}
