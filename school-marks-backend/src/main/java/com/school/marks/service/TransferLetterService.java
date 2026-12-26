package com.school.marks.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.school.marks.model.*;
import com.school.marks.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * School transfer letters for learners who have left (or finished Grade 9).
 *
 * The letter carries a small 8-digit code with no label. It is worked out from what the
 * letter says (admission number, name, date of birth, class and year left, class and month
 * joined, KEMIS and assessment numbers) with a secret key kept only in the database, so:
 *  - the same learner always gets the same code (a reprint matches);
 *  - change any of those details on a scanned copy and the code no longer fits;
 *  - nobody can work out a valid code without the key.
 * Every print is logged with what was printed. Only the superadmin can look a code up.
 */
@Service
@RequiredArgsConstructor
public class TransferLetterService {

    private final StudentRepository studentRepository;
    private final StudentEnrollmentRepository enrollmentRepository;
    private final TransferLetterRepository letterRepository;
    private final AppSettingRepository settingRepository;
    private final OfficePrintService printService;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    private static final String KEY_NAME = "transfer_letter_key";
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    /** What the letter will say, and which details the office still has to give. */
    @Transactional(readOnly = true)
    public Map<String, Object> info(Long studentId) {
        Facts f = facts(studentId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fullName", f.fullName);
        m.put("admissionNumber", f.adm);
        m.put("dateOfBirth", f.dob);
        m.put("gradeLeft", f.gradeLeft);
        m.put("classLeft", className(f.gradeLeft));
        m.put("leftMonth", f.leftMonth == null ? null : f.leftMonth.toString());
        m.put("joinedGrade", f.joinedGrade);
        m.put("joinedMonth", f.joinedMonth == null ? null : f.joinedMonth.toString());
        m.put("kemis", f.gradeLeft >= 1 ? f.kemis : null);
        m.put("assessment", f.gradeLeft >= 3 ? f.assessment : null);
        List<String> needs = new ArrayList<>();
        if (f.dob == null) needs.add("dateOfBirth");
        if (f.joinedGrade == null) needs.add("joinedGrade");
        if (f.joinedMonth == null) needs.add("joinedMonth");
        if (f.leftMonth == null) needs.add("leftMonth");
        m.put("needs", needs);
        List<String> warnings = new ArrayList<>();
        if (f.gradeLeft >= 1 && blank(f.kemis)) warnings.add("No KEMIS number on record — the letter will leave it out.");
        if (f.gradeLeft >= 3 && blank(f.assessment)) warnings.add("No assessment number on record — the letter will leave it out.");
        m.put("warnings", warnings);
        return m;
    }

    /**
     * Saves any details the office filled in (only ones the system did not know),
     * logs the letter and returns the PDF.
     */
    @Transactional
    public byte[] issue(Long studentId, Map<String, Object> body) throws Exception {
        Student s = studentRepository.findById(studentId).orElseThrow(() -> new NoSuchElementException("Learner not found"));
        Facts f = facts(studentId);

        if (f.dob == null) {
            LocalDate d = parseDate(body.get("dateOfBirth"), "date of birth");
            if (d.isAfter(LocalDate.now().minusYears(1))) throw new IllegalArgumentException("Check the date of birth");
            s.setDateOfBirth(d);
        }
        if (f.joinedGrade == null) {
            Object g = body.get("joinedGrade");
            if (g == null || g.toString().isBlank()) throw new IllegalArgumentException("Choose the class the learner joined in");
            int grade = Integer.parseInt(g.toString().trim());
            if (grade < -2 || grade > 9) throw new IllegalArgumentException("Unknown class");
            s.setAdmissionGradeLevel(grade);
        }
        if (f.joinedMonth == null) {
            YearMonth ym = parseMonth(body.get("joinedMonth"), "month the learner joined");
            if (s.getAdmissionDate() == null) s.setAdmissionDate(ym.atDay(1));
        }
        if (f.leftMonth == null) {
            YearMonth ym = parseMonth(body.get("leftMonth"), "month the learner left");
            StudentEnrollment last = f.lastEnrollment;
            last.setEndDate(ym.atDay(1));
            enrollmentRepository.save(last);
        }
        studentRepository.save(s);

        Facts done = facts(studentId);
        if (done.joinedMonth.isAfter(done.leftMonth)) throw new IllegalArgumentException("The joining month is after the leaving month");
        if (done.joinedGrade > done.gradeLeft) throw new IllegalArgumentException("The class joined is above the class left");
        if (done.leftMonth.isAfter(YearMonth.now())) throw new IllegalArgumentException("The leaving month is in the future");

        Map<String, String> letter = printed(done);
        String code = code(letter);
        letterRepository.save(TransferLetter.builder()
                .studentId(studentId).code(code).snapshot(json.writeValueAsString(letter))
                .issuedBy(currentUser()).build());
        return printService.transferLetter(letter, code);
    }

    /** Superadmin: who was given the letter carrying this code, and what it said. */
    @Transactional(readOnly = true)
    public Map<String, Object> verify(String code) throws Exception {
        String c = code == null ? "" : code.replaceAll("\\D", "");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", c);
        List<TransferLetter> found = letterRepository.findByCodeOrderByIssuedAtDesc(c);
        m.put("found", !found.isEmpty());
        List<Map<String, Object>> issues = new ArrayList<>();
        for (TransferLetter l : found) issues.add(view(l));
        m.put("issues", issues);
        return m;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> recent() throws Exception {
        List<Map<String, Object>> out = new ArrayList<>();
        for (TransferLetter l : letterRepository.findTop50ByOrderByIssuedAtDesc()) out.add(view(l));
        return out;
    }

    private Map<String, Object> view(TransferLetter l) throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, String> snap = json.readValue(l.getSnapshot(), LinkedHashMap.class);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", l.getCode());
        m.put("issuedAt", l.getIssuedAt());
        m.put("issuedBy", l.getIssuedBy());
        m.put("studentId", l.getStudentId());
        m.put("letter", snap);
        // The log row itself must still fit its code (catches a database edit)
        m.put("intact", code(snap).equals(l.getCode()));
        return m;
    }

    // ── what the system knows ──

    private static final class Facts {
        String fullName, adm, kemis, assessment;
        LocalDate dob;
        int gradeLeft;
        Integer joinedGrade;
        YearMonth joinedMonth, leftMonth;
        StudentEnrollment lastEnrollment;
    }

    private Facts facts(Long studentId) {
        Student s = studentRepository.findById(studentId).orElseThrow(() -> new NoSuchElementException("Learner not found"));
        if (s.getStatus() == Student.Status.ACTIVE)
            throw new IllegalArgumentException("Mark " + s.getFullName() + " as left before printing a transfer letter");
        List<StudentEnrollment> all = enrollmentRepository.findByStudent_StudentIdOrderByAcademicYearAsc(studentId);
        StudentEnrollment last = all.stream()
                .filter(e -> e.getOutcome() == StudentEnrollment.Outcome.LEFT || e.getOutcome() == StudentEnrollment.Outcome.GRADUATED)
                .reduce((a, b) -> b)
                .orElseThrow(() -> new IllegalArgumentException("No leaving is recorded for " + s.getFullName()));
        StudentEnrollment first = all.get(0);

        Facts f = new Facts();
        f.fullName = (s.getFirstName().trim() + " " + s.getLastName().trim()).replaceAll("\\s+", " ");
        f.adm = s.getAdmissionNumber().trim();
        f.dob = s.getDateOfBirth();
        f.kemis = trim(s.getKemisUli());
        f.assessment = trim(s.getAssessmentNumber());
        f.gradeLeft = last.getClassRoom().getGradeLevel();
        f.lastEnrollment = last;
        f.leftMonth = last.getEndDate() == null ? null : YearMonth.from(last.getEndDate());

        // History starts in the system's first year; a first class in that year is only
        // known to be the joining class if the admission date says they joined then.
        String firstYear = jdbc.queryForObject("SELECT min(academic_year) FROM student_enrollments", String.class);
        boolean joinedInSystem = !first.getAcademicYear().equals(firstYear)
                || (s.getAdmissionDate() != null
                    && !s.getAdmissionDate().isBefore(LocalDate.of(Integer.parseInt(firstYear) - 1, 12, 1)));
        f.joinedGrade = s.getAdmissionGradeLevel() != null ? s.getAdmissionGradeLevel()
                : joinedInSystem ? first.getClassRoom().getGradeLevel() : null;
        f.joinedMonth = s.getAdmissionDate() != null ? YearMonth.from(s.getAdmissionDate())
                : !first.getAcademicYear().equals(firstYear) ? YearMonth.from(first.getStartDate()) : null;
        return f;
    }

    /** Exactly what the letter prints. Numbers only appear from the class that needs them. */
    private Map<String, String> printed(Facts f) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("name", f.fullName.toUpperCase(Locale.ROOT));
        m.put("joinedClass", className(f.joinedGrade));
        m.put("joinedMonth", f.joinedMonth.format(MONTH).toUpperCase(Locale.ROOT));
        m.put("leftMonth", f.leftMonth.format(MONTH).toUpperCase(Locale.ROOT));
        m.put("classLeft", className(f.gradeLeft));
        m.put("dateOfBirth", longDate(f.dob));
        m.put("admissionNumber", f.adm);
        m.put("kemis", f.gradeLeft >= 1 && !blank(f.kemis) ? f.kemis.toUpperCase(Locale.ROOT) : "");
        m.put("assessment", f.gradeLeft >= 3 && !blank(f.assessment) ? f.assessment.toUpperCase(Locale.ROOT) : "");
        return m;
    }

