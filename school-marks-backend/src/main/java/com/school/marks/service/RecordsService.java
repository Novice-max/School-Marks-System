package com.school.marks.service;

import com.school.marks.model.*;
import com.school.marks.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Student records: admissions, profile edits, leaving, guardians.
 * Who may call what is decided in SecurityConfig (SECRETARY, ADMIN and
 * SUPERADMIN write; HEADTEACHER reads).
 */
@Service
@RequiredArgsConstructor
public class RecordsService {

    private static final LocalDate EARLIEST_DOB = LocalDate.of(1990, 1, 1);
    private static final Set<String> GENDERS = Set.of("Male", "Female");

    private final StudentRepository studentRepository;
    private final ClassRoomRepository classRoomRepository;
    private final GuardianRepository guardianRepository;
    private final StudentGuardianRepository linkRepository;
    private final StudentEnrollmentRepository enrollmentRepository;
    private final EnrollmentService enrollmentService;
    private final AcademicYearService academicYearService;
    private final AuditService audit;

    /**
     * Where the search for a free admission number starts (env ADMISSION_NUMBER_FLOOR,
     * default 1116). The system suggests the first unused number from here up, so a
     * number freed by a cancelled admission (1116) is used again before 1118, 1119…
     * Set it to 0 to always suggest highest + 1.
     */
    @Value("${app.records.admission-floor:1116}")
    private long admissionFloor;

    // ═══════════════════════ admission numbers ═══════════════════════

    @Transactional(readOnly = true)
    public String nextAdmissionNumber() {
        Long max = studentRepository.maxNumericAdmissionNumber();
        long n = admissionFloor > 0 ? admissionFloor : (max == null ? 1 : max + 1);
        while (studentRepository.existsByAdmissionNumber(String.valueOf(n))) n++;
        return String.valueOf(n);
    }

    // ═══════════════════════ admit / edit ═══════════════════════

    public static class DuplicateLearnerException extends RuntimeException {
        public final List<Map<String, Object>> matches;
        public DuplicateLearnerException(List<Map<String, Object>> matches) {
            super("A learner with this name is already on record");
            this.matches = matches;
        }
    }

    @Transactional
    public Student admit(Map<String, Object> body) {
        String first = name(body, "firstName", "First name");
        String last  = name(body, "lastName", "Last name");
        LocalDate dob = date(body, "dateOfBirth");
        checkDob(dob);

        Long classId = classIdFrom(body);
        ClassRoom classRoom = classRoomRepository.findById(classId)
                .orElseThrow(() -> new NoSuchElementException("Class not found"));
        String currentYear = academicYearService.currentYear();
        if (!currentYear.equals(classRoom.getAcademicYear()))
            throw new IllegalArgumentException("New learners can only be admitted to a " + currentYear + " class.");

        String adm = str(body, "admissionNumber");
        if (adm == null) adm = nextAdmissionNumber();
        if (!adm.matches("\\d{1,9}"))
            throw new IllegalArgumentException("Admission number must be a plain number (digits only)");
        if (studentRepository.existsByAdmissionNumber(adm))
            throw new IllegalArgumentException("Admission number " + adm + " is already taken");

        if (!Boolean.TRUE.equals(body.get("confirmDuplicate"))) {
            List<Map<String, Object>> same = studentRepository.findBySameName(first, last).stream()
                    .filter(s -> dob == null || s.getDateOfBirth() == null || dob.equals(s.getDateOfBirth()))
                    .map(this::brief).toList();
            if (!same.isEmpty()) throw new DuplicateLearnerException(same);
        }

        Student s = Student.builder()
                .firstName(first).lastName(last)
                .admissionNumber(adm)
                .gender(gender(body))
                .dateOfBirth(dob)
                .parentContact(str(body, "parentContact"))
                .classRoom(classRoom)
                .admissionDate(Optional.ofNullable(date(body, "admissionDate")).orElse(EnrollmentService.today()))
                .build();
        applyIdentifiers(s, body);
        s.setPreviousSchool(str(body, "previousSchool"));
        checkAdmissionDate(s.getAdmissionDate());

        Student saved = studentRepository.save(s);
        enrollmentService.enrollNew(saved, classRoom);
        audit.record(AuditService.STUDENTS, "CREATE", "students", saved.getStudentId(),
                "Admitted " + saved.getFullName() + " (" + adm + ") to " + classRoom.getDisplayName());
        return saved;
    }

