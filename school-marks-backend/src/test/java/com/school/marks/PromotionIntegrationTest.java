package com.school.marks;

import com.school.marks.dto.MarkEntryDTO;
import com.school.marks.dto.StudentMarkSummaryDTO;
import com.school.marks.model.*;
import com.school.marks.model.StudentEnrollment.Outcome;
import com.school.marks.repository.*;
import com.school.marks.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Year-end promotion against a REAL Postgres (the partial unique indexes
 * matter, so an in-memory database would prove nothing).
 *
 * Runs only when TEST_DATABASE_URL is set, e.g.
 *   TEST_DATABASE_URL=jdbc:postgresql://localhost:5432/marks_test \
 *   TEST_DATABASE_USERNAME=postgres TEST_DATABASE_PASSWORD=... mvn test
 * Every test wipes that database, so NEVER point it at staging or production.
 * Railway builds don't set it, so there the tests are skipped.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = ".+")
class PromotionIntegrationTest {

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv("TEST_DATABASE_URL"));
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_DATABASE_USERNAME", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", ""));
        r.add("spring.jpa.hibernate.ddl-auto", () -> "create");
        r.add("jwt.secret", () -> "test-secret-test-secret-test-secret-test-secret-0123456789");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired PromotionService promotion;
    @Autowired MarkService markService;
    @Autowired AcademicYearService years;
    @Autowired EnrollmentService enrollments;
    @Autowired ReportService reports;
    @Autowired AcademicYearRepository yearRepo;
    @Autowired ClassRoomRepository classRepo;
    @Autowired StudentRepository studentRepo;
    @Autowired StudentEnrollmentRepository enrollmentRepo;
    @Autowired SubjectRepository subjectRepo;
    @Autowired ExamRepository examRepo;
    @Autowired MarkRepository markRepo;
    @Autowired UserRepository userRepo;
    @Autowired TeacherRepository teacherRepo;
    @Autowired com.school.marks.controller.PromotionController promotionController;
    @Autowired StaffService staff;
    @Autowired com.school.marks.controller.AdminController adminController;

    Map<Integer, ClassRoom> c2026 = new HashMap<>();
    Exam grade4Exam;
    Student leaver;            // Grade 4, left mid-year, sat the exam
    Student grade9;
    User superadmin, admin;

    @BeforeEach
    void seed() {
        jdbc.execute("TRUNCATE marks, exams, teacher_subject_assignments, student_enrollments, students, "
                + "classes, academic_years, subjects, audit_log, users, teachers RESTART IDENTITY CASCADE");
        // The migration's constraints that Hibernate doesn't create
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_enrollment_one_open ON student_enrollments (student_id) WHERE outcome = 'IN_PROGRESS'");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_academic_years_one_current ON academic_years (is_current) WHERE is_current");

        yearRepo.save(AcademicYear.builder().academicYear("2026").isCurrent(true).build());
        for (int g = -2; g <= 9; g++) {
            String level = g <= 0 ? "pre_primary" : g <= 3 ? "lower_primary" : g <= 6 ? "upper_primary" : "junior_secondary";
            c2026.put(g, classRepo.save(ClassRoom.builder().gradeLevel(g).levelType(level).academicYear("2026").build()));
        }
        // 3 students per class
        int adm = 1;
        for (int g = -2; g <= 9; g++)
            for (int i = 0; i < 3; i++) enrollments.enrollNew(student("S" + adm, "Grade" + g, "A" + adm++, c2026.get(g)), c2026.get(g));

        Subject maths = subjectRepo.save(Subject.builder().subjectName("Mathematics").levelType("upper_primary").build());
        grade4Exam = examRepo.save(Exam.builder().examName("End Term").term(3).academicYear("2026").classRoom(c2026.get(4)).build());
        for (Student s : studentRepo.findByClassRoom_ClassId(c2026.get(4).getClassId()))
            markRepo.save(Mark.builder().student(s).subject(maths).exam(grade4Exam)
                    .score(new BigDecimal("60")).grade("ME1").gradePoints(3).build());

        leaver = studentRepo.findByClassRoom_ClassId(c2026.get(4).getClassId()).get(0);
        enrollments.markLeft(leaver);
        grade9 = studentRepo.findByClassRoom_ClassId(c2026.get(9).getClassId()).get(0);

        superadmin = userRepo.save(User.builder().username("edu").passwordHash("x").role(User.Role.SUPERADMIN).build());
        admin = userRepo.save(User.builder().username("office").passwordHash("x").role(User.Role.ADMIN).build());
    }

    private Student student(String first, String last, String adm, ClassRoom c) {
        return studentRepo.save(Student.builder().firstName(first).lastName(last).admissionNumber(adm).classRoom(c).build());
    }

    private Set<Long> ids(List<StudentMarkSummaryDTO> l) {
        Set<Long> s = new HashSet<>();
        l.forEach(x -> s.add(x.getStudentId()));
        return s;
    }

    // ── Preview ───────────────────────────────────────────────────

    @Test
    void previewCountsEveryoneExceptLeavers() {
        PromotionService.Preview p = promotion.preview();
        assertTrue(p.canRun(), () -> "blocked: " + p.blockers());
        assertEquals("2026", p.fromYear());
        assertEquals("2027", p.toYear());
        assertEquals(32, p.toPromote());   // 11 classes x 3, minus the Grade 4 leaver
        assertEquals(3, p.toGraduate());   // Grade 9
        assertEquals(1, p.leftThisYear());
        assertEquals(12, p.classesToCreate());
    }

    // ── Run ───────────────────────────────────────────────────────

    @Test
    void runPromotesGraduatesAndClosesTheYear() {
        PromotionService.Result r = promotion.run("2026", "edu");
        assertEquals(32, r.promoted());    // 33 minus the Grade 4 leaver (2 left in Grade 4)
        assertEquals(3, r.graduated());
        assertEquals(12, r.classesCreated());

        assertTrue(yearRepo.findById("2026").orElseThrow().isClosed());
        assertEquals("2027", years.currentYear());
        assertEquals(12, classRepo.findByAcademicYear("2027").size());

        // Grade 4 students (not the leaver) are now in Grade 5 2027
        ClassRoom g5 = classRepo.findByGradeLevelAndAcademicYear(5, "2027").get(0);
        assertEquals(2, studentRepo.findByClassRoom_ClassId(g5.getClassId()).size());
        // PP2 → Grade 1 takes Grade 1's level type, not PP2's
        assertEquals("lower_primary", classRepo.findByGradeLevelAndAcademicYear(1, "2027").get(0).getLevelType());
        // Nobody is promoted into the new Playgroup
        ClassRoom pg = classRepo.findByGradeLevelAndAcademicYear(-2, "2027").get(0);
        assertTrue(studentRepo.findByClassRoom_ClassId(pg.getClassId()).isEmpty());

        Student g9 = studentRepo.findById(grade9.getStudentId()).orElseThrow();
        assertEquals(Student.Status.GRADUATED, g9.getStatus());
        assertFalse(g9.getIsActive());
        assertEquals("2026", g9.getClassRoom().getAcademicYear());

        Student left = studentRepo.findById(leaver.getStudentId()).orElseThrow();
        assertEquals(Student.Status.LEFT, left.getStatus());
        assertEquals("2026", left.getClassRoom().getAcademicYear());
    }

    @Test
    void runTwiceIsRefused() {
        promotion.run("2026", "edu");
        assertThrows(IllegalStateException.class, () -> promotion.run("2026", "edu"));
        // and the brand-new year can't be promoted straight away either
        assertFalse(promotion.preview().canRun());
        assertThrows(IllegalStateException.class, () -> promotion.run("2027", "edu"));
    }

    @Test
    void staleScreenIsRefused() {
        assertThrows(IllegalStateException.class, () -> promotion.run("2025", "edu"));
    }

    // ── History survives promotion ────────────────────────────────

    @Test
    void lastYearsMarklistIsIdenticalAfterPromotion() throws Exception {
        Set<Long> before = ids(markService.getClassMarkList(grade4Exam.getExamId()));
        assertEquals(3, before.size(), "leaver sat the exam, so they are on the list");
        assertTrue(before.contains(leaver.getStudentId()));

        promotion.run("2026", "edu");

        assertEquals(before, ids(markService.getClassMarkList(grade4Exam.getExamId())));
        byte[] pdf = reports.generateAllTermReportsPdf(c2026.get(4).getClassId(), 3, "2026");
        assertTrue(pdf.length > 1000, "2026 Grade 4 term reports still generate");
        assertTrue(reports.generateClassMarklistPdf(grade4Exam.getExamId()).length > 1000);
    }

    @Test
    void leaverWithoutMarksIsLeftOffTheList() {
        Student s = studentRepo.findByClassRoom_ClassId(c2026.get(7).getClassId()).get(0);
        enrollments.markLeft(s);
        Exam e = examRepo.save(Exam.builder().examName("End Term").term(3).academicYear("2026").classRoom(c2026.get(7)).build());
        Set<Long> roster = ids(markService.getClassMarkList(e.getExamId()));
        assertEquals(2, roster.size());
        assertFalse(roster.contains(s.getStudentId()));
    }

    // ── Year lock ─────────────────────────────────────────────────

    @Test
    void closedYearRefusesAdminButAllowsSuperadmin() {
        promotion.run("2026", "edu");
        Exam e = examRepo.findById(grade4Exam.getExamId()).orElseThrow();
        assertThrows(AccessDeniedException.class, () -> years.requireMarksWritable(e, admin));
        assertDoesNotThrow(() -> years.requireMarksWritable(e, superadmin));

        // A superadmin correction to a promoted student's 2026 mark goes through
        Student promoted = studentRepo.findAll().stream()
                .filter(s -> s.getStatus() == Student.Status.ACTIVE)
                .filter(s -> markRepo.findByStudent_StudentIdAndExam_ExamId(s.getStudentId(), e.getExamId()).size() == 1)
                .findFirst().orElseThrow();
        Long subjectId = subjectRepo.findAll().get(0).getSubjectId();
        markService.enterOrUpdateMark(MarkEntryDTO.builder().studentId(promoted.getStudentId())
                .subjectId(subjectId).examId(e.getExamId()).score(new BigDecimal("75")).build(), "edu");
        assertEquals(0, new BigDecimal("75").compareTo(markRepo
                .findByStudent_StudentIdAndExam_ExamId(promoted.getStudentId(), e.getExamId()).get(0).getScore()));
    }

    @Test
    void markForStudentNeverInTheClassIsRefused() {
        Student outsider = studentRepo.findByClassRoom_ClassId(c2026.get(2).getClassId()).get(0);
        Long subjectId = subjectRepo.findAll().get(0).getSubjectId();
        assertThrows(IllegalArgumentException.class, () -> markService.enterOrUpdateMark(MarkEntryDTO.builder()
                .studentId(outsider.getStudentId()).subjectId(subjectId).examId(grade4Exam.getExamId())
                .score(new BigDecimal("50")).build(), "edu"));
    }

    // ── Undo ──────────────────────────────────────────────────────

    @Test
    void undoRestoresExactlyAndPromotionCanRunAgain() {
        Map<Long, Long> classBefore = new HashMap<>();
        Map<Long, Student.Status> statusBefore = new HashMap<>();
        studentRepo.findAll().forEach(s -> {
            classBefore.put(s.getStudentId(), s.getClassRoom().getClassId());
            statusBefore.put(s.getStudentId(), s.getStatus());
        });
        long enrollmentsBefore = enrollmentRepo.count();

        promotion.run("2026", "edu");
        assertTrue(promotion.undoStatus().canUndo());
        promotion.undo("2027", "edu");

        studentRepo.findAll().forEach(s -> {
            assertEquals(classBefore.get(s.getStudentId()), s.getClassRoom().getClassId(), s.getFullName());
            assertEquals(statusBefore.get(s.getStudentId()), s.getStatus(), s.getFullName());
        });
        assertEquals(enrollmentsBefore, enrollmentRepo.count());
        assertEquals("2026", years.currentYear());
        assertFalse(yearRepo.findById("2026").orElseThrow().isClosed());
        assertTrue(yearRepo.findById("2027").isEmpty());
        assertTrue(classRepo.findByAcademicYear("2027").isEmpty());
        assertEquals(Outcome.LEFT, enrollmentRepo
                .findByStudent_StudentIdAndAcademicYear(leaver.getStudentId(), "2026").orElseThrow().getOutcome());

        // and the real run still works afterwards
        assertEquals(32, promotion.run("2026", "edu").promoted());
    }

    @Test
    void undoIsRefusedOnceTheNewYearHasAnExam() {
        promotion.run("2026", "edu");
        ClassRoom g5 = classRepo.findByGradeLevelAndAcademicYear(5, "2027").get(0);
        examRepo.save(Exam.builder().examName("Opener").term(1).academicYear("2027").classRoom(g5).build());
        PromotionService.UndoStatus st = promotion.undoStatus();
        assertFalse(st.canUndo());
        assertThrows(IllegalStateException.class, () -> promotion.undo("2027", "edu"));
    }

    @Test
    void graduateCannotBeReactivated() {
        promotion.run("2026", "edu");
        Student g9 = studentRepo.findById(grade9.getStudentId()).orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> enrollments.reactivate(g9, "2027"));
    }

    // ── Headteacher (A1.5) ────────────────────────────────────────

    private User teacherLogin(String first, String last, String username) {
        Teacher t = teacherRepo.save(Teacher.builder().firstName(first).lastName(last).build());
        return userRepo.save(User.builder().username(username).passwordHash("x").role(User.Role.TEACHER).teacher(t).build());
    }

    private int pages(byte[] pdf) throws Exception {
        try (var d = new com.itextpdf.kernel.pdf.PdfDocument(
                new com.itextpdf.kernel.pdf.PdfReader(new java.io.ByteArrayInputStream(pdf)))) {
            return d.getNumberOfPages();
        }
    }

    @Test
    void onlyOneHeadteacherAtATime() {
        User a = teacherLogin("Mary", "Wanjiru", "mwanjiru");
        User b = teacherLogin("Peter", "Kimani", "pkimani");
        staff.setHeadteacher("2026", 1, a.getTeacher().getTeacherId());
        assertEquals(User.Role.HEADTEACHER, userRepo.findById(a.getUserId()).orElseThrow().getRole());

        staff.setHeadteacher(years.currentYear(), 1, b.getTeacher().getTeacherId());
        assertEquals(User.Role.TEACHER, userRepo.findById(a.getUserId()).orElseThrow().getRole());
        assertEquals(User.Role.HEADTEACHER, userRepo.findById(b.getUserId()).orElseThrow().getRole());
        assertEquals(b.getTeacher().getTeacherId(), staff.headteacher("2026", 3).orElseThrow().getTeacherId());

        staff.setHeadteacher("2026", 1, null);
        assertEquals(User.Role.TEACHER, userRepo.findById(b.getUserId()).orElseThrow().getRole());
        assertTrue(staff.headteacher("2026", 3).isEmpty());
    }

    @Test
    void headteacherCannotBeDeactivatedFromTheAdminArea() {
        User a = teacherLogin("Mary", "Wanjiru", "mwanjiru");
        staff.setHeadteacher("2026", 1, a.getTeacher().getTeacherId());
        assertThrows(IllegalArgumentException.class, () -> adminController.deactivateTeacher(a.getTeacher().getTeacherId()));
    }

    @Test
    void headteacherCarriesIntoTheNewYearAndOldYearKeepsTheirName() {
        User a = teacherLogin("Mary", "Wanjiru", "mwanjiru");
        staff.setHeadteacher("2026", 1, a.getTeacher().getTeacherId());
        promotion.run("2026", "edu");
        assertEquals(a.getTeacher().getTeacherId(), staff.headteacher("2027", 1).orElseThrow().getTeacherId());

        // A new head for 2027 does not rewrite 2026
        User b = teacherLogin("Peter", "Kimani", "pkimani");
        staff.setHeadteacher(years.currentYear(), 1, b.getTeacher().getTeacherId());
        assertEquals(a.getTeacher().getTeacherId(), staff.headteacher("2026", 3).orElseThrow().getTeacherId());
    }

    @Test
    void namesOnReportCardsNeverAddPages() throws Exception {
        Long g4 = c2026.get(4).getClassId();
        int without = pages(reports.generateAllTermReportsPdf(g4, 3, "2026"));

        User a = teacherLogin("Wanjiku Mary-Elizabeth", "Kariuki-Ndung'u", "mkariuki");
        staff.setHeadteacher("2026", 1, a.getTeacher().getTeacherId());
        staff.setClassTeacher(g4, 1, teacherRepo.save(Teacher.builder().firstName("Christopher Alexander").lastName("Omondi-Otieno").build()).getTeacherId());

        int with = pages(reports.generateAllTermReportsPdf(g4, 3, "2026"));
        assertEquals(without, with, "long names must not push report cards onto extra pages");
    }

    /** Real classes have 10+ subjects: the tightest layout. 2 pages per student, names on page 2. */
    @Test
    void denseReportCardsStayTwoPagesWithNames() throws Exception {
        ClassRoom g7 = c2026.get(7);
        Exam e = examRepo.save(Exam.builder().examName("End Term").term(3).academicYear("2026").classRoom(g7).build());
        List<Student> kids = studentRepo.findByClassRoom_ClassId(g7.getClassId());
        String[] names = {"English","Kiswahili","Mathematics","Integrated Science","Agriculture","Social Studies",
                "Religious Activities","Pre-Technical Studies","Creative Arts & Sports","French Language","Computer Studies"};
        for (String n : names) {
            Subject sub = subjectRepo.save(Subject.builder().subjectName(n).levelType("junior_secondary").build());
            for (Student k : kids) markRepo.save(Mark.builder().student(k).subject(sub).exam(e)
                    .score(new BigDecimal("55")).grade("ME2").gradePoints(3).build());
        }
        byte[] plain = reports.generateAllTermReportsPdf(g7.getClassId(), 3, "2026");
        assertEquals(2 * kids.size(), pages(plain), "2 pages per student without names");

        User a = teacherLogin("Wanjiku Mary-Elizabeth", "Kariuki-Ndungu", "mkariuki");
        staff.setHeadteacher("2026", 1, a.getTeacher().getTeacherId());
        staff.setClassTeacher(g7.getClassId(), 1, teacherRepo.save(Teacher.builder().firstName("Christopher Alexander").lastName("Omondi-Otieno").build()).getTeacherId());

        byte[] named = reports.generateAllTermReportsPdf(g7.getClassId(), 3, "2026");
        assertEquals(2 * kids.size(), pages(named), "2 pages per student with names");
        try (var d = new com.itextpdf.kernel.pdf.PdfDocument(
                new com.itextpdf.kernel.pdf.PdfReader(new java.io.ByteArrayInputStream(named)))) {
            String p2 = com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor.getTextFromPage(d.getPage(2));
            assertTrue(p2.contains("Tr. Wanjiku Mary-Elizabeth Kariuki-Ndungu"), "head's name on page 2");
            assertTrue(p2.contains("Tr. Christopher Alexander Omondi-Otieno"), "class teacher's name on page 2");
        }
        // single-student card too
        assertEquals(2, pages(reports.generateTermReportPdf(kids.get(0).getStudentId(), g7.getClassId(), 3, "2026")));
    }

    /** Every subject count a class could have: each student's card is exactly 2 pages, with or without names. */
    @Test
    void everyReportCardIsExactlyTwoPages() throws Exception {
        String[] all = {"English","Kiswahili","Mathematics","Integrated Science","Agriculture","Social Studies",
                "Religious Activities","Pre-Technical Studies","Creative Arts & Sports","French Language",
                "Computer Studies","Health Education","Life Skills","Home Science"};
        User a = teacherLogin("Wanjiku Mary-Elizabeth", "Kariuki-Ndungu", "mkariuki");
        Teacher ct = teacherRepo.save(Teacher.builder().firstName("Christopher Alexander").lastName("Omondi-Otieno").build());
        StringBuilder report = new StringBuilder();
        for (int n = 1; n <= all.length; n++) {
            // own level type per class, so each class sees exactly its n subjects
            String lt = "lt" + n;
            ClassRoom c = classRepo.save(ClassRoom.builder().gradeLevel(8).levelType(lt).academicYear("2026").build());
            List<Subject> subs = new ArrayList<>();
            for (int j = 0; j < n; j++)
                subs.add(subjectRepo.save(Subject.builder().subjectName(all[j]).levelType(lt).build()));
            for (int k = 0; k < 2; k++) {
                Student st = studentRepo.save(Student.builder().firstName("Kid" + k).lastName("N" + n)
                        .admissionNumber("T" + n + "-" + k).classRoom(c).build());
                enrollments.enrollNew(st, c);
            }
            List<Student> kids = studentRepo.findByClassRoom_ClassId(c.getClassId());
            for (String exam : new String[]{"Opener", "Mid Term", "End Term"}) {
                Exam e = examRepo.save(Exam.builder().examName(exam).term(3).academicYear("2026").classRoom(c).build());
                for (int j = 0; j < n; j++) {
                    Subject sub = subs.get(j);
                    for (Student kd : kids) markRepo.save(Mark.builder().student(kd).subject(sub).exam(e)
                            .score(new BigDecimal(30 + j * 4)).grade("ME2").gradePoints(3).build());
                }
            }
            staff.setHeadteacher("2026", 1, a.getTeacher().getTeacherId());
            int named = pages(reports.generateAllTermReportsPdf(c.getClassId(), 3, "2026"));
            staff.setClassTeacher(c.getClassId(), 1, ct.getTeacherId());
            int both = pages(reports.generateAllTermReportsPdf(c.getClassId(), 3, "2026"));
            staff.setHeadteacher("2026", 1, null);
            staff.setClassTeacher(c.getClassId(), 1, null);
            int plain = pages(reports.generateAllTermReportsPdf(c.getClassId(), 3, "2026"));
            int single = pages(reports.generateTermReportPdf(kids.get(0).getStudentId(), c.getClassId(), 3, "2026"));
            report.append(n).append(" subjects: plain=").append(plain).append(" head=").append(named)
                  .append(" both=").append(both).append(" single=").append(single).append('\n');
            if (plain != 4 || named != 4 || both != 4 || single != 2) fail("Not 2 pages per card:\n" + report);
        }
        System.out.println(report);
    }

    // ── Per-term history ─────────────────────────────────────────

    private String page2(byte[] pdf) throws Exception {
        try (var d = new com.itextpdf.kernel.pdf.PdfDocument(
                new com.itextpdf.kernel.pdf.PdfReader(new java.io.ByteArrayInputStream(pdf)))) {
            return com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor.getTextFromPage(d.getPage(2));
        }
    }

    @Test
    void replacingStaffMidYearKeepsEarlierTermsNames() throws Exception {
        Long g4 = c2026.get(4).getClassId();
        Subject maths = subjectRepo.findAll().get(0);
        Student kid = studentRepo.findAll().stream()
                .filter(x -> x.getClassRoom().getClassId().equals(g4) && x.getStatus() == Student.Status.ACTIVE)
                .findFirst().orElseThrow();
        for (int term : new int[]{1, 2}) {
            Exam e = examRepo.save(Exam.builder().examName("End Term").term(term).academicYear("2026").classRoom(c2026.get(4)).build());
            markRepo.save(Mark.builder().student(kid).subject(maths).exam(e).score(new BigDecimal("70")).grade("ME1").gradePoints(3).build());
        }
        User oldHead = teacherLogin("Alice", "Old", "aold");
        User newHead = teacherLogin("Beatrice", "New", "bnew");
        Teacher x = teacherRepo.save(Teacher.builder().firstName("Xavier").lastName("First").build());
        Teacher y = teacherRepo.save(Teacher.builder().firstName("Yvonne").lastName("Second").build());

        staff.setHeadteacher("2026", 1, oldHead.getTeacher().getTeacherId());   // T1-T3
        staff.setClassTeacher(g4, 1, x.getTeacherId());                         // T1-T3
        // Both leave after Term 1
        staff.setHeadteacher("2026", 2, newHead.getTeacher().getTeacherId());
        staff.setClassTeacher(g4, 2, y.getTeacherId());

        String t1 = page2(reports.generateTermReportPdf(kid.getStudentId(), g4, 1, "2026"));
        String t2 = page2(reports.generateTermReportPdf(kid.getStudentId(), g4, 2, "2026"));
        assertTrue(t1.contains("Tr. Alice Old") && t1.contains("Tr. Xavier First"), "Term 1 keeps Term 1's names: " + t1);
        assertTrue(t2.contains("Tr. Beatrice New") && t2.contains("Tr. Yvonne Second"), "Term 2 shows the new names");
        assertFalse(t1.contains("Beatrice") || t1.contains("Yvonne"));

        // Only the current head holds the login role
        assertEquals(User.Role.TEACHER, userRepo.findById(oldHead.getUserId()).orElseThrow().getRole());
        assertEquals(User.Role.HEADTEACHER, userRepo.findById(newHead.getUserId()).orElseThrow().getRole());

        // Changing Term 3 only touches Term 3
        Teacher z = teacherRepo.save(Teacher.builder().firstName("Zawadi").lastName("Third").build());
        staff.setClassTeacher(g4, 3, z.getTeacherId());
        assertEquals(y.getTeacherId(), staff.classTeacher(g4, 2).orElseThrow().getTeacherId());
        assertEquals(z.getTeacherId(), staff.classTeacher(g4, 3).orElseThrow().getTeacherId());
        assertEquals(x.getTeacherId(), staff.classTeacher(g4, 1).orElseThrow().getTeacherId());
    }
}
