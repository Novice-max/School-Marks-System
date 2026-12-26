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
                "SELECT count(*) FROM student_enrollments e JOIN students s ON s.student_id = e.student_id " +
                "WHERE e.academic_year = ? AND " + NEWCOMER, Long.class, year, year));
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

    // ═══════════════════════ printed lists ═══════════════════════

    /** Current-year classes with their active learners (registers, admission-number list). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> classLists(Long onlyClassId) {
        String year = academicYearService.currentYear();
        List<Map<String, Object>> out = new ArrayList<>();
        for (ClassRoom c : classRoomRepository.findByAcademicYear(year).stream()
                .sorted(Comparator.comparing(ClassRoom::getGradeLevel)).toList()) {
            if (onlyClassId != null && !onlyClassId.equals(c.getClassId())) continue;
            List<Map<String, Object>> learners = jdbc.queryForList(
                    "SELECT s.admission_number, trim(s.first_name) AS first_name, trim(s.last_name) AS last_name, s.gender " +
                    "FROM students s WHERE s.class_id = ? AND s.status = 'ACTIVE' " +
                    "ORDER BY lower(trim(s.last_name)), lower(trim(s.first_name))", c.getClassId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("classId", c.getClassId());
            m.put("name", c.getDisplayName());
            m.put("gradeLevel", c.getGradeLevel());
            m.put("academicYear", c.getAcademicYear());
            m.put("classTeacher", c.getClassTeacher() != null ? c.getClassTeacher().getFullName() : null);
            m.put("learners", learners);
            out.add(m);
        }
        return out;
    }

    /**
     * Which term of school year Y a date falls in. Term 1 = up to 30 April (an
     * admission made in December for January counts as Term 1), Term 2 = May–August,
     * Term 3 = September onwards.
     */
    public static int termOf(java.time.LocalDate d, int year) {
        if (d == null || d.isBefore(java.time.LocalDate.of(year, 5, 1))) return 1;
        return d.isBefore(java.time.LocalDate.of(year, 9, 1)) ? 2 : 3;
    }

    /**
     * SQL test: is enrollment e (of year ?) the learner's first? In the first year the
     * system holds (2026: everyone's history starts there) only a learner with an
     * admission date from December of the year before counts as new. One parameter: the year.
     */
    private static final String NEWCOMER = """
            (NOT EXISTS (SELECT 1 FROM student_enrollments p
                         WHERE p.student_id = e.student_id AND p.academic_year < e.academic_year)
             AND (e.academic_year <> (SELECT min(academic_year) FROM student_enrollments)
                  OR s.admission_date >= make_date(CAST(? AS int) - 1, 12, 1)))""";

    /**
     * Newcomers and leavers of a school year (term 0 = whole year).
     * Newcomer: the learner's first class is in that year. Leaver: left from a class of that year.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> movement(String year, int term) {
        int y = Integer.parseInt(year);
        List<Map<String, Object>> newcomers = new ArrayList<>();
        jdbc.query("""
                SELECT s.student_id, s.admission_number, trim(s.first_name) fn, trim(s.last_name) ln, s.gender, s.status,
                       COALESCE(s.admission_date, e.start_date) joined, c.grade_level, e.class_id, s.previous_school
                FROM student_enrollments e
                JOIN students s ON s.student_id = e.student_id
                JOIN classes c ON c.class_id = e.class_id
                WHERE e.academic_year = ? AND
                """ + NEWCOMER + " ORDER BY joined, s.admission_number", rs -> {
            java.time.LocalDate d = rs.getObject("joined", java.time.LocalDate.class);
            int t = termOf(d, y);
            if (term != 0 && t != term) return;
            Map<String, Object> m = row(rs, t);
            m.put("date", d);
            m.put("previousSchool", rs.getString("previous_school"));
            newcomers.add(m);
        }, year, year);
        List<Map<String, Object>> leavers = new ArrayList<>();
        jdbc.query("""
                SELECT s.student_id, s.admission_number, trim(s.first_name) fn, trim(s.last_name) ln, s.gender, s.status,
                       e.end_date left_on, c.grade_level, e.class_id
                FROM student_enrollments e
                JOIN students s ON s.student_id = e.student_id
                JOIN classes c ON c.class_id = e.class_id
                WHERE e.academic_year = ? AND e.outcome = 'LEFT'
                ORDER BY e.end_date NULLS FIRST, s.admission_number""", rs -> {
            java.time.LocalDate d = rs.getObject("left_on", java.time.LocalDate.class);
            int t = termOf(d, y);
            if (term != 0 && t != term) return;
            Map<String, Object> m = row(rs, t);
            m.put("date", d);
            leavers.add(m);
        }, year);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("academicYear", year);
        out.put("term", term);
        out.put("newcomers", newcomers);
        out.put("leavers", leavers);
        return out;
    }

    /**
     * Roll per class for the learner movement report. Roll at end = learners of the
     * year's class who had joined by the end of the period and had not left by then;
     * roll at start = roll at end − joined + left, so the columns always add up.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> movementByClass(String year, int term,
                                                     List<Map<String, Object>> joined, List<Map<String, Object>> left) {
        int y = Integer.parseInt(year);
        java.time.LocalDate end = term == 1 ? java.time.LocalDate.of(y, 4, 30)
                : term == 2 ? java.time.LocalDate.of(y, 8, 31) : java.time.LocalDate.of(y, 12, 31);
        Map<Long, Integer> roll = new HashMap<>();
        jdbc.query("""
                SELECT e.class_id, count(*) n FROM student_enrollments e
                JOIN students s ON s.student_id = e.student_id
                WHERE e.academic_year = ?
                  AND NOT (e.outcome = 'LEFT' AND COALESCE(e.end_date, DATE '1900-01-01') <= ?)
                  AND (NOT
                """ + NEWCOMER + " OR COALESCE(s.admission_date, e.start_date) <= ?) GROUP BY e.class_id", rs -> { roll.put(rs.getLong("class_id"), rs.getInt("n")); }, year, end, year, end);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ClassRoom c : classRoomRepository.findByAcademicYear(year).stream()
                .sorted(Comparator.comparing(ClassRoom::getGradeLevel)).toList()) {
            long id = c.getClassId();
            int j = (int) joined.stream().filter(r -> Objects.equals(r.get("classId"), id)).count();
            int l = (int) left.stream().filter(r -> Objects.equals(r.get("classId"), id)).count();
            int e = roll.getOrDefault(id, 0);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("classId", id);
            m.put("name", c.getDisplayName().replace(" (JSS)", ""));
            m.put("start", e - j + l);
            m.put("joined", j);
            m.put("left", l);
            m.put("end", e);
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> row(java.sql.ResultSet rs, int term) throws java.sql.SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", rs.getLong("student_id"));
        m.put("admissionNumber", rs.getString("admission_number"));
        m.put("fullName", rs.getString("fn") + " " + rs.getString("ln"));
        m.put("gender", rs.getString("gender"));
        int g = rs.getInt("grade_level");
        m.put("gradeLevel", g);
        m.put("classId", rs.getLong("class_id"));
        m.put("className", g == -2 ? "Playgroup" : g == -1 ? "PP1" : g == 0 ? "PP2" : "Grade " + g);
        m.put("term", term);
        String st = rs.getString("status");
        m.put("status", "ACTIVE".equals(st) ? "Active" : "LEFT".equals(st) ? "Left" : "Graduated");
        return m;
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