    /** Only the keys present in the body are changed; a blank optional field is cleared. */
    @Transactional
    public Student update(Long studentId, Map<String, Object> body) {
        Student s = requireStudent(studentId);
        String before = snapshot(s);

        if (body.containsKey("firstName")) s.setFirstName(name(body, "firstName", "First name"));
        if (body.containsKey("lastName"))  s.setLastName(name(body, "lastName", "Last name"));
        if (body.containsKey("admissionNumber")) {
            String adm = str(body, "admissionNumber");
            if (adm == null) throw new IllegalArgumentException("Admission number can't be empty");
            if (!adm.equals(s.getAdmissionNumber())) {
                if (!adm.matches("\\d{1,9}"))
                    throw new IllegalArgumentException("Admission number must be a plain number (digits only)");
                studentRepository.findByAdmissionNumber(adm).ifPresent(o -> {
                    throw new IllegalArgumentException("Admission number " + adm + " belongs to " + o.getFullName());
                });
                s.setAdmissionNumber(adm);
            }
        }
        if (body.containsKey("gender"))        s.setGender(gender(body));
        if (body.containsKey("dateOfBirth"))   { LocalDate d = date(body, "dateOfBirth"); checkDob(d); s.setDateOfBirth(d); }
        if (body.containsKey("parentContact")) s.setParentContact(str(body, "parentContact"));
        if (body.containsKey("admissionDate")) { LocalDate d = date(body, "admissionDate"); checkAdmissionDate(d); s.setAdmissionDate(d); }
        if (body.containsKey("previousSchool")) s.setPreviousSchool(str(body, "previousSchool"));
        if (body.containsKey("admissionGradeLevel")) {
            String g = str(body, "admissionGradeLevel");
            if (g == null) s.setAdmissionGradeLevel(null);
            else {
                int grade;
                try { grade = Integer.parseInt(g); } catch (NumberFormatException e) { throw new IllegalArgumentException("Unknown class"); }
                if (grade < -2 || grade > 9) throw new IllegalArgumentException("Unknown class");
                if (s.getClassRoom() != null && grade > s.getClassRoom().getGradeLevel())
                    throw new IllegalArgumentException("The class joined in can't be above the learner's class");
                s.setAdmissionGradeLevel(grade);
            }
        }
        applyIdentifiers(s, body);

        Student saved = studentRepository.save(s);
        String after = snapshot(saved);
        if (!after.equals(before))
            audit.record(AuditService.STUDENTS, "UPDATE", "students", studentId,
                    "Edited record of " + saved.getFullName() + " (" + saved.getAdmissionNumber() + ")", before, after);
        return saved;
    }

    @Transactional
    public void leave(Long studentId) {
        Student s = requireStudent(studentId);
        if (s.getStatus() != Student.Status.ACTIVE)
            throw new IllegalArgumentException(s.getFullName() + " is already " + s.getStatus().name().toLowerCase());
        enrollmentService.markLeft(s);
        audit.record(AuditService.STUDENTS, "DEACTIVATE", "students", studentId,
                "Marked " + s.getFullName() + " (" + s.getAdmissionNumber() + ") as left");
    }

    @Transactional
    public void reactivate(Long studentId) {
        Student s = requireStudent(studentId);
        enrollmentService.reactivate(s, academicYearService.currentYear());
        audit.record(AuditService.STUDENTS, "ACTIVATE", "students", studentId,
                "Reactivated " + s.getFullName() + " (" + s.getAdmissionNumber() + ")");
    }

    // ═══════════════════════ profile ═══════════════════════

