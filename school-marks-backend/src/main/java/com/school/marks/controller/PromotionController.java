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
    private final com.school.marks.repository.UserRepository userRepository;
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

    // ── Headteacher ───────────────────────────────────────────────

    /** The current year's headteacher, or {} if none. */
    @GetMapping("/headteacher")
    public ResponseEntity<Map<String, Object>> getHeadteacher() {
        var year = yearRepository.findByIsCurrentTrue()
                .orElseThrow(() -> new NoSuchElementException("No current academic year"));
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("academicYear", year.getAcademicYear());
        if (year.getHeadteacher() != null) {
            m.put("teacherId", year.getHeadteacher().getTeacherId());
            m.put("name", year.getHeadteacher().getFullName());
            userRepository.findByTeacher_TeacherId(year.getHeadteacher().getTeacherId())
                    .ifPresent(u -> m.put("username", u.getUsername()));
        }
        return ResponseEntity.ok(m);
    }

    /**
     * Body: {"teacherId": 12} makes that teacher the headteacher (their own login
     * gains admin powers); the previous one goes back to a normal teacher.
     * {"teacherId": null} removes the headteacher. Takes effect on their next request;
     * they see the new menu after signing in again.
     */
    @PutMapping("/headteacher")
    @Transactional
    public ResponseEntity<Map<String, Object>> setHeadteacher(@RequestBody Map<String, Long> body) {
        var year = yearRepository.findByIsCurrentTrue()
                .orElseThrow(() -> new NoSuchElementException("No current academic year"));
        Long teacherId = body.get("teacherId");
        String before = year.getHeadteacher() != null ? year.getHeadteacher().getFullName() : null;

        com.school.marks.model.User target = null;
        if (teacherId != null) {
            target = userRepository.findByTeacher_TeacherId(teacherId)
                    .orElseThrow(() -> new IllegalArgumentException("This teacher has no login account."));
            if (!Boolean.TRUE.equals(target.getIsActive()))
                throw new IllegalArgumentException(target.getDisplayName() + " is deactivated. Reactivate them first.");
        }
        // Only one headteacher at a time
        for (var u : userRepository.findByRoleOrderByUsernameAsc(com.school.marks.model.User.Role.HEADTEACHER)) {
            if (target == null || !u.getUserId().equals(target.getUserId())) {
                u.setRole(com.school.marks.model.User.Role.TEACHER);
                userRepository.save(u);
            }
        }
        if (target != null) {
            target.setRole(com.school.marks.model.User.Role.HEADTEACHER);
            userRepository.save(target);
        }
        year.setHeadteacher(target != null ? target.getTeacher() : null);
        yearRepository.save(year);

        audit.record(AuditService.ADMINS, "HEADTEACHER", "users", target != null ? target.getUserId() : null,
                "Headteacher for " + year.getAcademicYear(), before,
                target != null ? target.getDisplayName() : null);
        return getHeadteacher();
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
