package com.school.marks.repository;

import com.school.marks.model.StudentEnrollment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface StudentEnrollmentRepository extends JpaRepository<StudentEnrollment, Long> {

    /** The enrollment that is still running for this student, if any. */
    Optional<StudentEnrollment> findByStudent_StudentIdAndOutcome(Long studentId, StudentEnrollment.Outcome outcome);

    Optional<StudentEnrollment> findByStudent_StudentIdAndAcademicYear(Long studentId, String academicYear);

    /** A student's whole history, oldest year first. */
    List<StudentEnrollment> findByStudent_StudentIdOrderByAcademicYearAsc(Long studentId);

    /** Everyone who was ever enrolled in this class, with the student loaded. */
    // Fetch the class too: a lazy class proxy would otherwise be shared with the
    // students' own (eager) classRoom and break JSON serialization.
    @Query("SELECT e FROM StudentEnrollment e JOIN FETCH e.student JOIN FETCH e.classRoom WHERE e.classRoom.classId = :classId")
    List<StudentEnrollment> findByClassIdWithStudent(@Param("classId") Long classId);

    /** Current (in-progress) enrollments for a year — the promotion wizard's input. */
    @Query("SELECT e FROM StudentEnrollment e JOIN FETCH e.student JOIN FETCH e.classRoom " +
           "WHERE e.academicYear = :year AND e.outcome = :outcome")
    List<StudentEnrollment> findByYearAndOutcome(@Param("year") String year,
                                                 @Param("outcome") StudentEnrollment.Outcome outcome);

    long countByAcademicYear(String academicYear);

    boolean existsByStudent_StudentIdAndClassRoom_ClassId(Long studentId, Long classId);

    /** Which of these students were ever enrolled in this class. */
    @Query("SELECT e.student.studentId FROM StudentEnrollment e " +
           "WHERE e.classRoom.classId = :classId AND e.student.studentId IN :studentIds")
    List<Long> findEnrolledStudentIds(@Param("classId") Long classId,
                                      @Param("studentIds") java.util.Collection<Long> studentIds);

    /** Every class this student has been in (any year). */
    @Query("SELECT e.classRoom.classId FROM StudentEnrollment e WHERE e.student.studentId = :studentId")
    List<Long> findClassIdsForStudent(@Param("studentId") Long studentId);
}