    @Transactional(readOnly = true)
    public Map<String, Object> profile(Long studentId) {
        Student s = requireStudent(studentId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("student", s);
        m.put("statusLabel", statusLabel(s));
        m.put("guardians", linkRepository.findForStudent(studentId).stream().map(this::guardianView).toList());
        m.put("enrollments", enrollmentRepository.findByStudent_StudentIdOrderByAcademicYearAsc(studentId).stream()
                .map(e -> {
                    Map<String, Object> x = new LinkedHashMap<>();
                    x.put("academicYear", e.getAcademicYear());
                    x.put("className", e.getClassRoom().getDisplayName());
                    x.put("outcome", e.getOutcome().name());
                    x.put("startDate", e.getStartDate());
                    x.put("endDate", e.getEndDate());
                    return x;
                }).toList());
        return m;
    }

    public static String statusLabel(Student s) {
        return switch (s.getStatus()) {
            case ACTIVE -> "Active";
            case LEFT -> "Left";
            case GRADUATED -> "Graduated";
        };
    }

    // ═══════════════════════ guardians ═══════════════════════

    /** Who already uses this phone number, so the office can link instead of retyping. */
    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> guardianByPhone(String rawPhone) {
        String phone;
        try { phone = PhoneNumbers.normalise(rawPhone); } catch (IllegalArgumentException e) { return Optional.empty(); }
        return guardianRepository.findByPhone(phone).map(g -> {
            Map<String, Object> m = guardianFields(g);
            m.put("children", linkRepository.findForGuardian(g.getGuardianId()).stream()
                    .map(l -> brief(l.getStudent())).toList());
            return m;
        });
    }

    /**
     * Link a guardian to a learner. Either {guardianId} for an existing guardian
     * (a sibling's parent), or the guardian's details for a new one. A new
     * guardian whose phone is already registered is refused with a pointer to
     * the existing record, so the same parent isn't typed twice.
     */
    @Transactional
    public Map<String, Object> addGuardian(Long studentId, Map<String, Object> body) {
        Student s = requireStudent(studentId);
        String relationship = relationship(body);

        Guardian g;
        Object gid = body.get("guardianId");
        if (gid != null && !gid.toString().isBlank()) {
            g = guardianRepository.findById(Long.valueOf(gid.toString()))
                    .orElseThrow(() -> new NoSuchElementException("Guardian not found"));
            if (linkRepository.findByStudent_StudentIdAndGuardian_GuardianId(studentId, g.getGuardianId()).isPresent())
                throw new IllegalArgumentException(g.getFullName() + " is already linked to " + s.getFullName());
        } else {
            String phone = PhoneNumbers.normalise(str(body, "phone"));
            guardianRepository.findByPhone(phone).ifPresent(existing -> {
                throw new IllegalArgumentException(PhoneNumbers.display(phone) + " is already registered to "
                        + existing.getFullName() + ". Link the existing guardian instead.");
            });
            g = Guardian.builder().phone(phone).build();
            applyGuardianDetails(g, body, true);
            g = guardianRepository.save(g);
        }

        boolean first = linkRepository.findForStudent(studentId).isEmpty();
        boolean primary = first || Boolean.TRUE.equals(body.get("isPrimary"));
        if (primary) clearPrimary(studentId);
        StudentGuardian link = linkRepository.save(StudentGuardian.builder()
                .student(s).guardian(g).relationship(relationship).isPrimary(primary).build());

        audit.record(AuditService.STUDENTS, "UPDATE", "student_guardians", studentId,
                "Linked " + relationship.toLowerCase() + " " + g.getFullName() + " to " + s.getFullName());
        return guardianView(link);
    }

    /** Edit a guardian's own details (shared by all their children). */
    @Transactional
    public Map<String, Object> updateGuardian(Long guardianId, Map<String, Object> body) {
        Guardian g = guardianRepository.findById(guardianId)
                .orElseThrow(() -> new NoSuchElementException("Guardian not found"));
        String before = guardianSnapshot(g);
        if (body.containsKey("phone")) {
            String phone = PhoneNumbers.normalise(str(body, "phone"));
            guardianRepository.findByPhone(phone).filter(o -> !o.getGuardianId().equals(guardianId)).ifPresent(o -> {
                throw new IllegalArgumentException(PhoneNumbers.display(phone) + " is already registered to " + o.getFullName());
            });
            g.setPhone(phone);
        }
        applyGuardianDetails(g, body, false);
        guardianRepository.save(g);
        String after = guardianSnapshot(g);
        if (!after.equals(before))
            audit.record(AuditService.STUDENTS, "UPDATE", "guardians", guardianId,
                    "Edited guardian " + g.getFullName(), before, after);
        return guardianFields(g);
    }

    /** Change how a guardian relates to this learner, or make them the primary contact. */
    @Transactional
    public Map<String, Object> updateLink(Long studentId, Long guardianId, Map<String, Object> body) {
        StudentGuardian link = requireLink(studentId, guardianId);
        if (body.containsKey("relationship")) link.setRelationship(relationship(body));
        if (Boolean.TRUE.equals(body.get("isPrimary")) && !link.getIsPrimary()) {
            clearPrimary(studentId);
            link.setIsPrimary(true);
        }
        linkRepository.save(link);
        return guardianView(link);
    }

    /** Remove the link. A guardian left with no children is deleted. */
    @Transactional
    public void unlink(Long studentId, Long guardianId) {
        StudentGuardian link = requireLink(studentId, guardianId);
        Guardian g = link.getGuardian();
        Student s = link.getStudent();
        boolean wasPrimary = link.getIsPrimary();
        linkRepository.delete(link);
        linkRepository.flush();
        if (wasPrimary) {
            linkRepository.findForStudent(studentId).stream().findFirst().ifPresent(next -> {
                next.setIsPrimary(true);
                linkRepository.save(next);
            });
        }
        if (linkRepository.countByGuardian_GuardianId(guardianId) == 0) guardianRepository.delete(g);
        audit.record(AuditService.STUDENTS, "UPDATE", "student_guardians", studentId,
                "Removed guardian " + g.getFullName() + " from " + s.getFullName());
    }

    // ═══════════════════════ helpers ═══════════════════════

    private Student requireStudent(Long id) {
        return studentRepository.findById(id).orElseThrow(() -> new NoSuchElementException("Student not found"));
    }

    private StudentGuardian requireLink(Long studentId, Long guardianId) {
        return linkRepository.findByStudent_StudentIdAndGuardian_GuardianId(studentId, guardianId)
                .orElseThrow(() -> new NoSuchElementException("This guardian is not linked to this learner"));
    }

    private void clearPrimary(Long studentId) {
        for (StudentGuardian l : linkRepository.findForStudent(studentId)) {
            if (l.getIsPrimary()) { l.setIsPrimary(false); linkRepository.save(l); }
        }
        linkRepository.flush();
    }

    private void applyIdentifiers(Student s, Map<String, Object> body) {
        if (body.containsKey("kemisUli")) {
            String v = upper(str(body, "kemisUli"));
            if (v != null) studentRepository.findByKemisUli(v).filter(o -> !o.getStudentId().equals(s.getStudentId()))
                    .ifPresent(o -> { throw new IllegalArgumentException("KEMIS number " + v + " belongs to " + o.getFullName()); });
            s.setKemisUli(v);
        }
        if (body.containsKey("assessmentNumber")) {
            String v = upper(str(body, "assessmentNumber"));
            if (v != null) studentRepository.findByAssessmentNumber(v).filter(o -> !o.getStudentId().equals(s.getStudentId()))
                    .ifPresent(o -> { throw new IllegalArgumentException("Assessment number " + v + " belongs to " + o.getFullName()); });
            s.setAssessmentNumber(v);
        }
        if (body.containsKey("birthCertificateNumber")) {
            String v = upper(str(body, "birthCertificateNumber"));
            if (v != null) studentRepository.findByBirthCertificateNumber(v).filter(o -> !o.getStudentId().equals(s.getStudentId()))
                    .ifPresent(o -> { throw new IllegalArgumentException("Birth certificate number " + v + " belongs to " + o.getFullName()); });
            s.setBirthCertificateNumber(v);
        }
    }

    private void applyGuardianDetails(Guardian g, Map<String, Object> body, boolean isNew) {
        if (isNew || body.containsKey("fullName")) {
            String n = str(body, "fullName");
            if (n == null || n.length() < 2) throw new IllegalArgumentException("Guardian's full name is required");
            if (n.length() > 120) throw new IllegalArgumentException("Guardian's name is too long");
            g.setFullName(n);
        }
        if (isNew || body.containsKey("altPhone"))   g.setAltPhone(PhoneNumbers.normaliseOptional(str(body, "altPhone")));
        if (isNew || body.containsKey("email")) {
            String e = str(body, "email");
            if (e != null && !e.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw new IllegalArgumentException("Not a valid email: " + e);
            g.setEmail(e);
        }
        if (isNew || body.containsKey("residence"))  g.setResidence(limit(str(body, "residence"), 120, "Residence"));
        if (isNew || body.containsKey("occupation")) g.setOccupation(limit(str(body, "occupation"), 80, "Occupation"));
    }

    private Map<String, Object> guardianFields(Guardian g) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("guardianId", g.getGuardianId());
        m.put("fullName", g.getFullName());
        m.put("phone", PhoneNumbers.display(g.getPhone()));
        m.put("altPhone", PhoneNumbers.display(g.getAltPhone()));
        m.put("email", g.getEmail());
        m.put("residence", g.getResidence());
        m.put("occupation", g.getOccupation());
        return m;
    }

    private Map<String, Object> guardianView(StudentGuardian l) {
        Map<String, Object> m = guardianFields(l.getGuardian());
        m.put("relationship", l.getRelationship());
        m.put("isPrimary", l.getIsPrimary());
        Long self = l.getStudent().getStudentId();
        m.put("otherChildren", linkRepository.findForGuardian(l.getGuardian().getGuardianId()).stream()
                .filter(x -> !x.getStudent().getStudentId().equals(self))
                .map(x -> brief(x.getStudent())).toList());
        return m;
    }

    private Map<String, Object> brief(Student s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", s.getStudentId());
        m.put("fullName", s.getFullName());
        m.put("admissionNumber", s.getAdmissionNumber());
        m.put("className", s.getClassRoom() != null ? s.getClassRoom().getDisplayName() + " " + s.getClassRoom().getAcademicYear() : null);
        m.put("dateOfBirth", s.getDateOfBirth());
        m.put("status", statusLabel(s));
        return m;
    }

    private static String snapshot(Student s) {
        return "name=" + s.getFullName() + "; adm=" + nz(s.getAdmissionNumber()) + "; gender=" + nz(s.getGender())
                + "; dob=" + nz(s.getDateOfBirth()) + "; kemis=" + nz(s.getKemisUli())
                + "; assessment=" + nz(s.getAssessmentNumber()) + "; birthCert=" + nz(s.getBirthCertificateNumber())
                + "; admitted=" + nz(s.getAdmissionDate()) + "; joinedGrade=" + nz(s.getAdmissionGradeLevel()) + "; previousSchool=" + nz(s.getPreviousSchool())
                + "; parentContact=" + nz(s.getParentContact());
    }

    private static String guardianSnapshot(Guardian g) {
        return "name=" + g.getFullName() + "; phone=" + nz(g.getPhone()) + "; alt=" + nz(g.getAltPhone())
                + "; email=" + nz(g.getEmail()) + "; residence=" + nz(g.getResidence()) + "; occupation=" + nz(g.getOccupation());
    }

    private static String nz(Object v) { return v == null ? "" : v.toString(); }

    static String str(Map<String, Object> body, String key) {
        Object v = body.get(key);
        if (v == null) return null;
        String t = v.toString().trim().replaceAll("\\s+", " ");
        return t.isEmpty() ? null : t;
    }

    private static String upper(String v) { return v == null ? null : v.toUpperCase(Locale.ROOT).replace(" ", ""); }

    private static String limit(String v, int max, String label) {
        if (v != null && v.length() > max) throw new IllegalArgumentException(label + " is too long (max " + max + ")");
        return v;
    }

    private static String name(Map<String, Object> body, String key, String label) {
        String v = str(body, key);
        if (v == null) throw new IllegalArgumentException(label + " is required");
        if (v.length() > 60) throw new IllegalArgumentException(label + " is too long");
        return v;
    }

    private static String gender(Map<String, Object> body) {
        String g = str(body, "gender");
        if (g == null) return null;
        if (g.equalsIgnoreCase("M")) return "Male";      // older records use M / F
        if (g.equalsIgnoreCase("F")) return "Female";
        String norm = g.substring(0, 1).toUpperCase() + g.substring(1).toLowerCase();
        if (!GENDERS.contains(norm)) throw new IllegalArgumentException("Gender must be Male or Female");
        return norm;
    }

    private static String relationship(Map<String, Object> body) {
        String r = str(body, "relationship");
        if (r == null) throw new IllegalArgumentException("Relationship is required (e.g. Mother, Father, Guardian)");
        if (r.length() > 30) throw new IllegalArgumentException("Relationship is too long");
        return r.substring(0, 1).toUpperCase() + r.substring(1);
    }

    private static LocalDate date(Map<String, Object> body, String key) {
        String v = str(body, key);
        if (v == null) return null;
        try { return LocalDate.parse(v.length() > 10 ? v.substring(0, 10) : v); }
        catch (DateTimeParseException e) { throw new IllegalArgumentException("Invalid date: " + v + " (use YYYY-MM-DD)"); }
    }

    private static void checkDob(LocalDate dob) {
        if (dob == null) return;
        if (dob.isAfter(EnrollmentService.today())) throw new IllegalArgumentException("Date of birth can't be in the future");
        if (dob.isBefore(EARLIEST_DOB)) throw new IllegalArgumentException("Date of birth looks wrong: " + dob);
    }

    private static void checkAdmissionDate(LocalDate d) {
        if (d != null && d.isAfter(EnrollmentService.today().plusDays(60)))
            throw new IllegalArgumentException("Admission date is too far in the future: " + d);
    }

    private static Long classIdFrom(Map<String, Object> body) {
        Object id = body.get("classId");
        if (id == null && body.get("classRoom") instanceof Map<?, ?> cr) id = cr.get("classId");
        if (id == null || id.toString().isBlank()) throw new IllegalArgumentException("Choose a class");
        try { return Long.valueOf(id.toString()); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Invalid class"); }
    }
}
