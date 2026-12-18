package com.school.marks.model;

import jakarta.persistence.*;
import lombok.*;

/** Who was class teacher of this class in this term. Report cards and marklists read the term's row. */
@Entity
@Table(name = "class_teacher_terms",
    uniqueConstraints = @UniqueConstraint(name = "uq_class_teacher_term", columnNames = {"class_id", "term"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClassTeacherTerm {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "class_id")
    private ClassRoom classRoom;

    @Column(nullable = false)
    private Integer term;          // 1, 2 or 3

    @ManyToOne(optional = false)
    @JoinColumn(name = "teacher_id")
    private Teacher teacher;
}