    // ── the code ──

    /** 8 digits from HMAC-SHA256(key, every detail printed on the letter). */
    String code(Map<String, String> letter) {
        try {
            String text = "v1|" + String.join("|",
                    letter.get("admissionNumber"), letter.get("name"), letter.get("dateOfBirth"),
                    letter.get("classLeft"), letter.get("leftMonth"), letter.get("joinedClass"),
                    letter.get("joinedMonth"), letter.get("kemis"), letter.get("assessment"));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key(), "HmacSHA256"));
            byte[] h = mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
            long n = 0;
            for (int i = 0; i < 6; i++) n = (n << 8) | (h[i] & 0xff);
            return String.format("%08d", n % 100_000_000L);
        } catch (Exception e) {
            throw new IllegalStateException("Could not work out the letter code", e);
        }
    }

    /** The signing key: made once, at random, and kept in the database. */
    private synchronized byte[] key() {
        AppSetting k = settingRepository.findById(KEY_NAME).orElse(null);
        if (k == null) {
            byte[] b = new byte[32];
            new SecureRandom().nextBytes(b);
            jdbc.update("INSERT INTO app_settings (setting_key, setting_value) VALUES (?, ?) ON CONFLICT (setting_key) DO NOTHING",
                    KEY_NAME, Base64.getEncoder().encodeToString(b));
            k = settingRepository.findById(KEY_NAME).orElseThrow();
        }
        return Base64.getDecoder().decode(k.getValue());
    }

    // ── helpers ──

    static String className(Integer g) {
        if (g == null) return null;
        return switch (g) {
            case -2 -> "PLAY GROUP";
            case -1 -> "PP1";
            case 0 -> "PP2";
            default -> "GRADE " + g;
        };
    }

    private static String longDate(LocalDate d) {
        int day = d.getDayOfMonth();
        String suffix = (day % 100 >= 11 && day % 100 <= 13) ? "TH"
                : switch (day % 10) { case 1 -> "ST"; case 2 -> "ND"; case 3 -> "RD"; default -> "TH"; };
        return day + suffix + " " + d.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)).toUpperCase(Locale.ROOT);
    }

    private static YearMonth parseMonth(Object v, String what) {
        if (v == null || v.toString().isBlank()) throw new IllegalArgumentException("Enter the " + what);
        try { return YearMonth.parse(v.toString().trim().substring(0, 7)); }
        catch (Exception e) { throw new IllegalArgumentException("Enter the " + what + " as a month and year"); }
    }

    private static LocalDate parseDate(Object v, String what) {
        if (v == null || v.toString().isBlank()) throw new IllegalArgumentException("Enter the " + what);
        try { return LocalDate.parse(v.toString().trim()); }
        catch (Exception e) { throw new IllegalArgumentException("Enter the " + what + " as a date"); }
    }

    private static String trim(String s) { return s == null ? null : s.trim(); }
    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private static String currentUser() {
        var a = SecurityContextHolder.getContext().getAuthentication();
        return a == null ? null : a.getName();
    }
}
