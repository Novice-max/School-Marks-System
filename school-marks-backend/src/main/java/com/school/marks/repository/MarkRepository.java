package com.school.marks.repository;

import com.school.marks.model.Mark;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Optional;

public interface MarkRepository extends JpaRepository<Mark, Long> {

    Optional<Mark> findByStudent_StudentIdAndSubject_SubjectIdAndExam_ExamId(
            Long studentId, Long subjectId, Long examId);

    List<Mark> findByExam_ExamIdAndSubject_SubjectId(Long examId, Long subjectId);

    List<Mark> findByStudent_StudentId(Long studentId);

    // History-safe: filters by the EXAM's class, never the student's current class
    // (after promotion a student's class_id points at next year's class).
    @Query("SELECT m FROM Mark m JOIN FETCH m.student JOIN FETCH m.subject " +
           "WHERE m.exam.examId = :examId AND m.exam.classRoom.classId = :classId")
    List<Mark> findByExamIdAndClassId(@Param("examId") Long examId, @Param("classId") Long classId);

    @Query("SELECT m.subject.subjectName, AVG(m.score) FROM Mark m " +
            "WHERE m.exam.examId = :examId AND m.exam.classRoom.classId = :classId " +
            "GROUP BY m.subject.subjectName")
    List<Object[]> getSubjectAveragesByExam(@Param("examId") Long examId, @Param("classId") Long classId);

    List<Mark> findByStudent_StudentIdAndExam_ExamId(Long studentId, Long examId);

    @Modifying
    @Transactional
    void deleteByExam_ExamId(Long examId);

    long countByExam_ExamId(Long examId);

    long countBySubject_SubjectId(Long subjectId);

    @Query("SELECT m.subject.subjectId, COUNT(m) FROM Mark m GROUP BY m.subject.subjectId")
    List<Object[]> countPerSubject();
}