package com.school.marks.controller;

import com.school.marks.model.ClassRoom;
import com.school.marks.model.Teacher;
import com.school.marks.repository.ClassRoomRepository;
import com.school.marks.repository.TeacherRepository;
import com.school.marks.service.AuditService;
import com.school.marks.service.PromotionService;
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

    /** Body: {"teacherId": 12} to assign, {"teacherId": null} to clear. */
    @PutMapping("/classes/{classId}/class-teacher")
    @Transactional
    public ResponseEntity<ClassRoom> setClassTeacher(@PathVariable Long classId, @RequestBody Map<String, Long> body) {
        ClassRoom c = classRoomRepository.findById(classId)
                .orElseThrow(() -> new NoSuchElementException("Class not found"));
        String before = c.getClassTeacher() != null ? c.getClassTeacher().getFullName() : null;
        Long teacherId = body.get("teacherId");
        Teacher t = teacherId == null ? null : teacherRepository.findById(teacherId)
                .orElseThrow(() -> new NoSuchElementException("Teacher not found"));
        c.setClassTeacher(t);
        ClassRoom saved = classRoomRepository.save(c);
        audit.record(AuditService.CLASSES, "CLASS_TEACHER", "classes", classId,
                "Class teacher of " + saved.getDisplayName() + " " + saved.getAcademicYear(),
                before, t != null ? t.getFullName() : null);
        return ResponseEntity.ok(saved);
    }
}
