package com.school.marks.repository;

import com.school.marks.model.StudentGuardian;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface StudentGuardianRepository extends JpaRepository<StudentGuardian, Long> {

    @Query("SELECT sg FROM StudentGuardian sg JOIN FETCH sg.guardian WHERE sg.student.studentId = :studentId " +
           "ORDER BY sg.isPrimary DESC, sg.id ASC")
    List<StudentGuardian> findForStudent(@Param("studentId") Long studentId);

    /** Every learner linked to this guardian (siblings), with the learner and class loaded. */
    @Query("SELECT sg FROM StudentGuardian sg JOIN FETCH sg.student s JOIN FETCH s.classRoom " +
           "WHERE sg.guardian.guardianId = :guardianId ORDER BY s.firstName")
    List<StudentGuardian> findForGuardian(@Param("guardianId") Long guardianId);

    Optional<StudentGuardian> findByStudent_StudentIdAndGuardian_GuardianId(Long studentId, Long guardianId);

    long countByGuardian_GuardianId(Long guardianId);
}
