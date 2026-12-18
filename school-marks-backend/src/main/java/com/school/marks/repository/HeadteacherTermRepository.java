package com.school.marks.repository;

import com.school.marks.model.HeadteacherTerm;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface HeadteacherTermRepository extends JpaRepository<HeadteacherTerm, Long> {
    Optional<HeadteacherTerm> findByAcademicYearAndTerm(String academicYear, Integer term);
    List<HeadteacherTerm> findByAcademicYearOrderByTermAsc(String academicYear);
}
