package com.school.marks.controller;

import com.school.marks.model.ClassRoom;
import com.school.marks.model.Teacher;
import com.school.marks.repository.ClassRoomRepository;
import com.school.marks.repository.TeacherRepository;
import com.school.marks.service.AuditService;
import com.school.marks.service.PromotionService;
import com.school.marks.service.StaffService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Year-end promotion and class-teacher assignment.
 * Under /api/superadmin, so SecurityConfig already limits it to SUPERADMIN.
 */
@RestController
@RequestMapping("/api/superadmin")
@RequiredArgsConstructor
public class PromotionController {

    private final PromotionService promotionService;
    private final ClassRoomRepository classRoomRepository;
    private final TeacherRepository teacherRepository;
    private final AuditService audit;
    private final StaffService staffService;
    private final com.school.marks.repository.AcademicYearRepository yearRepository;

    @GetMapping("/promotion/preview")
    public ResponseEntity<PromotionService.Preview> preview() {
        return ResponseEntity.ok(promotionService.preview());
    }

    /** Body: {"fromYear": "2026"} — the year the screen showed, as a guard against stale pages. */
    @PostMapping("/promotion/run")
    public ResponseEntity<?> run(@RequestBody Map<String, String> body, @AuthenticationPrincipal UserDetails ud) {
        try {
            return ResponseEntity.ok(promotionService.run(body.get("fromYear"), ud.getUsername()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(409).body(Map.of("message", e.getMessage()));
        }
    }

    @GetMapping("/promotion/undo")
    public ResponseEntity<PromotionService.UndoStatus> undoStatus() {
        return ResponseEntity.ok(promotionService.undoStatus());
    }

    /** Body: {"toYear": "2027"} */
    @PostMapping("/promotion/undo")
    public ResponseEntity<?> undo(@RequestBody Map<String, String> body, @AuthenticationPrincipal UserDetails ud) {
        try {
            return ResponseEntity.ok(promotionService.undo(body.get("toYear"), ud.getUsername()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(409).body(Map.of("message", e.getMessage()));
        }
    }

    // ── Headteacher and class teachers, per term ──────────────────

    /** Current year's headteacher for each term: {academicYear, terms:[{term, teacherId, name}], current}. */
    @GetMapping("/headteacher")
    public ResponseEntity<Map<String, Object>> getHeadteacher() {
        String year = currentYear();
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("academicYear", year);
        java.util.List<Map<String, Object>> terms = new java.util.ArrayList<>();
        for (int k = 1; k <= StaffService.TERMS; k++) {
            Map<String, Object> t = new java.util.LinkedHashMap<>();
            t.put("term", k);
            final int kk = k;
            staffService.headteacher(year, kk).ifPresent(teacher -> {
                t.put("teacherId", teacher.getTeacherId());
                t.put("name", teacher.getFullName());
            });
            terms.add(t);
        }
        m.put("terms", terms);
        return ResponseEntity.ok(m);
    }

    /**
     * Body: {"fromTerm": 2, "teacherId": 12} — headteacher from Term 2 to the end
     * of the year (earlier terms keep their head). {"teacherId": null} clears.
     * The final-term head holds the HEADTEACHER login (on their next sign-in).
     */
    @PutMapping("/headteacher")
    public ResponseEntity<Map<String, Object>> setHeadteacher(@RequestBody Map<String, Object> body) {
        staffService.setHeadteacher(currentYear(), toInt(body.get("fromTerm"), 1), toLong(body.get("teacherId")));
        return getHeadteacher();
    }

    /** Class teachers for a year: [{classId, terms:[t1, t2, t3]}] (teacher ids, null where empty). */
    @GetMapping("/class-teachers")
    public ResponseEntity<java.util.List<Map<String, Object>>> classTeachers(@RequestParam(required = false) String year) {
        String y = year != null ? year : currentYear();
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
        staffService.classTeachersForYear(y).forEach((classId, terms) ->
                out.add(Map.of("classId", classId, "terms", java.util.Arrays.asList(terms))));
        return ResponseEntity.ok(out);
    }

    /** Body: {"term": 2, "teacherId": 12} or {"term": 2, "teacherId": null}. Later terms that continued the old teacher follow. */
    @PutMapping("/classes/{classId}/class-teacher")
    public ResponseEntity<Map<String, Object>> setClassTeacher(@PathVariable Long classId, @RequestBody Map<String, Object> body) {
        Long[] terms = staffService.setClassTeacher(classId, toInt(body.get("term"), 1), toLong(body.get("teacherId")));
        return ResponseEntity.ok(Map.of("classId", classId, "terms", java.util.Arrays.asList(terms)));
    }

    private String currentYear() {
        return yearRepository.findByIsCurrentTrue()
                .orElseThrow(() -> new NoSuchElementException("No current academic year")).getAcademicYear();
    }
    private static Long toLong(Object o) { return o == null ? null : Long.valueOf(o.toString()); }
    private static int toInt(Object o, int dflt) { return o == null ? dflt : Integer.parseInt(o.toString()); }
}
