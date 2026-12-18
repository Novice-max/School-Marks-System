package com.school.marks.repository;

import com.school.marks.model.ClassTeacherTerm;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ClassTeacherTermRepository extends JpaRepository<ClassTeacherTerm, Long> {
    Optional<ClassTeacherTerm> findByClassRoom_ClassIdAndTerm(Long classId, Integer term);
    List<ClassTeacherTerm> findByClassRoom_AcademicYear(String academicYear);
}
