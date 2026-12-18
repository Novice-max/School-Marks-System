package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

/** Who was headteacher in this term of this year. Report cards read the term's row. */
@Entity
@Table(name = "headteacher_terms",
    uniqueConstraints = @UniqueConstraint(name = "uq_headteacher_term", columnNames = {"academic_year", "term"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class HeadteacherTerm {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "academic_year", nullable = false, length = 9)
    private String academicYear;

    @Column(nullable = false)
    private Integer term;          // 1, 2 or 3

    @ManyToOne(optional = false)
    @JoinColumn(name = "teacher_id")
    private Teacher teacher;
}
