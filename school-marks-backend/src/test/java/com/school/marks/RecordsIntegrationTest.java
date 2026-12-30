package com.school.marks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.school.marks.model.*;
import com.school.marks.repository.*;
import com.school.marks.security.JwtUtil;
import com.school.marks.service.AuthService;
import com.school.marks.service.EnrollmentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

/**
 * Records stage 1 through the real security chain (JWT → role rules → controller).
 * Same rules as PromotionIntegrationTest: needs TEST_DATABASE_URL, wipes that database.
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = ".+")
class RecordsIntegrationTest {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv("TEST_DATABASE_URL"));
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_DATABASE_USERNAME", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", ""));
        r.add("spring.jpa.hibernate.ddl-auto", () -> "create");
        r.add("jwt.secret", () -> "cmVjb3Jkcy10ZXN0LXNlY3JldC1yZWNvcmRzLXRlc3Qtc2VjcmV0LXJlY29yZHMtdGVzdC1zZWNyZXQtNjRiIQ==");
    }

    @Autowired com.school.marks.service.FeeService feeService;
    @Autowired com.school.marks.service.OfficeService officeService;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;
    @Autowired JwtUtil jwt;
    @Autowired PasswordEncoder encoder;
    @Autowired UserRepository userRepo;
    @Autowired TeacherRepository teacherRepo;
    @Autowired AcademicYearRepository yearRepo;
    @Autowired ClassRoomRepository classRepo;
    @Autowired StudentRepository studentRepo;
    @Autowired EnrollmentService enrollments;

    String secretary, admin, head, teacher, superadmin;
    ClassRoom g4;
    Student existing;

    @BeforeEach
    void seed() {
        jdbc.execute("TRUNCATE student_guardians, guardians, marks, exams, teacher_subject_assignments, student_enrollments, "
                + "students, classes, academic_years, subjects, audit_log, users, teachers, transfer_letters, "
                + "fee_charges, fee_opening_balances, fee_receipts, fee_excel_figures, fee_terms_closed, fee_invoices RESTART IDENTITY CASCADE");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_enrollment_one_open ON student_enrollments (student_id) WHERE outcome = 'IN_PROGRESS'");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_student_guardians_one_primary ON student_guardians (student_id) WHERE is_primary");

        yearRepo.save(AcademicYear.builder().academicYear("2027").isCurrent(true).build());
        g4 = classRepo.save(ClassRoom.builder().gradeLevel(4).levelType("upper_primary").academicYear("2027").build());
        existing = studentRepo.save(Student.builder().firstName("Mary").lastName("Wanjiru").admissionNumber("1117")
                .gender("Female").dateOfBirth(java.time.LocalDate.of(2017, 3, 4)).classRoom(g4).build());
        enrollments.enrollNew(existing, g4);

        // History starts in 2026 (like production): one learner who graduated then
        ClassRoom g9old = classRepo.save(ClassRoom.builder().gradeLevel(9).levelType("junior_secondary").academicYear("2026").build());
        Student grad = Student.builder().firstName("Old").lastName("Leaver").admissionNumber("200").gender("Male").classRoom(g9old).build();
        grad.setStatus(Student.Status.GRADUATED);
        grad = studentRepo.save(grad);
        jdbc.update("INSERT INTO student_enrollments (student_id, class_id, academic_year, start_date, end_date, outcome, created_at) "
                + "VALUES (?, ?, '2026', DATE '2026-01-05', DATE '2026-12-23', 'GRADUATED', now())", grad.getStudentId(), g9old.getClassId());

        secretary  = token(user("office", User.Role.SECRETARY, null));
        admin      = token(user("admin1", User.Role.ADMIN, null));
        superadmin = token(user("boss", User.Role.SUPERADMIN, null));
        Teacher t = teacherRepo.save(Teacher.builder().firstName("Ann").lastName("Head").email("h@x.ke").build());
        head       = token(user("head", User.Role.HEADTEACHER, t));
        Teacher t2 = teacherRepo.save(Teacher.builder().firstName("Tom").lastName("Teach").email("t@x.ke").build());
        teacher    = token(user("teach", User.Role.TEACHER, t2));
    }

    // ── permissions ──

    @Test
    void secretaryCanReadAndWriteRecordsButNotAdminArea() throws Exception {
        call(get("/api/records/students/class/" + g4.getClassId()), secretary).andExpect(status().isOk());
        call(get("/api/records/students/" + existing.getStudentId()), secretary).andExpect(status().isOk());
        call(get("/api/records/students/" + existing.getStudentId() + "/latest-marks"), secretary).andExpect(status().isOk());
        // lists the Reports page needs
        call(get("/api/admin/classes"), secretary).andExpect(status().isOk());
        call(get("/api/admin/academic-years"), secretary).andExpect(status().isOk());
        call(get("/api/admin/exams"), secretary).andExpect(status().isOk());
        // reports: GET allowed (404/400 for a missing exam is fine, 403 is not)
        int code = call(get("/api/reports/marklist/999"), secretary).andReturn().getResponse().getStatus();
        assertNotEquals(403, code);
        // everything else in the admin area: no
        call(get("/api/admin/teachers"), secretary).andExpect(status().isForbidden());
        call(post("/api/admin/exams/school").content("{}"), secretary).andExpect(status().isForbidden());
        call(post("/api/admin/classes").content("{}"), secretary).andExpect(status().isForbidden());
        call(get("/api/teacher/assignments"), secretary).andExpect(status().isForbidden());
        call(get("/api/superadmin/overview"), secretary).andExpect(status().isForbidden());
    }

    @Test
    void headteacherCanLookButNotAdmitEditOrRemove() throws Exception {
        call(get("/api/records/students/" + existing.getStudentId()), head).andExpect(status().isOk());
        call(post("/api/records/students").content(admitBody("New", "Kid", null)), head).andExpect(status().isForbidden());
        call(put("/api/records/students/" + existing.getStudentId()).content("{\"firstName\":\"X\"}"), head).andExpect(status().isForbidden());
        call(post("/api/records/students/" + existing.getStudentId() + "/leave"), head).andExpect(status().isForbidden());
        assertEquals("Mary", studentRepo.findById(existing.getStudentId()).orElseThrow().getFirstName());
    }

    @Test
    void teacherHasNoRecordsAccess() throws Exception {
        call(get("/api/records/students/" + existing.getStudentId()), teacher).andExpect(status().isForbidden());
        call(get("/api/records/students/search?q=Mary"), teacher).andExpect(status().isForbidden());
    }

    @Test
    void adminAndSuperadminCanAdmit() throws Exception {
        call(post("/api/records/students").content(admitBody("Ada", "One", null)), admin).andExpect(status().isOk());
        call(post("/api/records/students").content(admitBody("Bob", "Two", null)), superadmin).andExpect(status().isOk());
    }

    // ── admissions ──

    @Test
    void admissionNumbersAreGivenByTheSystemAndNeverReused() throws Exception {
        // In use: 1115 and 1117 (1116 is a gap, e.g. a cancelled admission) → next is 1118, gaps are never refilled
        Student s1115 = studentRepo.save(Student.builder().firstName("A").lastName("B").admissionNumber("1115").classRoom(g4).build());
        enrollments.enrollNew(s1115, g4);
        assertEquals("1118", body(call(get("/api/records/next-admission-number"), secretary).andExpect(status().isOk())).get("admissionNumber").asText());

        JsonNode a = body(call(post("/api/records/students").content(admitBody("Ken", "Otieno", null)), secretary).andExpect(status().isOk()));
        assertEquals("1118", a.get("admissionNumber").asText());
        // A typed number is ignored — even a taken one, even junk
        JsonNode b = body(call(post("/api/records/students").content(admitBody("Lucy", "Akinyi", "1116")), secretary).andExpect(status().isOk()));
        assertEquals("1119", b.get("admissionNumber").asText());
        JsonNode c = body(call(post("/api/records/students").content(admitBody("Bad", "Num", "A-12")), secretary).andExpect(status().isOk()));
        assertEquals("1120", c.get("admissionNumber").asText());

        // Two admissions at the same moment get different numbers
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var f1 = pool.submit(() -> body(call(post("/api/records/students").content(admitBody("Twin", "One", null)), secretary)).get("admissionNumber").asText());
        var f2 = pool.submit(() -> body(call(post("/api/records/students").content(admitBody("Twin", "Two", null)), secretary)).get("admissionNumber").asText());
        java.util.Set<String> got = java.util.Set.of(f1.get(), f2.get());
        pool.shutdown();
        assertEquals(java.util.Set.of("1121", "1122"), got);

        // Only the super admin can change a number later
        String id = a.get("studentId").asText();
        call(put("/api/records/students/" + id).content("{\"admissionNumber\":\"1116\"}"), secretary).andExpect(status().isBadRequest());
        call(put("/api/records/students/" + id).content("{\"admissionNumber\":\"1116\"}"), admin).andExpect(status().isBadRequest());
        call(put("/api/records/students/" + id).content("{\"admissionNumber\":\"1118\"}"), secretary).andExpect(status().isOk());   // unchanged is fine
        call(put("/api/records/students/" + id).content("{\"admissionNumber\":\"1116\"}"), superadmin).andExpect(status().isOk());
        call(put("/api/records/students/" + id).content("{\"admissionNumber\":\"1117\"}"), superadmin).andExpect(status().isBadRequest()); // someone else's

        long open = jdbc.queryForObject("SELECT count(*) FROM student_enrollments WHERE outcome='IN_PROGRESS'", Long.class);
        assertEquals(7, open);
    }

    @Test
    void sameNameAndBirthdayNeedsConfirmation() throws Exception {
        String twin = json.writeValueAsString(Map.of("firstName", "mary", "lastName", "WANJIRU",
                "dateOfBirth", "2017-03-04", "gender", "Female", "classId", g4.getClassId()));
        JsonNode r = body(call(post("/api/records/students").content(twin), secretary).andExpect(status().isConflict()));
        assertEquals("1117", r.get("duplicates").get(0).get("admissionNumber").asText());

        String confirmed = json.writeValueAsString(Map.of("firstName", "Mary", "lastName", "Wanjiru",
                "dateOfBirth", "2017-03-04", "gender", "Female", "classId", g4.getClassId(), "confirmDuplicate", true));
        call(post("/api/records/students").content(confirmed), secretary).andExpect(status().isOk());

        // Different birthday → no question asked
        String other = json.writeValueAsString(Map.of("firstName", "Mary", "lastName", "Wanjiru",
                "dateOfBirth", "2019-01-01", "gender", "Female", "classId", g4.getClassId()));
        call(post("/api/records/students").content(other), secretary).andExpect(status().isOk());
    }

    @Test
    void profileFieldsAreSavedAndKeptUnique() throws Exception {
        String upd = json.writeValueAsString(Map.of("kemisUli", "ab 123 456", "assessmentNumber", "K24-001",
                "birthCertificateNumber", "9988776", "previousSchool", "Sunrise Academy", "admissionDate", "2021-01-05"));
        JsonNode s = body(call(put("/api/records/students/" + existing.getStudentId()).content(upd), secretary)
                .andExpect(status().isOk()));
        assertEquals("AB123456", s.get("kemisUli").asText());
        assertEquals("2021-01-05", s.get("admissionDate").asText());

        JsonNode other = body(call(post("/api/records/students").content(admitBody("Joy", "Nduta", null)), secretary));
        call(put("/api/records/students/" + other.get("studentId").asText()).content("{\"kemisUli\":\"AB123456\"}"), secretary)
                .andExpect(status().isBadRequest());
        // changing the admission number to someone else's is refused
        call(put("/api/records/students/" + other.get("studentId").asText()).content("{\"admissionNumber\":\"1117\"}"), superadmin)
                .andExpect(status().isBadRequest());

        JsonNode prof = body(call(get("/api/records/students/" + existing.getStudentId()), head));
        assertEquals("Active", prof.get("statusLabel").asText());
        assertEquals("2027", prof.get("enrollments").get(0).get("academicYear").asText());
    }

    @Test
    void leavingShowsLeftNotInactive() throws Exception {
        call(post("/api/records/students/" + existing.getStudentId() + "/leave"), secretary).andExpect(status().isOk());
        JsonNode prof = body(call(get("/api/records/students/" + existing.getStudentId()), secretary));
        assertEquals("Left", prof.get("statusLabel").asText());
        assertEquals("LEFT", prof.get("enrollments").get(0).get("outcome").asText());
        call(post("/api/records/students/" + existing.getStudentId() + "/leave"), secretary).andExpect(status().isBadRequest());
        call(post("/api/records/students/" + existing.getStudentId() + "/reactivate"), secretary).andExpect(status().isOk());
        assertEquals(Student.Status.ACTIVE, studentRepo.findById(existing.getStudentId()).orElseThrow().getStatus());
    }

    // ── guardians ──

    @Test
    void siblingsShareOneGuardianRecord() throws Exception {
        long mary = existing.getStudentId();
        JsonNode g = body(call(post("/api/records/students/" + mary + "/guardians").content(json.writeValueAsString(
                Map.of("fullName", "Grace Wanjiru", "phone", "0712 345 678", "relationship", "mother"))), secretary)
                .andExpect(status().isOk()));
        assertEquals("0712 345 678", g.get("phone").asText());
        assertTrue(g.get("isPrimary").asBoolean());          // first guardian becomes primary
        assertEquals("Mother", g.get("relationship").asText());

        JsonNode sib = body(call(post("/api/records/students").content(admitBody("Tim", "Wanjiru", null)), secretary));
        long tim = sib.get("studentId").asLong();

        // Same phone in another format → recognised, new record refused
        JsonNode found = body(call(get("/api/records/guardians/lookup").param("phone", "+254712345678"), secretary).andExpect(status().isOk()));
        assertEquals("Grace Wanjiru", found.get("fullName").asText());
        assertEquals("1117", found.get("children").get(0).get("admissionNumber").asText());
        call(post("/api/records/students/" + tim + "/guardians").content(json.writeValueAsString(
                Map.of("fullName", "Grace W", "phone", "712345678", "relationship", "Mother"))), secretary)
                .andExpect(status().isBadRequest());

        // Link the existing guardian instead
        long gid = found.get("guardianId").asLong();
        JsonNode linked = body(call(post("/api/records/students/" + tim + "/guardians").content(json.writeValueAsString(
                Map.of("guardianId", gid, "relationship", "Mother"))), secretary).andExpect(status().isOk()));
        assertEquals("Mary Wanjiru", linked.get("otherChildren").get(0).get("fullName").asText());
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM guardians", Long.class));

        // Second guardian made primary → the first stops being primary
        call(post("/api/records/students/" + mary + "/guardians").content(json.writeValueAsString(
                Map.of("fullName", "Peter Kamau", "phone", "0722000111", "relationship", "Father", "isPrimary", true))), secretary)
                .andExpect(status().isOk());
        JsonNode prof = body(call(get("/api/records/students/" + mary), secretary));
        assertEquals("Peter Kamau", prof.get("guardians").get(0).get("fullName").asText());
        assertTrue(prof.get("guardians").get(0).get("isPrimary").asBoolean());
        assertFalse(prof.get("guardians").get(1).get("isPrimary").asBoolean());

        // Editing the guardian changes it for both children
        call(put("/api/records/guardians/" + gid).content("{\"residence\":\"Ruiru\"}"), secretary).andExpect(status().isOk());
        assertEquals("Ruiru", body(call(get("/api/records/students/" + tim), secretary)).get("guardians").get(0).get("residence").asText());

        // Headteacher can't change guardians
        call(delete("/api/records/students/" + tim + "/guardians/" + gid), head).andExpect(status().isForbidden());

        // Unlinking from both children removes the guardian
        call(delete("/api/records/students/" + tim + "/guardians/" + gid), secretary).andExpect(status().isOk());
        call(delete("/api/records/students/" + mary + "/guardians/" + gid), secretary).andExpect(status().isOk());
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM guardians", Long.class)); // only Peter left
        JsonNode after = body(call(get("/api/records/students/" + mary), secretary));
        assertTrue(after.get("guardians").get(0).get("isPrimary").asBoolean());
    }

    @Test
    void badPhoneNumbersAreRefused() throws Exception {
        call(post("/api/records/students/" + existing.getStudentId() + "/guardians").content(json.writeValueAsString(
                Map.of("fullName", "X Y", "phone", "12345", "relationship", "Father"))), secretary)
                .andExpect(status().isBadRequest());
        call(get("/api/records/guardians/lookup").param("phone", "0799999999"), secretary).andExpect(status().isNoContent());
    }

    // ── front desk ──

    @Test
    void frontDeskCountsGapsAndFindsByParentPhone() throws Exception {
        // Mary (Grade 4): no guardian, no birth cert, has DOB, no KEMIS, no assessment
        JsonNode sum = body(call(get("/api/records/summary"), secretary).andExpect(status().isOk()));
        assertEquals(1, sum.get("active").asInt());
        assertEquals("1118", sum.get("nextAdmissionNumber").asText());
        Map<String, Integer> gaps = new java.util.HashMap<>();
        sum.get("gaps").forEach(g -> gaps.put(g.get("key").asText(), g.get("missing").asInt()));
        assertEquals(Map.of("guardian", 1, "birth-cert", 1, "dob", 0, "kemis", 1, "assessment", 1), gaps);
        assertEquals(20, sum.get("completePercent").asInt());     // 1 of 5 records filled
        assertEquals(1, sum.get("byClass").get(0).get("count").asInt());

        call(post("/api/records/students/" + existing.getStudentId() + "/guardians").content(json.writeValueAsString(
                Map.of("fullName", "Grace Wanjiru", "phone", "0712345678", "relationship", "Mother"))), secretary)
                .andExpect(status().isOk());
        JsonNode miss = body(call(get("/api/records/missing/guardian"), secretary).andExpect(status().isOk()));
        assertEquals(0, miss.get("students").size());
        miss = body(call(get("/api/records/missing/kemis"), secretary).andExpect(status().isOk()));
        assertEquals("1117", miss.get("students").get(0).get("admissionNumber").asText());
        call(get("/api/records/missing/nonsense"), secretary).andExpect(status().isBadRequest());

        // Find by parent's phone in another format, and by name
        JsonNode found = body(call(get("/api/records/find").param("q", "+254 712 345 678"), secretary).andExpect(status().isOk()));
        assertEquals("Mary Wanjiru", found.get(0).get("fullName").asText());
        assertTrue(found.get(0).get("matchedGuardian").asText().contains("Grace"));
        found = body(call(get("/api/records/find").param("q", "wanj"), secretary).andExpect(status().isOk()));
        assertEquals(1, found.size());

        // Activity shows the secretary's own actions
        JsonNode act = body(call(get("/api/records/my-activity"), secretary).andExpect(status().isOk()));
        assertTrue(act.get(0).get("description").asText().contains("Grace Wanjiru"));

        call(get("/api/records/summary"), teacher).andExpect(status().isForbidden());
        call(get("/api/records/summary"), head).andExpect(status().isOk());
    }

    @Test
    void movementAndClassListsForPrinting() throws Exception {
        // Mary was enrolled for the first time in 2027 → newcomer, Term 1 (December counts as Term 1)
        JsonNode mv = body(call(get("/api/records/movement").param("year", "2027"), secretary).andExpect(status().isOk()));
        assertEquals(1, mv.get("newcomers").size());
        assertEquals(1, mv.get("newcomers").get(0).get("term").asInt());
        assertEquals(0, mv.get("leavers").size());
        assertEquals(0, body(call(get("/api/records/movement").param("year", "2027").param("term", "2"), secretary))
                .get("newcomers").size());

        call(post("/api/records/students/" + existing.getStudentId() + "/leave"), secretary).andExpect(status().isOk());
        mv = body(call(get("/api/records/movement").param("year", "2027").param("term", "1"), secretary));
        assertEquals("1117", mv.get("leavers").get(0).get("admissionNumber").asText());
        call(get("/api/records/movement").param("year", "27"), secretary).andExpect(status().isBadRequest());
        // 2026 is where history starts: learners already there are not "newcomers"
        assertEquals(0, body(call(get("/api/records/movement").param("year", "2026"), secretary)).get("newcomers").size());

        // Class lists only show learners still in school
        JsonNode lists = body(call(get("/api/records/lists/classes"), secretary).andExpect(status().isOk()));
        assertEquals(0, lists.get(0).get("learners").size());
        call(post("/api/records/students/" + existing.getStudentId() + "/reactivate"), secretary).andExpect(status().isOk());
        lists = body(call(get("/api/records/lists/classes").param("classId", g4.getClassId().toString()), secretary));
        assertEquals("1117", lists.get(0).get("learners").get(0).get("admission_number").asText());

        // No marks yet → no exams for the Marks tab
        assertEquals(0, body(call(get("/api/records/students/" + existing.getStudentId() + "/exams"), secretary)).size());
        call(get("/api/records/movement").param("year", "2027"), teacher).andExpect(status().isForbidden());

        // Printed lists come back as PDFs
        for (var req : List.of(get("/api/records/print/register").param("term", "1"),
                               get("/api/records/print/admission").param("term", "1").param("classId", g4.getClassId().toString()),
                               get("/api/records/print/movement").param("year", "2027").param("term", "0"))) {
            byte[] pdf = call(req, secretary).andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "application/pdf"))
                    .andReturn().getResponse().getContentAsByteArray();
            assertEquals("%PDF", new String(pdf, 0, 4));
        }
        call(get("/api/records/print/other"), secretary).andExpect(status().isBadRequest());
        call(get("/api/records/print/register"), teacher).andExpect(status().isForbidden());

        // Movement roll adds up: Mary joined Grade 4 in 2027, nobody left now
        var mvAll = officeService.movement("2027", 0);
        @SuppressWarnings("unchecked") var rows = officeService.movementByClass("2027", 0,
                (List<Map<String, Object>>) mvAll.get("newcomers"), (List<Map<String, Object>>) mvAll.get("leavers"));
        int start = rows.stream().mapToInt(r -> (int) r.get("start")).sum();
        int end = rows.stream().mapToInt(r -> (int) r.get("end")).sum();
        assertEquals(1, rows.stream().mapToInt(r -> (int) r.get("joined")).sum());
        assertEquals(end, start + 1);
    }

    // ── fees (black book) ──

    @Test
    void blackBookCarriesBalancesAndCreditsBetweenTerms() throws Exception {
        Long g = studentRepo.findAll().stream().filter(x -> "200".equals(x.getAdmissionNumber())).findFirst().orElseThrow().getStudentId();
        jdbc.update("INSERT INTO fee_opening_balances (student_id, academic_year, term, amount, source) VALUES (?, '2026', 1, 1000, 'test')", g);
        jdbc.update("INSERT INTO fee_charges (student_id, academic_year, term, item, amount, source, created_at) VALUES (?, '2026', 1, 'TUITION', 10000, 'test', now())", g);
        jdbc.update("INSERT INTO fee_charges (student_id, academic_year, term, item, amount, source, created_at) VALUES (?, '2026', 1, 'TRANSPORT', 2000, 'test', now())", g);
        jdbc.update("INSERT INTO fee_charges (student_id, academic_year, term, item, amount, source, created_at) VALUES (?, '2026', 2, 'TUITION', 8000, 'test', now())", g);
        jdbc.update("INSERT INTO fee_excel_figures (student_id, academic_year, term, bbf, invoiced, paid, balance, excel_ref) VALUES (?, '2026', 1, 1000, 13000, 13000, 0, 'test')", g);

        String r = "{\"receiptNo\":\"%s\",\"date\":\"%s\",\"amount\":\"%s\",\"studentId\":" + g + ",\"academicYear\":\"2026\",\"term\":%d,\"method\":\"MPESA_PAYBILL\"}";
        call(post("/api/fees/receipts").content(r.formatted("6913", "2026-01-10", "8,000", 1)), secretary).andExpect(status().isOk());
        call(post("/api/fees/receipts").content(r.formatted("6915", "2026-02-10", "6000", 1)), secretary).andExpect(status().isOk());
        call(post("/api/fees/receipts").content(r.formatted("6913", "2026-02-11", "100", 1)), secretary).andExpect(status().isBadRequest());   // number already used
        call(post("/api/fees/receipts").content(r.formatted("6990", "2099-01-01", "100", 1)), secretary).andExpect(status().isBadRequest());   // future
        call(post("/api/fees/receipts").content(r.formatted("6991", "2026-03-01", "0", 1)), secretary).andExpect(status().isBadRequest());     // nothing paid
        call(post("/api/fees/receipts").content("{\"receiptNo\":\"6914\",\"cancelled\":true,\"cancelReason\":\"Spoilt\",\"academicYear\":\"2026\",\"term\":1}"), secretary).andExpect(status().isOk());
        call(post("/api/fees/receipts").content(r.formatted("7001", "2026-05-12", "6000", 2)), superadmin).andExpect(status().isOk());

        // Term 1: 1000 b/d + 12000 charged − 14000 paid = 1000 credit carried to Term 2
        JsonNode t1 = body(call(get("/api/fees/terms/2026/1/learners"), secretary));
        JsonNode row = null;
        for (JsonNode x : t1) if (x.get("studentId").asLong() == g) row = x;
        assertEquals(1000, row.get("bd").asLong());
        assertEquals(12000, row.get("charged").asLong());
        assertEquals(14000, row.get("received").asLong());
        assertEquals(-1000, row.get("cd").asLong());
        assertFalse(row.get("matchesExcel").asBoolean());              // receipts 14000 vs Excel 13000

        JsonNode book = body(call(get("/api/fees/students/" + g), secretary));
        assertEquals(2, book.get("terms").size());
        assertEquals(-1000, book.get("terms").get(1).get("bd").asLong());  // the credit did not disappear
        assertEquals(1000, book.get("balance").asLong());                  // −1000 + 8000 − 6000

        JsonNode sum = body(call(get("/api/fees/terms/2026/1"), secretary));
        assertEquals(1, sum.get("total").get("mismatches").asLong());
        assertEquals("6914", sum.get("receiptNumbers").get("cancelled").get(0).asText());
        assertEquals(0, sum.get("receiptNumbers").get("gaps").size());     // 6913, 6914 (cancelled), 6915

        // Printed black book for the learner's 2026 class
        Long cls = jdbc.queryForObject("SELECT class_id FROM student_enrollments WHERE student_id = ? AND academic_year = '2026'", Long.class, g);
        byte[] bb = call(get("/api/fees/years/2026/class/" + cls + "/black-book"), secretary).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals("%PDF", new String(bb, 0, 4));
        // Contents on page 1 points at page 2, where the account is; every page says "Page X of Y"
        try (var pd = new com.itextpdf.kernel.pdf.PdfDocument(new com.itextpdf.kernel.pdf.PdfReader(new java.io.ByteArrayInputStream(bb)))) {
            int n = pd.getNumberOfPages();
            assertEquals(2, n);
            String p1 = com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor.getTextFromPage(pd.getPage(1));
            String p2 = com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor.getTextFromPage(pd.getPage(2));
            assertTrue(p1.contains("CONTENTS") && p1.contains("Page 1 of 2") && p1.contains("2026"), p1);
            String adm = jdbc.queryForObject("SELECT admission_number FROM students WHERE student_id = ?", String.class, g);
            assertTrue(java.util.regex.Pattern.compile("1 " + adm + " .+ 2\\b").matcher(p1).find(), p1);
            assertTrue(p2.contains("Adm " + adm) && p2.contains("Page 2 of 2"), p2);
        }
        assertEquals(1, feeService.classBook("2026", 1, cls).size());
        call(get("/api/fees/years/2026/class/999999/black-book"), secretary).andExpect(status().isBadRequest());
        assertEquals(1, feeService.yearBook("2026", cls).size());
        assertEquals(3, feeService.yearBook("2026", cls).get(0).get("terms") instanceof List<?> l ? l.size() : -1);   // Term 3 carries the 1,000 owed

        // A typing mistake can be corrected (number, date, amount, term) but not onto a number already used
        long fix = body(call(get("/api/fees/students/" + g + "/receipts").param("year", "2026").param("term", "1"), secretary)).get(0).get("receiptId").asLong();
        String upd = "{\"receiptNo\":\"%s\",\"date\":\"2026-01-11\",\"amount\":\"8000\",\"studentId\":" + g + ",\"academicYear\":\"2026\",\"term\":1,\"method\":\"CASH\"}";
        call(put("/api/fees/receipts/" + fix).content(upd.formatted("6915")), secretary).andExpect(status().isBadRequest());
        call(put("/api/fees/receipts/" + fix).content(upd.formatted("6913")), secretary).andExpect(status().isOk());
        assertEquals("CASH", jdbc.queryForObject("SELECT method FROM fee_receipts WHERE receipt_id = ?", String.class, fix));
        assertEquals(java.time.LocalDate.of(2026, 1, 11), jdbc.queryForObject("SELECT receipt_date FROM fee_receipts WHERE receipt_id = ?", java.time.LocalDate.class, fix));

        // Closed term: nothing can change
        long rid = body(call(get("/api/fees/students/" + g + "/receipts").param("year", "2026").param("term", "1"), secretary)).get(0).get("receiptId").asLong();
        jdbc.update("INSERT INTO fee_terms_closed (academic_year, term, closed_by, closed_at) VALUES ('2026', 1, 'test', now())");
        call(delete("/api/fees/receipts/" + rid), secretary).andExpect(status().isBadRequest());

        // Only the office and the superadmin see fees
        call(get("/api/fees/terms/2026/1"), teacher).andExpect(status().isForbidden());
        call(get("/api/fees/terms/2026/1"), head).andExpect(status().isForbidden());
        call(get("/api/fees/terms/2026/1"), admin).andExpect(status().isForbidden());
    }

    @Test
    void invoicesCanBeTypedCopiedPrintedExportedAndImported() throws Exception {
        Long g4id = g4.getClassId();
        Long mary = existing.getStudentId();
        String base = "/api/fees/terms/2027/1/class/" + g4id;

        // Type one item: invoiced follows at once
        call(put("/api/fees/charges").content("{\"studentId\":" + mary + ",\"academicYear\":\"2027\",\"term\":1,\"item\":\"TUITION\",\"amount\":\"27,000\"}"), secretary).andExpect(status().isOk());
        call(put("/api/fees/charges").content("{\"studentId\":" + mary + ",\"academicYear\":\"2027\",\"term\":1,\"item\":\"LUNCH\",\"amount\":\"10000\"}"), secretary).andExpect(status().isOk());
        call(put("/api/fees/charges").content("{\"studentId\":" + mary + ",\"academicYear\":\"2027\",\"term\":1,\"item\":\"BOOKS\",\"amount\":\"1\"}"), secretary).andExpect(status().isBadRequest());
        JsonNode inv = body(call(get(base + "/invoice"), secretary));
        JsonNode row = null;
        for (JsonNode x : inv) if (x.get("studentId").asLong() == mary) row = x;
        assertEquals(37000, row.get("invoiced").asLong());
        assertEquals(27000, row.get("items").get("TUITION").asLong());

        // 0 removes an item; whole-class tuition; sponsored learners are left out
        call(put("/api/fees/charges").content("{\"studentId\":" + mary + ",\"academicYear\":\"2027\",\"term\":1,\"item\":\"LUNCH\",\"amount\":\"0\"}"), secretary).andExpect(status().isOk());
        call(put("/api/fees/students/" + mary + "/sponsored").content("{\"sponsored\":true}"), secretary).andExpect(status().isOk());
        assertEquals(0, body(call(post(base + "/set-item").content("{\"item\":\"TUITION\",\"amount\":\"28000\"}"), secretary)).get("learners").asInt());
        call(put("/api/fees/students/" + mary + "/sponsored").content("{\"sponsored\":false}"), secretary).andExpect(status().isOk());
        assertEquals(1, body(call(post(base + "/set-item").content("{\"item\":\"TUITION\",\"amount\":\"28000\"}"), secretary)).get("learners").asInt());

        // Term 2 starts from Term 1's items
        assertEquals(1, body(call(post("/api/fees/terms/2027/2/class/" + g4id + "/copy-previous"), secretary)).get("items").asInt());
        assertEquals(28000L, jdbc.queryForObject("SELECT amount FROM fee_charges WHERE student_id = ? AND academic_year = '2027' AND term = 2", Long.class, mary));

        // Prints: whole school PDF, one class, and the Excel
        byte[] pdf = call(get("/api/fees/terms/2027/1/invoice.pdf"), secretary).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertEquals("%PDF", new String(pdf, 0, 4));
        call(get("/api/fees/terms/2027/1/invoice.pdf").param("classId", g4id.toString()), secretary).andExpect(status().isOk());
        byte[] xlsx = call(get("/api/fees/terms/2027/1/invoice.xlsx"), secretary).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(xlsx))) {
            var sh = wb.getSheet("GRADE 4");
            assertNotNull(sh);
            assertEquals("1ST TERM  2027", sh.getRow(0).getCell(3).getStringCellValue());
            assertTrue(sh.getRow(2).getCell(2).getStringCellValue().contains("MARY"));
            assertEquals("SUM(D3:I3)", sh.getRow(2).getCell(9).getCellFormula());      // BBF + 5 items
        }

        // Import that same file into Term 3: preview changes nothing, apply fills the invoice
        var file = new org.springframework.mock.web.MockMultipartFile("file", "INVOICE.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx);
        JsonNode prev = body(call(multipart("/api/fees/terms/2027/3/import").file(file), secretary).andExpect(status().isOk()));
        assertEquals(1, prev.get("matched").size());
        assertFalse(prev.get("applied").asBoolean());
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM fee_charges WHERE academic_year = '2027' AND term = 3", Long.class));
        JsonNode done = body(call(multipart("/api/fees/terms/2027/3/import").file(file).param("apply", "true"), secretary).andExpect(status().isOk()));
        assertTrue(done.get("applied").asBoolean());
        assertEquals(28000L, jdbc.queryForObject("SELECT sum(amount) FROM fee_charges WHERE academic_year = '2027' AND term = 3", Long.class));

        var bad = new org.springframework.mock.web.MockMultipartFile("file", "notes.txt", "text/plain", "hello".getBytes());
        call(multipart("/api/fees/terms/2027/3/import").file(bad), secretary).andExpect(status().isBadRequest());
        call(multipart("/api/fees/terms/2027/3/import").file(file), teacher).andExpect(status().isForbidden());
    }

    @Test
    void learnerInvoicesGetNumbersOnceAndPrintOnePagePerLearner() throws Exception {
        Long g4id = g4.getClassId();
        Long mary = existing.getStudentId();
        call(put("/api/fees/charges").content("{\"studentId\":" + mary + ",\"academicYear\":\"2027\",\"term\":1,\"item\":\"TUITION\",\"amount\":\"20000\"}"), secretary).andExpect(status().isOk());
        call(put("/api/fees/students/" + mary + "/extras").content("{\"academicYear\":\"2027\",\"term\":1,\"extras\":[{\"name\":\"Saturday classes\",\"amount\":\"3000\"}]}"), secretary).andExpect(status().isOk());
        jdbc.update("INSERT INTO fee_opening_balances (student_id, academic_year, term, amount, source) VALUES (?, '2027', 1, -1500, 'test')", mary);

        JsonNode list = body(call(get("/api/fees/terms/2027/1/print-invoices").param("classId", g4id.toString()), secretary));
        JsonNode row = null;
        for (JsonNode x : list) if (x.get("studentId").asLong() == mary) row = x;
        assertEquals(23000, row.get("thisTerm").asLong());          // extras are invoiced and printed too
        assertEquals(21500, row.get("total").asLong());             // 1,500 overpayment taken off
        assertTrue(row.get("invoiceNo").isNull());

        // First print gives number 1 and the date; a reprint keeps both
        byte[] pdf = call(post("/api/fees/terms/2027/1/print-invoices.pdf").content("{\"classId\":" + g4id + ",\"date\":\"2027-01-05\"}"), secretary)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertEquals("%PDF", new String(pdf, 0, 4));
        java.nio.file.Files.write(java.nio.file.Path.of("/tmp/test-invoices.pdf"), pdf);
        // Reprint with no date: keeps number and date. Reprint with a date: same number, the new date.
        call(post("/api/fees/terms/2027/1/print-invoices.pdf").content("{\"studentIds\":[" + mary + "]}"), secretary).andExpect(status().isOk());
        assertEquals("2027-01-05", jdbc.queryForObject("SELECT invoice_date::text FROM fee_invoices WHERE student_id = ?", String.class, mary));
        call(post("/api/fees/terms/2027/1/print-invoices.pdf").content("{\"studentIds\":[" + mary + "],\"date\":\"2026-12-20\"}"), secretary).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT invoice_no FROM fee_invoices WHERE student_id = ? AND academic_year = '2027' AND term = 1", Integer.class, mary));
        assertEquals("2026-12-20", jdbc.queryForObject("SELECT invoice_date::text FROM fee_invoices WHERE student_id = ?", String.class, mary));
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM fee_invoices", Long.class));

        // Term 2: nothing charged yet, but Term 1's unpaid balance (incl. Saturday classes) is carried: own numbering
        call(post("/api/fees/terms/2027/2/print-invoices.pdf").content("{\"classId\":" + g4id + "}"), secretary).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT invoice_no FROM fee_invoices WHERE student_id = ? AND term = 2", Integer.class, mary));
        call(post("/api/fees/terms/2027/3/print-invoices.pdf").content("{\"studentIds\":[999999]}"), secretary).andExpect(status().isBadRequest());
        call(get("/api/fees/terms/2027/1/print-invoices"), teacher).andExpect(status().isForbidden());
    }

    @Test
    void extrasAreNamedLinesInTheTotalsThePrintAndTheExcel() throws Exception {
        Long mary = existing.getStudentId();
        Long g4id = g4.getClassId();
        call(put("/api/fees/charges").content("{\"studentId\":" + mary + ",\"academicYear\":\"2027\",\"term\":1,\"item\":\"TUITION\",\"amount\":\"20000\"}"), secretary).andExpect(status().isOk());
        // Old-style Saturday line (as already in the books) is turned into an extra by the start-up upgrade, amount untouched
        jdbc.update("ALTER TABLE fee_charges DROP CONSTRAINT IF EXISTS fee_charges_item_check");
        jdbc.update("INSERT INTO fee_charges (student_id, academic_year, term, item, label, amount, source) VALUES (?, '2027', 1, 'SATURDAY_CLASSES', '', 3000, 'old')", mary);
        new com.school.marks.config.FeeChargeUpgrade(jdbc, new org.springframework.transaction.support.TransactionTemplate(txManager)).run(null);
        assertEquals("Saturday classes", jdbc.queryForObject("SELECT label FROM fee_charges WHERE student_id = ? AND item = 'EXTRA'", String.class, mary));

        // Two more extras, names tidied; the same name twice is refused
        call(put("/api/fees/students/" + mary + "/extras").content("{\"academicYear\":\"2027\",\"term\":1,\"extras\":[{\"name\":\"Saturday classes\",\"amount\":\"3000\"},{\"name\":\"SWIMMING\",\"amount\":\"7,000\"},{\"name\":\"  barley \",\"amount\":\"2500\"}]}"), secretary)
                .andExpect(status().isOk());
        call(put("/api/fees/students/" + mary + "/extras").content("{\"academicYear\":\"2027\",\"term\":1,\"extras\":[{\"name\":\"Swimming\",\"amount\":\"1\"},{\"name\":\"swimming\",\"amount\":\"2\"}]}"), secretary)
                .andExpect(status().isBadRequest());

        JsonNode inv = body(call(get("/api/fees/terms/2027/1/class/" + g4id + "/invoice"), secretary));
        JsonNode row = null;
        for (JsonNode x : inv) if (x.get("studentId").asLong() == mary) row = x;
        assertEquals(12500, row.get("extrasTotal").asLong());
        assertEquals(3, row.get("extras").size());
        assertEquals("Swimming", row.get("extras").get(1).get("name").asText());
        assertEquals(32500, row.get("charged").asLong());            // 20,000 tuition + 12,500 extras
        assertEquals(32500, row.get("invoiced").asLong());

        // Next term's BBF carries every shilling invoiced, extras included
        JsonNode t2 = body(call(get("/api/fees/terms/2027/2/class/" + g4id + "/invoice"), secretary));
        for (JsonNode x : t2) if (x.get("studentId").asLong() == mary) assertEquals(32500, x.get("bd").asLong());

        // Printed invoice total and lines
        JsonNode pr = body(call(get("/api/fees/terms/2027/1/print-invoices").param("classId", g4id.toString()), secretary));
        for (JsonNode x : pr) if (x.get("studentId").asLong() == mary) { assertEquals(32500, x.get("total").asLong()); assertEquals(3, x.get("extras").size()); }
        byte[] pdf = call(post("/api/fees/terms/2027/1/print-invoices.pdf").content("{\"studentIds\":[" + mary + "]}"), secretary)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        java.nio.file.Files.write(java.nio.file.Path.of("/tmp/test-extras-invoice.pdf"), pdf);

        // Excel: one column per extra; its SUM matches
        byte[] xlsx = call(get("/api/fees/terms/2027/1/invoice.xlsx").param("classId", g4id.toString()), secretary)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(xlsx))) {
            var sh = wb.getSheetAt(0);
            List<String> heads = new java.util.ArrayList<>();
            for (var c : sh.getRow(1)) heads.add(c.getStringCellValue());
            assertTrue(heads.contains("SWIMMING") && heads.contains("BARLEY") && heads.contains("SATURDAY CLASSES"), heads.toString());
            assertTrue(heads.indexOf("SWIMMING") < heads.indexOf("UNIFORM"));
            var ev = wb.getCreationHelper().createFormulaEvaluator();
            int cInv = heads.indexOf("AMOUNT INVOICE");
            double found = -1;
            for (int r = 2; r <= sh.getLastRowNum(); r++) {
                var rw = sh.getRow(r);
                if (rw != null && rw.getCell(2) != null && rw.getCell(2).getStringCellValue().startsWith("MARY")) found = ev.evaluate(rw.getCell(cInv)).getNumberValue();
            }
            assertEquals(32500d, found);
            java.nio.file.Files.write(java.nio.file.Path.of("/tmp/test-extras.xlsx"), xlsx);
        }

        // Whole-school Excel: each sheet lists only the extras its own class uses
        byte[] all = call(get("/api/fees/terms/2027/1/invoice.xlsx"), secretary)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(all))) {
            int withMary = 0;
            for (var sh : wb) {
                List<String> heads = new java.util.ArrayList<>();
                for (var c : sh.getRow(1)) heads.add(c.getStringCellValue());
                boolean mine = false;
                for (int r = 2; r <= sh.getLastRowNum(); r++) {
                    var rw = sh.getRow(r);
                    if (rw != null && rw.getCell(2) != null && rw.getCell(2).getStringCellValue().startsWith("MARY")) mine = true;
                }
                if (mine) withMary++;
                assertEquals(mine, heads.contains("SWIMMING"), sh.getSheetName() + " " + heads);
            }
            assertEquals(1, withMary);
        }

        // "Set for whole class": sponsored learners skip fixed items but still get extras
        call(put("/api/fees/students/" + mary + "/sponsored").content("{\"sponsored\":true}"), secretary).andExpect(status().isOk());
        long tuitionBefore = jdbc.queryForObject("SELECT COALESCE(sum(amount),0) FROM fee_charges WHERE student_id = ? AND academic_year = '2027' AND term = 1 AND item = 'TUITION'", Long.class, mary);
        call(post("/api/fees/terms/2027/1/class/" + g4id + "/set-item").content("{\"item\":\"TUITION\",\"amount\":\"99000\"}"), secretary).andExpect(status().isOk());
        assertEquals(tuitionBefore, jdbc.queryForObject("SELECT COALESCE(sum(amount),0) FROM fee_charges WHERE student_id = ? AND academic_year = '2027' AND term = 1 AND item = 'TUITION'", Long.class, mary));
        // ...and the same extra name in other capitals is replaced, not doubled
        call(post("/api/fees/terms/2027/1/class/" + g4id + "/set-item").content("{\"item\":\"EXTRA:swimming\",\"amount\":\"8000\"}"), secretary).andExpect(status().isOk());
        call(put("/api/fees/students/" + mary + "/sponsored").content("{\"sponsored\":false}"), secretary).andExpect(status().isOk());
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM fee_charges WHERE student_id = ? AND lower(label) = 'swimming'", Long.class, mary));
        assertEquals(33500L, jdbc.queryForObject("SELECT sum(amount) FROM fee_charges WHERE student_id = ? AND academic_year = '2027' AND term = 1", Long.class, mary));

        // Removing all extras
        call(put("/api/fees/students/" + mary + "/extras").content("{\"academicYear\":\"2027\",\"term\":1,\"extras\":[]}"), secretary).andExpect(status().isOk());
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM fee_charges WHERE student_id = ? AND item = 'EXTRA'", Long.class, mary));
        call(put("/api/fees/students/" + mary + "/extras").content("{\"academicYear\":\"2027\",\"term\":1,\"extras\":[]}"), teacher).andExpect(status().isForbidden());
    }

    // ── transfer letter ──

    @Test
    void transferLetterFillsTheGapsAndCarriesACheckableCode() throws Exception {
        String url = "/api/records/students/" + existing.getStudentId() + "/transfer-letter";
        call(get(url), secretary).andExpect(status().isBadRequest());           // still in school

        call(post("/api/records/students/" + existing.getStudentId() + "/leave"), secretary).andExpect(status().isOk());
        JsonNode info = body(call(get(url), secretary).andExpect(status().isOk()));
        assertEquals(0, info.get("needs").size());                              // joined in 2027: the system knows everything
        assertEquals(4, info.get("joinedGrade").asInt());
        assertEquals(2, info.get("warnings").size());                           // Grade 4 without KEMIS or assessment numbers

        byte[] pdf = call(post(url).content("{}"), secretary).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals("%PDF", new String(pdf, 0, 4));
        call(post(url).content("{}"), secretary).andExpect(status().isOk());     // reprint

        JsonNode recent = body(call(get("/api/superadmin/transfer-letters"), superadmin).andExpect(status().isOk()));
        assertEquals(2, recent.size());
        String code = recent.get(0).get("code").asText();
        assertEquals(8, code.length());
        assertEquals(code, recent.get(1).get("code").asText());                 // same details → same code

        JsonNode v = body(call(get("/api/superadmin/transfer-letters/verify").param("code", code), superadmin));
        assertTrue(v.get("found").asBoolean());
        assertEquals("MARY WANJIRU", v.get("issues").get(0).get("letter").get("name").asText());
        assertTrue(v.get("issues").get(0).get("intact").asBoolean());
        assertFalse(body(call(get("/api/superadmin/transfer-letters/verify").param("code", "12345678"), superadmin))
                .get("found").asBoolean());
        call(get("/api/superadmin/transfer-letters/verify").param("code", code), secretary).andExpect(status().isForbidden());

        // A changed detail gives a different code
        Student m = studentRepo.findById(existing.getStudentId()).orElseThrow();
        m.setFirstName("Marie");
        studentRepo.save(m);
        call(post(url).content("{}"), secretary).andExpect(status().isOk());
        String newCode = body(call(get("/api/superadmin/transfer-letters"), superadmin)).get(0).get("code").asText();
        assertNotEquals(code, newCode);

        // 2026 graduate with no admission date or date of birth: the office must give them, once
        Long gradId = studentRepo.findAll().stream().filter(x -> "200".equals(x.getAdmissionNumber())).findFirst().orElseThrow().getStudentId();
        String gurl = "/api/records/students/" + gradId + "/transfer-letter";
        JsonNode gi = body(call(get(gurl), secretary));
        assertEquals(3, gi.get("needs").size());                                // date of birth, class joined, month joined
        call(post(gurl).content("{}"), secretary).andExpect(status().isBadRequest());
        call(post(gurl).content(json.writeValueAsString(Map.of("dateOfBirth", "2012-05-04", "joinedGrade", "10",
                "joinedMonth", "2019-01"))), secretary).andExpect(status().isBadRequest());
        call(post(gurl).content(json.writeValueAsString(Map.of("dateOfBirth", "2012-05-04", "joinedGrade", "3",
                "joinedMonth", "2019-01"))), secretary).andExpect(status().isOk());
        assertEquals(0, body(call(get(gurl), secretary)).get("needs").size());  // saved for next time
        assertEquals(3, studentRepo.findById(gradId).orElseThrow().getAdmissionGradeLevel());

        // A wrong "class joined in" can be corrected from Edit details, or cleared
        String sUrl = "/api/records/students/" + existing.getStudentId();
        call(put(sUrl).content("{\"admissionGradeLevel\":\"2\"}"), secretary).andExpect(status().isOk());
        assertEquals(2, studentRepo.findById(existing.getStudentId()).orElseThrow().getAdmissionGradeLevel());
        call(put(sUrl).content("{\"admissionGradeLevel\":\"6\"}"), secretary).andExpect(status().isBadRequest());   // above Grade 4
        call(put(sUrl).content("{\"admissionGradeLevel\":\"\"}"), secretary).andExpect(status().isOk());
        assertNull(studentRepo.findById(existing.getStudentId()).orElseThrow().getAdmissionGradeLevel());
    }

    // ── superadmin creates the secretary ──

    @Test
    void superadminCreatesSecretaryAccount() throws Exception {
        JsonNode r = body(call(post("/api/superadmin/admins").content(json.writeValueAsString(
                Map.of("username", "jane.office", "fullName", "Jane Office", "role", "SECRETARY"))), superadmin)
                .andExpect(status().isOk()));
        assertEquals("SECRETARY", r.get("role").asText());
        assertTrue(r.get("tempPassword").asText().length() >= 8);
        call(post("/api/superadmin/admins").content(json.writeValueAsString(
                Map.of("username", "x.y", "fullName", "Bad Role", "role", "SUPERADMIN"))), superadmin)
                .andExpect(status().isBadRequest());
        call(post("/api/superadmin/admins").content(json.writeValueAsString(
                Map.of("username", "a.b", "fullName", "Not Allowed", "role", "SECRETARY"))), admin)
                .andExpect(status().isForbidden());
    }

    // ── helpers ──

    private User user(String username, User.Role role, Teacher t) {
        return userRepo.save(User.builder().username(username).passwordHash(encoder.encode("Passw0rd!x"))
                .role(role).teacher(t).fullName(username).isFirstLogin(false).isActive(true).build());
    }

    private String token(User u) {
        return jwt.generateToken(AuthService.toUserDetails(u), u.getRole().name());
    }

    private ResultActions call(MockHttpServletRequestBuilder req, String token) throws Exception {
        req.header("Authorization", "Bearer " + token);
        if (!(req instanceof org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder)) req.contentType(MediaType.APPLICATION_JSON);
        return mvc.perform(req);
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private String admitBody(String first, String last, String adm) throws Exception {
        Map<String, Object> m = new java.util.HashMap<>(Map.of("firstName", first, "lastName", last,
                "gender", "Male", "classId", g4.getClassId()));
        if (adm != null) m.put("admissionNumber", adm);
        return json.writeValueAsString(m);
    }
}
