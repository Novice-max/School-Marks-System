package com.school.marks.repository;

import com.school.marks.model.AcademicYear;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface AcademicYearRepository extends JpaRepository<AcademicYear, String> {

    Optional<AcademicYear> findByIsCurrentTrue();

    List<AcademicYear> findAllByOrderByAcademicYearDesc();
}
