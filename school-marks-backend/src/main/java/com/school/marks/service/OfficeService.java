package com.school.marks.service;

import com.school.marks.model.AuditLog;
import com.school.marks.model.ClassRoom;
import com.school.marks.model.Student;
import com.school.marks.model.User;
import com.school.marks.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * The school office's front desk: counts, records still to complete,
 * search by parent phone, and the user's own recent activity.
 */
@Service
@RequiredArgsConstructor
public class OfficeService {

    /** Records the office fills in. Each one: label, which active learners it applies to, and when it counts as missing. */
    public enum Gap {
        GUARDIAN("No parent / guardian recorded", "true",
                "NOT EXISTS (SELECT 1 FROM student_guardians g WHERE g.student_id = s.student_id)"),
        BIRTH_CERT("No birth certificate number", "true", "s.birth_certificate_number IS NULL"),
        DOB("No date of birth", "true", "s.date_of_birth IS NULL"),
        KEMIS("No KEMIS No. (Grades 1–9)", "c.grade_level >= 1", "s.kemis_uli IS NULL"),
        ASSESSMENT("No assessment no. (Grades 3–9)", "c.grade_level >= 3", "s.assessment_number IS NULL");

        public final String label, appliesTo, missing;
        Gap(String label, String appliesTo, String missing) { this.label = label; this.appliesTo = appliesTo; this.missing = missing; }

        public static Gap from(String key) {
            String k = key == null ? "" : key.trim().toUpperCase(Locale.ROOT).replace('-', '_');
            for (Gap g : values()) if (g.name().equals(k)) return g;
            throw new IllegalArgumentException("Unknown record: " + key);
        }
    }

    private static final String ACTIVE_FROM =
            " FROM students s JOIN classes c ON c.class_id = s.class_id WHERE s.status = 'ACTIVE' ";

    private final JdbcTemplate jdbc;
    private final StudentRepository studentRepository;
    private final ClassRoomRepository classRoomRepository;
    private final GuardianRepository guardianRepository;
    private final StudentGuardianRepository linkRepository;
    private final AuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final AcademicYearService academicYearService;
    private final RecordsService recordsService;

    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        String year = academicYearService.currentYear();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("academicYear", year);
        m.put("active", count("SELECT count(*)" + ACTIVE_FROM));
        // Joined this year = an enrollment this year and none in an earlier year
        m.put("admittedThisYear", jdbc.queryForObject(
                "SELECT count(*) FROM student_enrollments e WHERE e.academic_year = ? AND NOT EXISTS " +
                "(SELECT 1 FROM student_enrollments p WHERE p.student_id = e.student_id AND p.academic_year < e.academic_year)",
                Long.class, year));
        m.put("leftThisYear", jdbc.queryForObject(
                "SELECT count(*) FROM student_enrollments WHERE academic_year = ? AND outcome = 'LEFT'", Long.class, year));
        m.put("nextAdmissionNumber", recordsService.nextAdmissionNumber());

        long applicable = 0, missingTotal = 0;
        List<Map<String, Object>> gaps = new ArrayList<>();
        for (Gap g : Gap.values()) {
            long of = count("SELECT count(*)" + ACTIVE_FROM + "AND " + g.appliesTo);
            long missing = count("SELECT count(*)" + ACTIVE_FROM + "AND " + g.appliesTo + " AND " + g.missing);
            applicable += of; missingTotal += missing;
            gaps.add(Map.of("key", g.name().toLowerCase(Locale.ROOT).replace('_', '-'), "label", g.label,
                    "missing", missing, "of", of));
        }
        m.put("gaps", gaps);
        m.put("completePercent", applicable == 0 ? 100 : Math.round(100.0 * (applicable - missingTotal) / applicable));

        Map<Long, Long> counts = new HashMap<>();
        jdbc.query("SELECT s.class_id, count(*)" + ACTIVE_FROM + "GROUP BY s.class_id",
                rs -> { counts.put(rs.getLong(1), rs.getLong(2)); });
        List<Map<String, Object>> byClass = classRoomRepository.findByAcademicYear(year).stream()
                .sorted(Comparator.comparing(ClassRoom::getGradeLevel))
                .map(c -> Map.<String, Object>of("classId", c.getClassId(), "name", c.getDisplayName(),
                        "gradeLevel", c.getGradeLevel(), "count", counts.getOrDefault(c.getClassId(), 0L)))
                .toList();
        m.put("byClass", byClass);
        return m;
    }

    /** Active learners missing this record, by class then name. */
    @Transactional(readOnly = true)
    public Map<String, Object> missing(String key) {
        Gap g = Gap.from(key);
        List<Long> ids = jdbc.queryForList("SELECT s.student_id" + ACTIVE_FROM + "AND " + g.appliesTo + " AND " + g.missing +
                " ORDER BY c.grade_level, lower(trim(s.last_name)), lower(trim(s.first_name))", Long.class);
        Map<Long, Student> byId = new HashMap<>();
        studentRepository.findAllById(ids).forEach(s -> byId.put(s.getStudentId(), s));
        List<Map<String, Object>> list = ids.stream().map(byId::get).filter(Objects::nonNull).map(this::brief).toList();
        return Map.of("key", key, "label", g.label, "students", list);
    }

    /** Learners whose guardian has this phone number (any format). Empty if it isn't a phone number. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> byGuardianPhone(String q) {
        String digits = q.replaceAll("[\\s\\-+().]", "");
        if (!digits.matches("\\d{9,15}")) return List.of();
        String phone;
        try { phone = PhoneNumbers.normalise(q); } catch (IllegalArgumentException e) { return List.of(); }
        return guardianRepository.findByPhone(phone)
                .map(g -> linkRepository.findForGuardian(g.getGuardianId()).stream().map(l -> {
                    Map<String, Object> m = brief(l.getStudent());
                    m.put("matchedGuardian", g.getFullName() + " (" + l.getRelationship() + ")");
                    return m;
                }).toList())
                .orElse(List.of());
    }

    /** The signed-in user's latest actions, for the front desk. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> myActivity(int limit) {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        Optional<User> me = userRepository.findByUsername(username);
        if (me.isEmpty()) return List.of();
        return auditLogRepository.findByUser_UserIdOrderByTimestampDesc(me.get().getUserId()).stream()
                .filter(a -> !"AUTH".equals(a.getCategory()))
                .limit(limit)
                .map(a -> Map.<String, Object>of("description", Objects.toString(a.getDescription(), a.getAction()),
                        "timestamp", a.getTimestamp().toString()))
                .toList();
    }

    public Map<String, Object> brief(Student s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", s.getStudentId());
        m.put("firstName", s.getFirstName());
        m.put("lastName", s.getLastName());
        m.put("fullName", s.getFullName());
        m.put("admissionNumber", s.getAdmissionNumber());
        m.put("gender", s.getGender());
        m.put("className", s.getClassRoom() != null ? s.getClassRoom().getDisplayName() : null);
        m.put("academicYear", s.getClassRoom() != null ? s.getClassRoom().getAcademicYear() : null);
        m.put("status", RecordsService.statusLabel(s));
        return m;
    }

    private long count(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }
}
