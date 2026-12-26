package com.school.marks.controller;

import com.school.marks.model.Exam;
import com.school.marks.model.Mark;
import com.school.marks.model.Student;
import com.school.marks.repository.ExamRepository;
import com.school.marks.repository.MarkRepository;
import com.school.marks.repository.StudentRepository;
import com.school.marks.service.EnrollmentService;
import com.school.marks.service.MarkService;
import com.school.marks.service.RecordsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Student records (Records stage 1).
 *   GET               SECRETARY, ADMIN, HEADTEACHER, SUPERADMIN
 *   POST / PUT / DELETE  SECRETARY, ADMIN, SUPERADMIN
 * (enforced in SecurityConfig, by HTTP method)
 */
@RestController
@RequestMapping("/api/records")
@RequiredArgsConstructor
public class RecordsController {

    private final RecordsService records;
    private final StudentRepository studentRepository;
    private final EnrollmentService enrollmentService;
    private final ExamRepository examRepository;
    private final MarkRepository markRepository;
    private final MarkService markService;
    private final com.school.marks.service.OfficeService office;

    // ── Front desk ──

    @GetMapping("/summary")
    public Map<String, Object> summary() { return office.summary(); }

    /** Active learners missing a record: guardian, birth-cert, dob, kemis, assessment */
    @GetMapping("/missing/{key}")
    public Map<String, Object> missing(@PathVariable String key) { return office.missing(key); }

    @GetMapping("/my-activity")
    public List<Map<String, Object>> myActivity() { return office.myActivity(8); }

    /**
     * Find a learner by name, admission number or a parent's phone number.
     * Phone matches come first (they're exact), then name/number matches.
     */
    @GetMapping("/find")
    @Transactional(readOnly = true)
    public List<Map<String, Object>> find(@RequestParam String q) {
        String query = q == null ? "" : q.trim();
        if (query.length() < 2) return List.of();
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> m : office.byGuardianPhone(query)) out.put((Long) m.get("studentId"), m);
        for (Student s : studentRepository.searchByNameOrAdmission(query))
            out.putIfAbsent(s.getStudentId(), office.brief(s));
        return new ArrayList<>(out.values());
    }

    @GetMapping("/next-admission-number")
    public Map<String, String> nextAdmissionNumber() {
        return Map.of("admissionNumber", records.nextAdmissionNumber());
    }

    // ── Students ──

    @GetMapping("/students/search")
    public List<Student> search(@RequestParam String q) {
        if (q == null || q.trim().length() < 2) return List.of();
        return studentRepository.searchByNameOrAdmission(q.trim());
    }

    /** Everyone who was ever in this class (enrollment history), so past years still list. */
    @GetMapping("/students/class/{classId}")
    public List<Student> byClass(@PathVariable Long classId) {
        return enrollmentService.everyoneIn(classId);
    }

    @GetMapping("/students/{studentId}")
    public Map<String, Object> profile(@PathVariable Long studentId) {
        return records.profile(studentId);
    }

    @PostMapping("/students")
    public ResponseEntity<?> admit(@RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(records.admit(body));
        } catch (RecordsService.DuplicateLearnerException e) {
            // 409: the office confirms it's a different child and resends with confirmDuplicate=true
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "message", e.getMessage(), "duplicates", e.matches));
        }
    }

    @PutMapping("/students/{studentId}")
    public Student update(@PathVariable Long studentId, @RequestBody Map<String, Object> body) {
        return records.update(studentId, body);
    }

    @PostMapping("/students/{studentId}/leave")
    public Map<String, String> leave(@PathVariable Long studentId) {
        records.leave(studentId);
        return Map.of("message", "Marked as left");
    }

    @PostMapping("/students/{studentId}/reactivate")
    public Map<String, String> reactivate(@PathVariable Long studentId) {
        records.reactivate(studentId);
        return Map.of("message", "Reactivated");
    }

    /** Read-only: the learner's marks in the latest exam of their current class. */
    @GetMapping("/students/{studentId}/latest-marks")
    @Transactional(readOnly = true)
    public Map<String, Object> latestMarks(@PathVariable Long studentId) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new NoSuchElementException("Student not found"));
        List<Exam> exams = examRepository.findByClassRoom_ClassIdOrderByExamIdDesc(student.getClassRoom().getClassId());
        if (exams.isEmpty()) return Map.of("examName", "No exams", "marks", List.of());

        Exam latest = exams.get(0);
        List<Mark> marks = markRepository.findByStudent_StudentIdAndExam_ExamId(studentId, latest.getExamId());
        double avg = marks.stream().mapToDouble(m -> m.getScore().doubleValue()).average().orElse(0);
        List<Map<String, Object>> list = marks.stream().map(m -> Map.<String, Object>of(
                "subject", m.getSubject().getSubjectName(),
                "score", m.getScore(),
                "grade", m.getGrade())).toList();
        return Map.of(
                "examName", latest.getExamName() + " T" + latest.getTerm(),
                "average", Math.round(avg * 100.0) / 100.0,
                "grade", marks.isEmpty() ? "—" : markService.calculateCbcGrade(java.math.BigDecimal.valueOf(avg)),
                "marks", list);
    }

    // ── Guardians ──

    /** Is this phone number already a registered guardian? (siblings) */
    @GetMapping("/guardians/lookup")
    public ResponseEntity<?> lookup(@RequestParam String phone) {
        return records.guardianByPhone(phone)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/students/{studentId}/guardians")
    public Map<String, Object> addGuardian(@PathVariable Long studentId, @RequestBody Map<String, Object> body) {
        return records.addGuardian(studentId, body);
    }

    @PutMapping("/guardians/{guardianId}")
    public Map<String, Object> updateGuardian(@PathVariable Long guardianId, @RequestBody Map<String, Object> body) {
        return records.updateGuardian(guardianId, body);
    }

    @PutMapping("/students/{studentId}/guardians/{guardianId}")
    public Map<String, Object> updateLink(@PathVariable Long studentId, @PathVariable Long guardianId,
                                          @RequestBody Map<String, Object> body) {
        return records.updateLink(studentId, guardianId, body);
    }

    @DeleteMapping("/students/{studentId}/guardians/{guardianId}")
    public Map<String, String> unlink(@PathVariable Long studentId, @PathVariable Long guardianId) {
        records.unlink(studentId, guardianId);
        return Map.of("message", "Guardian removed");
    }
}
