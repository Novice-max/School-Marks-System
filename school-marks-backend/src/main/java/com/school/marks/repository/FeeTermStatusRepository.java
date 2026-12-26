package com.school.marks.repository;

import com.school.marks.model.FeeTermStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FeeTermStatusRepository extends JpaRepository<FeeTermStatus, Long> {
    boolean existsByAcademicYearAndTerm(String academicYear, Integer term);
}
