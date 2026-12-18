package com.school.marks.service;

import com.itextpdf.io.image.ImageDataFactory;
import com.itextpdf.kernel.colors.ColorConstants;
import com.itextpdf.kernel.colors.DeviceRgb;
import com.itextpdf.kernel.events.PdfDocumentEvent;
import com.itextpdf.kernel.font.*;
import com.itextpdf.kernel.geom.Rectangle;
import com.itextpdf.kernel.pdf.*;
import com.itextpdf.kernel.pdf.canvas.PdfCanvas;
import com.itextpdf.kernel.pdf.extgstate.PdfExtGState;
import com.itextpdf.kernel.pdf.xobject.PdfImageXObject;
import com.itextpdf.layout.Document;
import com.itextpdf.layout.borders.Border;
import com.itextpdf.layout.borders.SolidBorder;
import com.itextpdf.layout.element.*;
import com.itextpdf.layout.properties.*;
import com.school.marks.dto.StudentMarkSummaryDTO;
import com.school.marks.dto.SubjectMarkDTO;
import com.school.marks.model.*;
import com.school.marks.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.stream.Collectors;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReportService {

    private final MarkService markService;
    private final ExamRepository examRepository;
    private final StudentRepository studentRepository;
    private final EnrollmentService enrollmentService;
    private final StaffService staffService;
    private final ClassRoomRepository classRoomRepository;
    private final SubjectRepository subjectRepository;

    private static final DeviceRgb HEADER_COLOR    = new DeviceRgb(30,  90,  160);
    private static final DeviceRgb ALT_ROW_COLOR   = new DeviceRgb(240, 245, 255);
    private static final DeviceRgb TABLE_HEADER_BG = new DeviceRgb(200, 215, 235);
    private static final DeviceRgb TOTAL_ROW_BG    = new DeviceRgb(210, 225, 245);
    private static final DeviceRgb EE_COLOR        = new DeviceRgb(0,   150, 70);
    private static final DeviceRgb ME_COLOR        = new DeviceRgb(60,  130, 200);
    private static final DeviceRgb AE_COLOR        = new DeviceRgb(220, 150, 0);
    private static final DeviceRgb BE_COLOR        = new DeviceRgb(200, 50,  50);
    private static final DeviceRgb SNAPSHOT_HEADER = new DeviceRgb(80,  60, 180);
    private static final DeviceRgb SNAPSHOT_BG     = new DeviceRgb(245, 243, 255);
    private static final DeviceRgb BAR_BG          = new DeviceRgb(228, 228, 235);
    private static final DeviceRgb CLASS_BAR_COLOR = new DeviceRgb(160, 160, 170);

    private static final float WATERMARK_OPACITY  = 0.07f;
    private static final float WATERMARK_WIDTH    = 0.80f;  // watermark spans 80% of page width...
    private static final float WATERMARK_MAX_H    = 0.80f;  // ...but never more than 80% of page height
    private static final float HEADER_LOGO_SIZE   = 80f;    // header logo (was 58 / 52)

    private static class ExamSlot {
        final String header;
        final Map<String, BigDecimal> marks;
        ExamSlot(String h, Map<String, BigDecimal> m) { header = h; marks = m; }
    }
    private static class BatchExamSlot {
        final String header;
        final Map<Long, Map<String, BigDecimal>> allMarks;
        BatchExamSlot(String h, Map<Long, Map<String, BigDecimal>> m) { header = h; allMarks = m; }
    }

    // ─── Page 2 density helpers ───
    // Scales all spacing on page 2 by subject count so it always fits in 2 pages.
    // ≤5 subjects → comfortable  |  6–7 → medium  |  8+ → compact
    // 12+ and 14+ subjects get tighter tiers so the signature block still fits on page 2.
    // 11 and below are unchanged.
    private float p2CellPad(int n) { return n >= 14 ? 1f : n >= 12 ? 1.5f : n >= 8 ? 3f : n >= 6 ? 4f : 5f; }
    private float p2BarH(int n)    { return n >= 14 ? 3.5f : n >= 12 ? 4.5f : n >= 8 ? 6f : n >= 6 ? 7f : 9f; }
    private float p2StatPad(int n) { return n >= 14 ? 1f : n >= 12 ? 1.5f : n >= 8 ? 3f : n >= 6 ? 4f : 6f; }
    private float p2Margin(int n)  { return n >= 14 ? 2f : n >= 12 ? 3f : n >= 8 ? 5f : n >= 6 ? 7f : 10f; }
    private float p2SigH(int n)    { return n >= 8 ? 30f : n >= 6 ? 36f : 44f; }

    // ══════════════════════════════════════════════════════════════
    //  WATERMARK
    //  Logo drawn at 7% opacity, centred, on every page.
    //  Drawn into a content stream BEFORE the page content, so it sits
    //  underneath text/tables. Opaque cell backgrounds will cover it.
    // ══════════════════════════════════════════════════════════════
    private byte[] loadLogoBytes() {
        try (InputStream ls = ReportService.class.getResourceAsStream("/static/school_logo.png")) {
            if (ls == null) {
                log.warn("School logo not found at /static/school_logo.png — watermark disabled");
                return null;
            }
            return ls.readAllBytes();
        } catch (Exception e) {
            log.warn("Failed to read school logo — watermark disabled", e);
            return null;
        }
    }

    private void addWatermarkHandler(PdfDocument pdf, byte[] logoBytes) {
        if (logoBytes == null) return;

        // Build ONE image XObject per document and reuse it on every page.
        // Drawing from ImageData would embed a fresh copy of the PNG on each page.
        final PdfImageXObject logo;
        try {
            logo = new PdfImageXObject(ImageDataFactory.create(logoBytes));
        } catch (Exception e) {
            log.warn("Failed to decode school logo — watermark disabled", e);
            return;
        }
        final PdfExtGState faded = new PdfExtGState()
                .setFillOpacity(WATERMARK_OPACITY)
                .setStrokeOpacity(WATERMARK_OPACITY);

        pdf.addEventHandler(PdfDocumentEvent.END_PAGE, event -> {
            try {
                PdfDocumentEvent de = (PdfDocumentEvent) event;
                PdfPage page = de.getPage();
                Rectangle ps = page.getPageSize();
                float w = ps.getWidth();
                float h = ps.getHeight();

                // Scale to 80% of page width, keep the logo's real aspect ratio
                // (no distortion), and cap height so landscape pages don't overflow.
                float aspect = logo.getHeight() / logo.getWidth();
                float drawW = w * WATERMARK_WIDTH;
                float drawH = drawW * aspect;
                if (drawH > h * WATERMARK_MAX_H) {
                    drawH = h * WATERMARK_MAX_H;
                    drawW = drawH / aspect;
                }

                PdfCanvas canvas = new PdfCanvas(
                        page.newContentStreamBefore(), page.getResources(), de.getDocument());
                canvas.saveState();
                canvas.setExtGState(faded);
                canvas.addXObjectWithTransformationMatrix(
                        logo,
                        drawW, 0, 0, drawH,
                        ps.getLeft() + (w - drawW) / 2f,
                        ps.getBottom() + (h - drawH) / 2f);
                canvas.restoreState();
                canvas.release();
            } catch (Exception e) {
                // A watermark failure must never kill a report card — log and continue
                log.warn("Watermark failed on a page", e);
            }
        });
    }

    // ══════════════════════════════════════════════════════════════
    //  CLASS MARKLIST PDF
    // ══════════════════════════════════════════════════════════════
    public byte[] generateClassMarklistPdf(Long examId) throws Exception {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new RuntimeException("Exam not found"));
        List<StudentMarkSummaryDTO> marklist = markService.getClassMarkList(examId);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PdfDocument pdf = new PdfDocument(new PdfWriter(baos));
        addWatermarkHandler(pdf, loadLogoBytes());
        pdf.setDefaultPageSize(com.itextpdf.kernel.geom.PageSize.A4.rotate());
        Document doc = new Document(pdf);
        doc.setMargins(30, 30, 30, 30);

        PdfFont bold    = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLD);
        PdfFont regular = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA);

        addSchoolHeader(doc, bold, regular);
        doc.add(new Paragraph(exam.getClassRoom().getDisplayName() + " \u2014 "
                + exam.getExamName() + " | Term " + exam.getTerm() + " | " + exam.getAcademicYear())
                .setFont(regular).setFontSize(11).setTextAlignment(TextAlignment.CENTER));
        String examClassTeacher = StaffService.titled(
                staffService.classTeacher(exam.getClassRoom().getClassId(), exam.getTerm()).orElse(null));
        if (examClassTeacher != null) {
            doc.add(new Paragraph("Class Teacher: " + examClassTeacher)
                    .setFont(regular).setFontSize(10).setTextAlignment(TextAlignment.CENTER));
        }
        doc.add(new Paragraph(" "));

        if (marklist.isEmpty()) {
            doc.add(new Paragraph("No marks entered for this exam.").setFont(regular).setFontSize(11));
            doc.close(); return baos.toByteArray();
        }

        LinkedHashSet<String> subjectSet = new LinkedHashSet<>();
        for (StudentMarkSummaryDTO s : marklist)
            for (SubjectMarkDTO sm : s.getSubjectMarks())
                subjectSet.add(sm.getSubjectName());
        List<String> allSubjects = new ArrayList<>(subjectSet);
        int subjectCount = allSubjects.size();

        float[] colWidths = new float[3 + subjectCount + 3];
        colWidths[0] = 3; colWidths[1] = 7; colWidths[2] = 11;
        float subjectTotal = 64f;
        float perSubject = subjectTotal / subjectCount;
        for (int i = 0; i < subjectCount - 1; i++) colWidths[3 + i] = perSubject;
        colWidths[3 + subjectCount - 1] = subjectTotal - perSubject * (subjectCount - 1);
        colWidths[3 + subjectCount] = 5; colWidths[3 + subjectCount + 1] = 5; colWidths[3 + subjectCount + 2] = 5;

        Table table = new Table(UnitValue.createPercentArray(colWidths)).setWidth(UnitValue.createPercentValue(100));
        float cf = subjectCount > 8 ? 7f : subjectCount > 6 ? 8f : 9f;

        addHeaderCell(table, "#", bold, cf); addHeaderCell(table, "Adm No.", bold, cf);
        addHeaderCell(table, "Student Name", bold, cf);
        for (String subName : allSubjects) addHeaderCell(table, subName, bold, cf);
        addHeaderCell(table, "Total", bold, cf); addHeaderCell(table, "Average", bold, cf); addHeaderCell(table, "Overall", bold, cf);

        // Running sums for the "Subject Average" row at the bottom
        double[] subjectSum   = new double[subjectCount];
        int[]    subjectCount_ = new int[subjectCount];
        double   sumOfTotals  = 0;
        double   sumOfAverages = 0;
        int      withMarks     = 0;   // students who sat at least one subject

        boolean alt = false;
        for (StudentMarkSummaryDTO student : marklist) {
            DeviceRgb rc = alt ? ALT_ROW_COLOR : null;
            addCell(table, String.valueOf(student.getPosition()), regular, rc, cf);
            addCell(table, student.getAdmissionNumber(), regular, rc, cf);
            addCell(table, student.getFullName(), regular, rc, cf);
            Map<String, SubjectMarkDTO> markMap = new HashMap<>();
            for (SubjectMarkDTO sm : student.getSubjectMarks()) markMap.put(sm.getSubjectName(), sm);
            double totalPoints = 0; int counted = 0;
            for (int si = 0; si < subjectCount; si++) {
                String subName = allSubjects.get(si);
                SubjectMarkDTO sm = markMap.get(subName);
                if (sm != null && sm.getScore() != null) {
                    subjectSum[si] += sm.getScore().doubleValue();
                    subjectCount_[si]++;
                    Cell cell = new Cell().add(new Paragraph(fmtMark(sm.getScore())).setFont(regular).setFontSize(cf))
                            .setTextAlignment(TextAlignment.CENTER).setVerticalAlignment(VerticalAlignment.MIDDLE).setPadding(3);
                    if (rc != null) cell.setBackgroundColor(rc);
                    if (sm.getGrade() != null) cell.setFontColor(getGradeColor(sm.getGrade()));
                    table.addCell(cell);
                    totalPoints += sm.getScore().doubleValue(); counted++;
                } else { addCell(table, "-", regular, rc, cf); }
            }
            if (counted == 0) {
                // Sat nothing in this exam: listed so it's visible, but shown as "-"
                // and left out of the class figures (not counted as a zero).
                addCell(table, "-", regular, rc, cf);
                addCell(table, "-", regular, rc, cf);
                addCell(table, "-", regular, rc, cf);
                alt = !alt;
                continue;
            }
            double avg = BigDecimal.valueOf(totalPoints / counted).setScale(2, RoundingMode.HALF_UP).doubleValue();
            sumOfTotals   += totalPoints;
            sumOfAverages += avg;
            withMarks++;
            String overallGrade = getGrade(avg);
            addCell(table, String.format("%.1f", totalPoints), regular, rc, cf);
            addCell(table, String.format("%.2f", avg), regular, rc, cf);
            Cell gc = new Cell().add(new Paragraph(overallGrade).setFont(bold).setFontSize(cf))
                    .setTextAlignment(TextAlignment.CENTER).setVerticalAlignment(VerticalAlignment.MIDDLE)
                    .setFontColor(getGradeColor(overallGrade)).setPadding(3);
            if (rc != null) gc.setBackgroundColor(rc);
            table.addCell(gc); alt = !alt;
        }

        // ── Subject Average row ──
        // Each subject's mean over the students who actually have a mark in it
        // (a "-" is not counted as zero). Coloured by the CBC grade of that mean.
        // Class figures are over the students who sat the exam (no zeros for absentees)
        int denom = Math.max(withMarks, 1);
        double classAvg = sumOfAverages / denom;
        addSummaryCell(table, "", bold, cf);
        addSummaryCell(table, "", bold, cf);
        addSummaryCell(table, "Subject Average", bold, cf);
        for (int si = 0; si < subjectCount; si++) {
            if (subjectCount_[si] == 0) { addSummaryCell(table, "-", bold, cf); continue; }
            double subAvg = subjectSum[si] / subjectCount_[si];
            Cell c = summaryCell(String.format("%.1f", subAvg), bold, cf);
            c.setFontColor(getGradeColor(getGrade(subAvg)));
            table.addCell(c);
        }
        addSummaryCell(table, String.format("%.1f", sumOfTotals / denom), bold, cf);
        addSummaryCell(table, String.format("%.2f", classAvg), bold, cf);
        String classGrade = getGrade(classAvg);
        Cell cg = summaryCell(classGrade, bold, cf);
        cg.setFontColor(getGradeColor(classGrade));
        table.addCell(cg);

        doc.add(table);
        doc.add(new Paragraph("Class Average: " + BigDecimal.valueOf(classAvg).setScale(2, RoundingMode.HALF_UP)
                + "  |  Total Students: " + marklist.size()
                + (withMarks < marklist.size() ? "  (" + (marklist.size() - withMarks) + " without marks, not counted in averages)" : "")).setFont(bold).setFontSize(10).setFontColor(HEADER_COLOR));
        doc.close(); return baos.toByteArray();
    }

    // ══════════════════════════════════════════════════════════════
    //  LEGACY SINGLE-EXAM MARKSHEET
    // ══════════════════════════════════════════════════════════════
    public byte[] generateStudentMarksheetPdf(Long studentId, Long examId) throws Exception {
        Exam exam = examRepository.findById(examId).orElseThrow(() -> new RuntimeException("Exam not found"));
        Student student = studentRepository.findById(studentId).orElseThrow(() -> new RuntimeException("Student not found"));
        List<StudentMarkSummaryDTO> marklist = markService.getClassMarkList(examId);
        StudentMarkSummaryDTO studentData = marklist.stream().filter(s -> s.getStudentId().equals(studentId))
                .findFirst().orElseThrow(() -> new RuntimeException("No marks found for this student"));

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PdfDocument pdf = new PdfDocument(new PdfWriter(baos));
        addWatermarkHandler(pdf, loadLogoBytes());
        Document doc = new Document(pdf);
        doc.setMargins(36, 36, 36, 36);

        PdfFont bold       = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLD);
        PdfFont regular    = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA);
        PdfFont italic     = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_OBLIQUE);
        PdfFont boldItalic = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLDOBLIQUE);

        buildReportHeader(doc, bold, regular, italic);
        doc.add(new Paragraph("SCHOOL BASED TERM " + exam.getTerm() + " ASSESSMENT REPORT YEAR " + exam.getAcademicYear())
                .setFont(bold).setFontSize(10).setTextAlignment(TextAlignment.CENTER)
                .setBorder(new SolidBorder(ColorConstants.BLACK, 1.5f)).setPadding(5).setMarginTop(8));
        int gl = exam.getClassRoom().getGradeLevel();
        String ll = getLevelLabel(gl);
        if (!ll.isEmpty()) doc.add(new Paragraph(ll).setFont(bold).setFontSize(10).setTextAlignment(TextAlignment.CENTER).setMarginTop(2));
        buildNameGradeRow(doc, bold, student.getFullName(), gradeLabel(gl));
        String enl = exam.getExamName().toLowerCase();
        boolean isMid = enl.contains("mid") || enl.contains("opener");
        boolean isEnd = enl.contains("end");
        int st = studentData.getSubjectMarks().size();
        float rh = rowHeight(st), bf = bodyFont(st), hf = headerFont(st);
        Table mt = buildLegacyTableHeader(bf, hf);
        double ts = 0; int sc = 0; boolean alt = false;
        for (SubjectMarkDTO sm : studentData.getSubjectMarks()) {
            DeviceRgb rb = alt ? ALT_ROW_COLOR : null;
            String ss = sm.getScore() != null ? fmtMark(sm.getScore()) : "";
            double sv = sm.getScore() != null ? sm.getScore().doubleValue() : 0;
            String lv = sm.getScore() != null ? getGrade(sv) : "";
            addMarkCell(mt, sm.getSubjectName(), regular, bf, rb, TextAlignment.LEFT, rh);
            if (isMid) {
                addMarkCell(mt, ss, regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, lv, bold, bf-1, rb, TextAlignment.CENTER, rh);
                addMarkCell(mt, "", regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, "", regular, bf-1, rb, TextAlignment.CENTER, rh);
                addMarkCell(mt, ss, regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, lv, bold, bf-1, rb, TextAlignment.CENTER, rh);
            } else if (isEnd) {
                addMarkCell(mt, "", regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, "", regular, bf-1, rb, TextAlignment.CENTER, rh);
                addMarkCell(mt, ss, regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, lv, bold, bf-1, rb, TextAlignment.CENTER, rh);
                addMarkCell(mt, ss, regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, lv, bold, bf-1, rb, TextAlignment.CENTER, rh);
            } else {
                addMarkCell(mt, ss, regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, lv, bold, bf-1, rb, TextAlignment.CENTER, rh);
                addMarkCell(mt, ss, regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, lv, bold, bf-1, rb, TextAlignment.CENTER, rh);
                addMarkCell(mt, ss, regular, bf, rb, TextAlignment.CENTER, rh); addMarkCell(mt, lv, bold, bf-1, rb, TextAlignment.CENTER, rh);
            }
            if (sm.getScore() != null) { ts += sv; sc++; } alt = !alt;
        }
        double av = sc > 0 ? ts / sc : 0;
        String tstr = sc > 0 ? String.format("%.0f", ts) : "";
        String astr = sc > 0 ? String.format("%.1f", av) : "";
        String alvl = sc > 0 ? getGrade(av) : "";
        mt.addCell(new Cell().add(new Paragraph("TOTAL").setFont(bold).setFontSize(bf)).setVerticalAlignment(VerticalAlignment.MIDDLE).setBackgroundColor(TOTAL_ROW_BG).setPadding(6).setMinHeight(rh));
        if (isMid) {
            addMarkCell(mt, tstr, bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, "", bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
            addMarkCell(mt, "", bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, "", bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
            addMarkCell(mt, astr, bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, alvl, bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
        } else if (isEnd) {
            addMarkCell(mt, "", bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, "", bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
            addMarkCell(mt, tstr, bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, "", bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
            addMarkCell(mt, astr, bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, alvl, bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
        } else {
            addMarkCell(mt, tstr, bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, "", bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
            addMarkCell(mt, tstr, bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, "", bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
            addMarkCell(mt, astr, bold, bf, TOTAL_ROW_BG, TextAlignment.CENTER, rh); addMarkCell(mt, alvl, bold, bf-1, TOTAL_ROW_BG, TextAlignment.CENTER, rh);
        }
        doc.add(mt);
        buildRubric(doc, bold, regular);
        doc.add(new Paragraph()
                .add(new Text("FACILITATOR'S COMMENT:  ").setFont(bold).setFontSize(9f))
                .add(new Text(generateFacilitatorComment(student.getFirstName(), alvl, gl)).setFont(boldItalic).setFontSize(9f))
                .setMarginTop(8));
        buildSignatures(doc, bold, regular, st, exam.getClassRoom(), exam.getTerm());
        doc.close(); return baos.toByteArray();
    }

    // ══════════════════════════════════════════════════════════════
    //  COMBINED TERM REPORT — SINGLE STUDENT
    //  Page 1: Header + Marks Table + Rubric
    //  Page 2: Snapshot + Graph + Comment + CBC Competencies + Signatures
    // ══════════════════════════════════════════════════════════════
    public byte[] generateTermReportPdf(Long studentId, Long classId, Integer term, String academicYear) throws Exception {
        Student student = studentRepository.findById(studentId).orElseThrow(() -> new RuntimeException("Student not found"));
        ClassRoom classRoom = classRoomRepository.findById(classId).orElseThrow(() -> new RuntimeException("Class not found"));
        List<Exam> allExams = examRepository.findByClassRoom_ClassIdAndTermAndAcademicYear(classId, term, academicYear);

        List<BatchExamSlot> batchSlots = detectBatchExamSlots(allExams);
        if (batchSlots.isEmpty()) throw new RuntimeException("No exams found for Term " + term + " " + academicYear);

        List<ExamSlot> slots = batchSlots.stream()
                .map(bs -> new ExamSlot(bs.header, bs.allMarks.getOrDefault(studentId, Collections.emptyMap())))
                .collect(Collectors.toList());

        List<Subject> subjects = reportSubjects(classRoom.getLevelType(), batchSlots);
        int sTotal = subjects.size();
        float rh = rowHeight(sTotal), bf = bodyFont(sTotal), hf = headerFont(sTotal);
        int gl = classRoom.getGradeLevel();
        String ll = getLevelLabel(gl);

        float cellPad = p2CellPad(sTotal);
        float barH    = p2BarH(sTotal);
        float statPad = p2StatPad(sTotal);
        float p2Mrg   = p2Margin(sTotal);

        List<Student> allStudents = enrollmentService.rosterFor(classId, studentsWithMarks(batchSlots));
        Map<Long, Map<String, Double>> allStudentSubjectAvgs = new LinkedHashMap<>();
        Map<Long, Double> allStudentOverallAvgs = new LinkedHashMap<>();
        for (Student stu : allStudents) {
            List<Map<String, BigDecimal>> stuMaps = new ArrayList<>();
            for (BatchExamSlot bs : batchSlots)
                stuMaps.add(bs.allMarks.getOrDefault(stu.getStudentId(), Collections.emptyMap()));
            Map<String, Double> subAvgs = new LinkedHashMap<>();
            double totalAvg = 0; int avgCount = 0; boolean hasAny = false;
            for (Subject sub : subjects) {
                double sum = 0; int cnt = 0;
                for (Map<String, BigDecimal> m : stuMaps) {
                    BigDecimal score = m.get(sub.getSubjectName());
                    if (score != null) { sum += score.doubleValue(); cnt++; hasAny = true; }
                }
                if (cnt > 0) { double a = sum/cnt; subAvgs.put(sub.getSubjectName(), a); totalAvg += a; avgCount++; }
            }
            if (hasAny && avgCount > 0) {
                allStudentSubjectAvgs.put(stu.getStudentId(), subAvgs);
                allStudentOverallAvgs.put(stu.getStudentId(), totalAvg / avgCount);
            }
        }
        Map<String, Double> classSubjectAverages = computeClassSubjectAverages(subjects, allStudentSubjectAvgs);
        double classOverallAvg = allStudentOverallAvgs.values().stream().mapToDouble(d -> d).average().orElse(0);
        Map<Long, Integer> positions = computePositions(allStudentOverallAvgs);
        int totalRanked = positions.size();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PdfDocument pdf = new PdfDocument(new PdfWriter(baos));
        addWatermarkHandler(pdf, loadLogoBytes());
        Document doc = new Document(pdf);
        doc.setMargins(28, 36, 28, 36);

        PdfFont bold       = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLD);
        PdfFont regular    = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA);
        PdfFont italic     = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_OBLIQUE);
        PdfFont boldItalic = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLDOBLIQUE);

        // ── PAGE 1 ──
        buildReportHeader(doc, bold, regular, italic);
        doc.add(new Paragraph("SCHOOL BASED TERM " + term + " ASSESSMENT REPORT YEAR " + academicYear)
                .setFont(bold).setFontSize(10).setTextAlignment(TextAlignment.CENTER)
                .setBorder(new SolidBorder(ColorConstants.BLACK, 1.5f)).setPadding(5).setMarginTop(8));
        if (!ll.isEmpty()) doc.add(new Paragraph(ll).setFont(bold).setFontSize(10).setTextAlignment(TextAlignment.CENTER).setMarginTop(2));
        buildNameGradeRow(doc, bold, student.getFullName(), gradeLabel(gl));

        List<String> headers = slots.stream().map(s -> s.header).collect(Collectors.toList());
        Table mt = buildDynamicTableHeader(headers, bf, hf);
        boolean alt = false;
        double[] sTotals = new double[slots.size()]; int[] sCounts = new int[slots.size()];
        double tAvg = 0; int aC = 0;
        for (Subject sub : subjects) {
            DeviceRgb rb = alt ? ALT_ROW_COLOR : null;
            addMarkCell(mt, sub.getSubjectName(), regular, bf, rb, TextAlignment.LEFT, rh);
            double sA = 0; int sN = 0;
            for (int i = 0; i < slots.size(); i++) {
                BigDecimal score = slots.get(i).marks.get(sub.getSubjectName());
                addMarkCell(mt, score!=null?fmtMark(score):"", regular, bf, rb, TextAlignment.CENTER, rh);
                addMarkCell(mt, score!=null?getGrade(score.doubleValue()):"", bold, bf-1, rb, TextAlignment.CENTER, rh);
                if (score!=null) { sTotals[i]+=score.doubleValue(); sCounts[i]++; sA+=score.doubleValue(); sN++; }
            }
            if (sN>0) { double a=sA/sN; addMarkCell(mt,String.format("%.1f",a),regular,bf,rb,TextAlignment.CENTER,rh); addMarkCell(mt,getGrade(a),bold,bf-1,rb,TextAlignment.CENTER,rh); tAvg+=a; aC++; }
            else { addMarkCell(mt,"",regular,bf,rb,TextAlignment.CENTER,rh); addMarkCell(mt,"",bold,bf-1,rb,TextAlignment.CENTER,rh); }
            alt = !alt;
        }
        mt.addCell(new Cell().add(new Paragraph("TOTAL").setFont(bold).setFontSize(bf)).setVerticalAlignment(VerticalAlignment.MIDDLE).setBackgroundColor(TOTAL_ROW_BG).setPadding(4).setMinHeight(rh));
        for (int i=0;i<slots.size();i++) { addMarkCell(mt,sCounts[i]>0?String.format("%.0f",sTotals[i]):"",bold,bf,TOTAL_ROW_BG,TextAlignment.CENTER,rh); addMarkCell(mt,"",bold,bf-1,TOTAL_ROW_BG,TextAlignment.CENTER,rh); }
        double oAvg = aC>0?tAvg/aC:0;
        addMarkCell(mt,aC>0?String.format("%.1f",oAvg):"",bold,bf,TOTAL_ROW_BG,TextAlignment.CENTER,rh);
        addMarkCell(mt,aC>0?getGrade(oAvg):"",bold,bf-1,TOTAL_ROW_BG,TextAlignment.CENTER,rh);
        doc.add(mt);
        buildRubric(doc, bold, regular);

        // ── PAGE 2 ──
        doc.add(new AreaBreak(AreaBreakType.NEXT_PAGE));
        float snapFont = Math.max(bf - 1, 7f);
        buildPerformanceSnapshot(doc, bold, regular,
                allStudentSubjectAvgs.getOrDefault(studentId, Collections.emptyMap()),
                classSubjectAverages, oAvg, classOverallAvg,
                positions.get(studentId), totalRanked, snapFont, cellPad, statPad);
        buildTermGraphAnalysis(doc, bold, regular,
                allStudentSubjectAvgs.getOrDefault(studentId, Collections.emptyMap()),
                classSubjectAverages, snapFont, cellPad, barH, p2Mrg);
        doc.add(new Paragraph()
                .add(new Text("FACILITATOR'S COMMENT:  ").setFont(bold).setFontSize(snapFont + 1f))
                .add(new Text(generateFacilitatorComment(student.getFirstName(), aC>0?getGrade(oAvg):"ME1", gl)).setFont(boldItalic).setFontSize(snapFont + 1f))
                .setMarginTop(p2Mrg));
        buildCoreCompetencies(doc, bold, regular, snapFont, cellPad, p2Mrg);
        buildSignatures(doc, bold, regular, sTotal, classRoom, term);
        doc.close(); return baos.toByteArray();
    }

    // ══════════════════════════════════════════════════════════════
    //  ALL TERM REPORTS FOR A CLASS
    // ══════════════════════════════════════════════════════════════
    public byte[] generateAllTermReportsPdf(Long classId, Integer term, String academicYear) throws Exception {
        ClassRoom classRoom = classRoomRepository.findById(classId).orElseThrow(() -> new RuntimeException("Class not found"));
        List<Exam> allExams = examRepository.findByClassRoom_ClassIdAndTermAndAcademicYear(classId, term, academicYear);
        List<BatchExamSlot> bSlots = detectBatchExamSlots(allExams);
        if (bSlots.isEmpty()) throw new RuntimeException("No exams found for Term " + term + " " + academicYear);

        // Everyone who was in this class (from enrollment history, sorted by name).
        // Leavers get a report only if they sat at least one of this term's exams.
        List<Student> students = enrollmentService.rosterFor(classId, studentsWithMarks(bSlots));
        if (students.isEmpty()) throw new RuntimeException("No students in this class");
        List<Subject> subjects = reportSubjects(classRoom.getLevelType(), bSlots);
        int sTotal = subjects.size();

        float cellPad = p2CellPad(sTotal);
        float barH    = p2BarH(sTotal);
        float statPad = p2StatPad(sTotal);
        float p2Mrg   = p2Margin(sTotal);

        Map<Long, Map<String, Double>> allStudentSubjectAvgs = new LinkedHashMap<>();
        Map<Long, Double> allStudentOverallAvgs = new LinkedHashMap<>();
        for (Student stu : students) {
            List<Map<String,BigDecimal>> stuMaps = new ArrayList<>();
            for (BatchExamSlot bs : bSlots) stuMaps.add(bs.allMarks.getOrDefault(stu.getStudentId(), Collections.emptyMap()));
            boolean hasAny = false;
            Map<String, Double> subAvgs = new LinkedHashMap<>();
            double totalAvg = 0; int avgCount = 0;
            for (Subject sub : subjects) {
                double sum = 0; int cnt = 0;
                for (Map<String,BigDecimal> m : stuMaps) {
                    BigDecimal score = m.get(sub.getSubjectName());
                    if (score != null) { sum += score.doubleValue(); cnt++; hasAny = true; }
                }
                if (cnt > 0) { double avg = sum/cnt; subAvgs.put(sub.getSubjectName(), avg); totalAvg += avg; avgCount++; }
            }
            if (hasAny) {
                allStudentSubjectAvgs.put(stu.getStudentId(), subAvgs);
                allStudentOverallAvgs.put(stu.getStudentId(), avgCount > 0 ? totalAvg / avgCount : 0);
            }
        }
        Map<String, Double> classSubjectAverages = computeClassSubjectAverages(subjects, allStudentSubjectAvgs);
        double classOverallAvg = allStudentOverallAvgs.values().stream().mapToDouble(d -> d).average().orElse(0);
        Map<Long, Integer> positions = computePositions(allStudentOverallAvgs);
        int totalRanked = positions.size();

        byte[] logoBytes = loadLogoBytes();

        PdfFont bold       = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLD);
        PdfFont regular    = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA);
        PdfFont italic     = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_OBLIQUE);
        PdfFont boldItalic = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLDOBLIQUE);

        float rh = rowHeight(sTotal), bf = bodyFont(sTotal), hf = headerFont(sTotal);
        float snapFont = Math.max(bf - 1, 7f);
        int gl = classRoom.getGradeLevel();
        String ll = getLevelLabel(gl);
        String gLabel = gradeLabel(gl);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PdfDocument pdf = new PdfDocument(new PdfWriter(baos));
        addWatermarkHandler(pdf, logoBytes);
        Document doc = new Document(pdf, com.itextpdf.kernel.geom.PageSize.A4);
        doc.setMargins(25, 36, 25, 36);

        // One header-logo XObject for the whole batch — embedded once, referenced on every student's page 1
        PdfImageXObject headerLogo = null;
        if (logoBytes != null) {
            try { headerLogo = new PdfImageXObject(ImageDataFactory.create(logoBytes)); }
            catch (Exception e) { log.warn("Failed to decode header logo — headers will render without it", e); }
        }

        List<String> examHeaders = bSlots.stream().map(s -> s.header).collect(Collectors.toList());
        int count = 0;

        for (Student student : students) {
            List<Map<String,BigDecimal>> sMaps = new ArrayList<>();
            for (BatchExamSlot bs : bSlots) sMaps.add(bs.allMarks.getOrDefault(student.getStudentId(), Collections.emptyMap()));

            boolean hasAny = false;
            outer: for (Subject sub : subjects) for (Map<String,BigDecimal> m : sMaps) if (m.containsKey(sub.getSubjectName())) { hasAny=true; break outer; }
            if (!hasAny) continue;

            if (count > 0) doc.add(new AreaBreak(AreaBreakType.NEXT_PAGE));

            // ── PAGE 1 ──
            Table ht = new Table(UnitValue.createPercentArray(new float[]{18,82})).setWidth(UnitValue.createPercentValue(100));
            if (headerLogo!=null) {
                Image logo = new Image(headerLogo).setWidth(HEADER_LOGO_SIZE).setHeight(HEADER_LOGO_SIZE);
                ht.addCell(new Cell().add(logo).setBorder(Border.NO_BORDER).setVerticalAlignment(VerticalAlignment.MIDDLE).setHorizontalAlignment(HorizontalAlignment.CENTER));
            } else ht.addCell(new Cell().setBorder(Border.NO_BORDER));
            ht.addCell(new Cell()
                .add(new Paragraph("SANTA ANA CALM WATERS ACADEMY").setFont(bold).setFontSize(12).setTextAlignment(TextAlignment.CENTER))
                .add(new Paragraph("PO BOX 65039 - 00618 Ruaraka").setFont(regular).setFontSize(7).setTextAlignment(TextAlignment.CENTER))
                .add(new Paragraph("Contact: 0722479793/0113581219/0737107950").setFont(regular).setFontSize(7).setTextAlignment(TextAlignment.CENTER))
                .add(new Paragraph("Email: calmwaters91@gmail.com").setFont(regular).setFontSize(7).setTextAlignment(TextAlignment.CENTER))
                .add(new Paragraph("MOTTO: SERVING GOD & HUMANITY THROUGH EDUCATION").setFont(italic).setFontSize(6).setTextAlignment(TextAlignment.CENTER))
                .setBorder(Border.NO_BORDER));
            doc.add(ht);
            doc.add(new Paragraph("SCHOOL BASED TERM "+term+" ASSESSMENT REPORT YEAR "+academicYear)
                .setFont(bold).setFontSize(9).setTextAlignment(TextAlignment.CENTER)
                .setBorder(new SolidBorder(ColorConstants.BLACK,1.2f)).setPadding(4).setMarginTop(6));
            if (!ll.isEmpty()) doc.add(new Paragraph(ll).setFont(bold).setFontSize(9).setTextAlignment(TextAlignment.CENTER).setMarginTop(1));
            Table ng = new Table(UnitValue.createPercentArray(new float[]{70,30})).setWidth(UnitValue.createPercentValue(100)).setMarginTop(5);
            ng.addCell(new Cell().add(new Paragraph("LEARNER'S NAME:  "+student.getFullName().toUpperCase()).setFont(bold).setFontSize(9)).setBorder(Border.NO_BORDER));
            ng.addCell(new Cell().add(new Paragraph(gLabel).setFont(bold).setFontSize(9).setTextAlignment(TextAlignment.RIGHT)).setBorder(Border.NO_BORDER));
            doc.add(ng);

            Table mt = buildDynamicTableHeader(examHeaders, bf, hf);
            boolean altR = false;
            double[] sTotals = new double[bSlots.size()]; int[] sCounts = new int[bSlots.size()];
            double tAvg = 0; int aC = 0;
            for (Subject sub : subjects) {
                DeviceRgb rb = altR?ALT_ROW_COLOR:null;
                addMarkCell(mt, sub.getSubjectName(), regular, bf, rb, TextAlignment.LEFT, rh);
                double sA=0; int sN=0;
                for (int i=0;i<bSlots.size();i++) {
                    BigDecimal score = sMaps.get(i).get(sub.getSubjectName());
                    addMarkCell(mt, score!=null?fmtMark(score):"", regular, bf, rb, TextAlignment.CENTER, rh);
                    addMarkCell(mt, score!=null?getGrade(score.doubleValue()):"", bold, bf-1, rb, TextAlignment.CENTER, rh);
                    if (score!=null) { sTotals[i]+=score.doubleValue(); sCounts[i]++; sA+=score.doubleValue(); sN++; }
                }
                if (sN>0) { double a=sA/sN; addMarkCell(mt,String.format("%.1f",a),regular,bf,rb,TextAlignment.CENTER,rh); addMarkCell(mt,getGrade(a),bold,bf-1,rb,TextAlignment.CENTER,rh); tAvg+=a; aC++; }
                else { addMarkCell(mt,"",regular,bf,rb,TextAlignment.CENTER,rh); addMarkCell(mt,"",bold,bf-1,rb,TextAlignment.CENTER,rh); }
                altR = !altR;
            }
            mt.addCell(new Cell().add(new Paragraph("TOTAL").setFont(bold).setFontSize(bf)).setVerticalAlignment(VerticalAlignment.MIDDLE).setBackgroundColor(TOTAL_ROW_BG).setPadding(4).setMinHeight(rh));
            for (int i=0;i<bSlots.size();i++) { addMarkCell(mt,sCounts[i]>0?String.format("%.0f",sTotals[i]):"",bold,bf,TOTAL_ROW_BG,TextAlignment.CENTER,rh); addMarkCell(mt,"",bold,bf-1,TOTAL_ROW_BG,TextAlignment.CENTER,rh); }
            double oAvg=aC>0?tAvg/aC:0;
            addMarkCell(mt,aC>0?String.format("%.1f",oAvg):"",bold,bf,TOTAL_ROW_BG,TextAlignment.CENTER,rh);
            addMarkCell(mt,aC>0?getGrade(oAvg):"",bold,bf-1,TOTAL_ROW_BG,TextAlignment.CENTER,rh);
            doc.add(mt);

            doc.add(new Paragraph(" ").setMarginTop(4).setFontSize(2));
            Table rub = new Table(UnitValue.createPercentArray(new float[]{14,11,11,11,11,11,11,11,9})).setWidth(UnitValue.createPercentValue(100));
            for (String l : new String[]{"RUBRIC","EE 1","EE 2","ME 1","ME 2","AE 1","AE 2","BE 1","BE 2"})
                rub.addCell(new Cell().add(new Paragraph(l).setFont(bold).setFontSize(8)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(3));
            for (String m : new String[]{"MARK","90-100","75-89","58-74","41-57","31-40","21-30","11-20","1-10"})
                rub.addCell(new Cell().add(new Paragraph(m).setFont(regular).setFontSize(8)).setTextAlignment(TextAlignment.CENTER).setPadding(3));
            doc.add(rub);

            // ── PAGE 2 ──
            doc.add(new AreaBreak(AreaBreakType.NEXT_PAGE));
            Map<String, Double> stuSubjectAvgs = allStudentSubjectAvgs.getOrDefault(student.getStudentId(), Collections.emptyMap());
            buildPerformanceSnapshot(doc, bold, regular, stuSubjectAvgs, classSubjectAverages,
                    oAvg, classOverallAvg, positions.get(student.getStudentId()), totalRanked, snapFont, cellPad, statPad);
            buildTermGraphAnalysis(doc, bold, regular, stuSubjectAvgs, classSubjectAverages, snapFont, cellPad, barH, p2Mrg);
            doc.add(new Paragraph()
                    .add(new Text("FACILITATOR'S COMMENT:  ").setFont(bold).setFontSize(snapFont + 1f))
                    .add(new Text(generateFacilitatorComment(student.getFirstName(), aC>0?getGrade(oAvg):"ME1", gl)).setFont(boldItalic).setFontSize(snapFont + 1f))
                    .setMarginTop(p2Mrg));
            buildCoreCompetencies(doc, bold, regular, snapFont, cellPad, p2Mrg);
            buildSignatures(doc, bold, regular, sTotal, classRoom, term);
            count++;
        }
        if (count==0) throw new RuntimeException("No report cards could be generated \u2014 ensure marks are entered");
        doc.close(); return baos.toByteArray();
    }

    // ══════════════════════════════════════════════════════════════
    //  PERFORMANCE SNAPSHOT
    //  Subject-by-subject comparison table + strengths/needs-support line.
    //  (4-stat summary row removed.)
    //  NOTE: studentOverall, classOverall, position, totalStudents and statPad
    //  are currently unused — kept so call sites don't change.
    // ══════════════════════════════════════════════════════════════
    private void buildPerformanceSnapshot(Document doc, PdfFont bold, PdfFont regular,
            Map<String, Double> studentAvgs, Map<String, Double> classAvgs,
            double studentOverall, double classOverall,
            Integer position, int totalStudents, float fs, float cellPad, float statPad) {

        doc.add(new Paragraph("PERFORMANCE SNAPSHOT").setFont(bold).setFontSize(fs + 1)
                .setFontColor(SNAPSHOT_HEADER).setTextAlignment(TextAlignment.CENTER)
                .setMarginTop(4).setMarginBottom(cellPad));

        if (!classAvgs.isEmpty()) {
            Table comp = new Table(UnitValue.createPercentArray(new float[]{32, 14, 14, 12, 28}))
                    .setWidth(UnitValue.createPercentValue(100)).setMarginTop(cellPad);
            for (String h : new String[]{"Subject", "Student", "Class", "Diff", "Status"})
                comp.addCell(new Cell().add(new Paragraph(h).setFont(bold).setFontSize(fs - 1))
                        .setBackgroundColor(SNAPSHOT_HEADER).setFontColor(ColorConstants.WHITE)
                        .setTextAlignment(TextAlignment.CENTER).setPadding(cellPad + 1));

            List<String> strengths = new ArrayList<>();
            List<String> needsSupport = new ArrayList<>();
            boolean alt = false;

            for (Map.Entry<String, Double> entry : classAvgs.entrySet()) {
                String subName = entry.getKey();
                double clsAvg = entry.getValue();
                Double stuScore = studentAvgs.get(subName);
                DeviceRgb rb = alt ? new DeviceRgb(248, 247, 255) : null;
                String stuStr  = stuScore != null ? String.format("%.1f", stuScore) : "\u2014";
                String clsStr  = String.format("%.1f", clsAvg);
                double subDiff = stuScore != null ? stuScore - clsAvg : 0;
                String diffStr = stuScore != null ? String.format("%+.1f", subDiff) : "\u2014";
                String status; DeviceRgb statusBg;
                if (stuScore == null)    { status = "\u2014"; statusBg = null; }
                else if (subDiff >= 5)   { status = "\u25B2 Strong";       statusBg = new DeviceRgb(220,252,231); strengths.add(subName); }
                else if (subDiff >= 0)   { status = "\u25CF On Track";     statusBg = new DeviceRgb(254,249,195); }
                else if (subDiff >= -5)  { status = "\u25BD Below";        statusBg = new DeviceRgb(255,247,237); }
                else                     { status = "\u25BC Needs Support"; statusBg = new DeviceRgb(254,226,226); needsSupport.add(subName); }

                comp.addCell(new Cell().add(new Paragraph(subName).setFont(regular).setFontSize(fs-1)).setPadding(cellPad).setTextAlignment(TextAlignment.LEFT).setBackgroundColor(rb));
                comp.addCell(new Cell().add(new Paragraph(stuStr).setFont(bold).setFontSize(fs-1)).setPadding(cellPad).setTextAlignment(TextAlignment.CENTER).setBackgroundColor(rb));
                comp.addCell(new Cell().add(new Paragraph(clsStr).setFont(regular).setFontSize(fs-1)).setPadding(cellPad).setTextAlignment(TextAlignment.CENTER).setBackgroundColor(rb));
                comp.addCell(new Cell().add(new Paragraph(diffStr).setFont(bold).setFontSize(fs-1).setFontColor(stuScore!=null&&subDiff>=0?EE_COLOR:BE_COLOR)).setPadding(cellPad).setTextAlignment(TextAlignment.CENTER).setBackgroundColor(rb));
                Cell sc = new Cell().add(new Paragraph(status).setFont(regular).setFontSize(fs-2)).setPadding(cellPad).setTextAlignment(TextAlignment.CENTER);
                if (statusBg != null) sc.setBackgroundColor(statusBg); else if (rb != null) sc.setBackgroundColor(rb);
                comp.addCell(sc); alt = !alt;
            }
            doc.add(comp);
            doc.add(new Paragraph("Strengths: " + (strengths.isEmpty() ? "\u2014" : String.join(", ", strengths))
                    + "     |     Needs Support: " + (needsSupport.isEmpty() ? "\u2014" : String.join(", ", needsSupport)))
                    .setFont(regular).setFontSize(fs-1).setMarginTop(cellPad).setMarginBottom(2));
        }
    }

    // ══════════════════════════════════════════════════════════════
    //  TERM GRAPH ANALYSIS
    // ══════════════════════════════════════════════════════════════
    private void buildTermGraphAnalysis(Document doc, PdfFont bold, PdfFont regular,
            Map<String, Double> studentAvgs, Map<String, Double> classAvgs,
            float fs, float cellPad, float barH, float topMargin) {

        if (studentAvgs.isEmpty() || classAvgs.isEmpty()) return;

        doc.add(new Paragraph("TERM PERFORMANCE ANALYSIS")
                .setFont(bold).setFontSize(fs + 1).setFontColor(HEADER_COLOR)
                .setTextAlignment(TextAlignment.CENTER).setMarginTop(topMargin).setMarginBottom(cellPad));
        doc.add(new Paragraph()
                .add(new Text("  \u25A0  Student  ").setFont(bold).setFontSize(fs - 1).setFontColor(SNAPSHOT_HEADER))
                .add(new Text("  \u25A0  Class Average").setFont(regular).setFontSize(fs - 1).setFontColor(CLASS_BAR_COLOR))
                .setTextAlignment(TextAlignment.CENTER).setMarginBottom(cellPad));

        Table chart = new Table(UnitValue.createPercentArray(new float[]{24, 66, 10}))
                .setWidth(UnitValue.createPercentValue(100));

        for (Map.Entry<String, Double> entry : classAvgs.entrySet()) {
            String subName = entry.getKey();
            double clsScore = entry.getValue();
            Double stuScoreObj = studentAvgs.get(subName);
            if (stuScoreObj == null) continue;
            double stuScore = stuScoreObj;

            chart.addCell(new Cell(2, 1)
                    .add(new Paragraph(subName).setFont(regular).setFontSize(fs - 1))
                    .setBorder(Border.NO_BORDER).setVerticalAlignment(VerticalAlignment.MIDDLE)
                    .setPaddingRight(6).setPaddingBottom(cellPad));
            chart.addCell(new Cell().add(makeBar((float) stuScore, SNAPSHOT_HEADER, barH))
                    .setBorder(Border.NO_BORDER).setPadding(0).setPaddingTop(1));
            chart.addCell(new Cell(2, 1)
                    .add(new Paragraph(String.format("%.0f", stuScore)).setFont(bold).setFontSize(fs-2).setFontColor(SNAPSHOT_HEADER).setTextAlignment(TextAlignment.CENTER))
                    .add(new Paragraph(String.format("%.0f", clsScore)).setFont(regular).setFontSize(fs-2).setFontColor(CLASS_BAR_COLOR).setTextAlignment(TextAlignment.CENTER))
                    .setBorder(Border.NO_BORDER).setVerticalAlignment(VerticalAlignment.MIDDLE));
            chart.addCell(new Cell().add(makeBar((float) clsScore, CLASS_BAR_COLOR, barH))
                    .setBorder(Border.NO_BORDER).setPadding(0).setPaddingBottom(cellPad));
        }
        doc.add(chart);
    }

    private Table makeBar(float fillPct, DeviceRgb fillColor, float barH) {
        float fill = Math.max(1f, Math.min(fillPct, 99f));
        float empty = 100f - fill;
        Table bar = new Table(UnitValue.createPercentArray(new float[]{fill, empty}))
                .setWidth(UnitValue.createPercentValue(100));
        bar.addCell(new Cell().setHeight(barH).setBackgroundColor(fillColor).setBorder(Border.NO_BORDER).setPadding(0));
        bar.addCell(new Cell().setHeight(barH).setBackgroundColor(BAR_BG).setBorder(Border.NO_BORDER).setPadding(0));
        return bar;
    }

    // ══════════════════════════════════════════════════════════════
    //  CBC CORE COMPETENCIES
    //  setKeepTogether(true) prevents any row splitting across pages
    // ══════════════════════════════════════════════════════════════
    private void buildCoreCompetencies(Document doc, PdfFont bold, PdfFont regular,
            float fs, float cellPad, float topMargin) {
        doc.add(new Paragraph("CBC CORE COMPETENCIES ASSESSMENT")
                .setFont(bold).setFontSize(fs + 0.5f).setFontColor(HEADER_COLOR)
                .setTextAlignment(TextAlignment.CENTER).setMarginTop(topMargin).setMarginBottom(cellPad));

        Table comp = new Table(UnitValue.createPercentArray(new float[]{52, 12, 12, 12, 12}))
                .setWidth(UnitValue.createPercentValue(100))
                .setKeepTogether(true);

        for (String h : new String[]{"Competency", "EE", "ME", "AE", "BE"})
            comp.addCell(new Cell().add(new Paragraph(h).setFont(bold).setFontSize(fs - 0.5f))
                    .setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(cellPad));

        boolean alt = false;
        for (String c : new String[]{
                "Communication and Collaboration",
                "Critical Thinking and Problem Solving",
                "Imagination and Creativity",
                "Citizenship",
                "Digital Literacy",
                "Learning to Learn",
                "Self-Efficacy"
        }) {
            DeviceRgb rb = alt ? ALT_ROW_COLOR : null;
            comp.addCell(new Cell().add(new Paragraph(c).setFont(regular).setFontSize(fs - 0.5f))
                    .setBackgroundColor(rb).setPadding(cellPad));
            for (int i = 0; i < 4; i++)
                comp.addCell(new Cell().setBackgroundColor(rb)
                        .setTextAlignment(TextAlignment.CENTER).setPadding(cellPad));
            alt = !alt;
        }
        doc.add(comp);
    }

    // ══════════════════════════════════════════════════════════════
    //  SIGNATURES — dynamic height based on subject count
    // ══════════════════════════════════════════════════════════════
    /** Largest signing gap between a printed name and its line (~1.3 cm). */
    private static final float SIG_GAP_MAX = 36f;
    /** Kept free at the bottom of page 2 so rounding can never push the block over. */
    private static final float SIG_SAFETY = 6f;

    /**
     * Signature block at the bottom of page 2: label, printed name, signing gap, line.
     * The signing gap is sized from the space actually left on the page (measured,
     * not guessed), so sparse classes get a generous gap and dense classes still
     * fit on page 2.
     */
    private void buildSignatures(Document doc, PdfFont bold, PdfFont regular, int sTotal, ClassRoom cls, Integer term) {
        // The names of whoever held each post in THIS term, printed as "Tr. Name"
        String head = cls == null ? null
                : StaffService.titled(staffService.headteacher(cls.getAcademicYear(), term).orElse(null));
        String classT = cls == null ? null
                : StaffService.titled(staffService.classTeacher(cls.getClassId(), term).orElse(null));

        // 1. Height of the block with no gap at all
        float width = doc.getPdfDocument().getDefaultPageSize().getWidth() - doc.getLeftMargin() - doc.getRightMargin();
        float base = measure(doc, signatureTable(bold, regular, head, classT, 0f), width);

        // 2. Space left on this page
        float remaining = doc.getRenderer().getCurrentArea() != null
                ? doc.getRenderer().getCurrentArea().getBBox().getHeight() : 0f;

        // 3. Give the gap whatever is left, capped
        float gap = Math.max(0f, Math.min(SIG_GAP_MAX, remaining - base - SIG_SAFETY));
        doc.add(signatureTable(bold, regular, head, classT, gap));
    }

    private Table signatureTable(PdfFont bold, PdfFont regular, String head, String classT, float gap) {
        String[] names = { head, classT, null };
        String[][] sigs = {
            {"HEAD TEACHER'S SIGNATURE:", "________________________________"},
            {"CLASS TEACHER'S SIGNATURE:", "____________________________"},
            {"DATE:", "____________________"}
        };
        Table t = new Table(UnitValue.createPercentArray(new float[]{38, 38, 24}))
                .setWidth(UnitValue.createPercentValue(100)).setMarginTop(8)
                .setKeepTogether(true);
        for (int i = 0; i < 3; i++) {
            // Same three paragraphs in every column (a non-breaking space when no
            // name is set), so the three lines always end up level.
            t.addCell(new Cell()
                .add(new Paragraph(sigs[i][0]).setFont(bold).setFontSize(7.5f))
                .add(new Paragraph(names[i] == null ? "\u00A0" : names[i]).setFont(regular).setFontSize(8f))
                .add(new Paragraph(sigs[i][1]).setFont(regular).setFontSize(10).setMarginTop(gap))
                .setBorder(Border.NO_BORDER)
                .setPaddingRight(10).setPaddingBottom(2));
        }
        return t;
    }

    /** Height an element would take at this width, laid out off-page (nothing is drawn). */
    private float measure(Document doc, Table t, float width) {
        com.itextpdf.layout.renderer.IRenderer r = t.createRendererSubTree().setParent(doc.getRenderer());
        com.itextpdf.layout.layout.LayoutResult lr = r.layout(new com.itextpdf.layout.layout.LayoutContext(
                new com.itextpdf.layout.layout.LayoutArea(1, new com.itextpdf.kernel.geom.Rectangle(width, 2000f))));
        return lr.getOccupiedArea().getBBox().getHeight();
    }

    private void buildDates(Document doc, PdfFont regular) {
        Table t = new Table(UnitValue.createPercentArray(new float[]{50,50}))
                .setWidth(UnitValue.createPercentValue(100)).setMarginTop(4);
        t.addCell(new Cell().add(new Paragraph("CLOSING DATE:  ________________________").setFont(regular).setFontSize(9)).setBorder(Border.NO_BORDER));
        t.addCell(new Cell().add(new Paragraph("OPENING DATE:  ________________________").setFont(regular).setFontSize(9).setTextAlignment(TextAlignment.RIGHT)).setBorder(Border.NO_BORDER));
        doc.add(t);
    }

    // ══════════════════════════════════════════════════════════════
    //  SNAPSHOT HELPERS
    // ══════════════════════════════════════════════════════════════
    private Map<String, Double> computeClassSubjectAverages(List<Subject> subjects,
            Map<Long, Map<String, Double>> allStudentSubjectAvgs) {
        Map<String, Double> result = new LinkedHashMap<>();
        for (Subject sub : subjects) {
            List<Double> scores = new ArrayList<>();
            allStudentSubjectAvgs.values().forEach(map -> { Double s = map.get(sub.getSubjectName()); if (s != null) scores.add(s); });
            if (!scores.isEmpty()) result.put(sub.getSubjectName(), scores.stream().mapToDouble(d -> d).average().orElse(0));
        }
        return result;
    }

    private Map<Long, Integer> computePositions(Map<Long, Double> overallAvgs) {
        List<Map.Entry<Long, Double>> ranked = new ArrayList<>(overallAvgs.entrySet());
        ranked.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        Map<Long, Integer> positions = new LinkedHashMap<>();
        for (int i = 0; i < ranked.size(); i++) positions.put(ranked.get(i).getKey(), i + 1);
        return positions;
    }

    // ══════════════════════════════════════════════════════════════
    //  SCHOOL-WIDE REPORT
    // ══════════════════════════════════════════════════════════════
    public byte[] generateSchoolReportPdf(String academicYear, Integer term, String examName) throws Exception {
        List<ClassRoom> classes = classRoomRepository.findByAcademicYear(academicYear);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PdfDocument pdf = new PdfDocument(new PdfWriter(baos));
        addWatermarkHandler(pdf, loadLogoBytes());
        pdf.setDefaultPageSize(com.itextpdf.kernel.geom.PageSize.A4.rotate());
        Document doc = new Document(pdf); doc.setMargins(30,30,30,30);
        PdfFont bold    = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLD);
        PdfFont regular = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA);
        addSchoolHeader(doc, bold, regular);
        doc.add(new Paragraph("School-Wide Report \u2014 "+examName+" | Term "+term+" | "+academicYear).setFont(regular).setFontSize(12).setTextAlignment(TextAlignment.CENTER));
        doc.add(new Paragraph(" "));
        if (classes.isEmpty()) { doc.add(new Paragraph("No classes found for "+academicYear).setFont(regular)); doc.close(); return baos.toByteArray(); }
        for (ClassRoom cr : classes) {
            List<Exam> exams = examRepository.findByClassRoom_ClassIdAndTermAndAcademicYear(cr.getClassId(), term, academicYear);
            Optional<Exam> eo = exams.stream().filter(e->e.getExamName().equalsIgnoreCase(examName)).findFirst();
            if (eo.isEmpty()) continue;
            List<StudentMarkSummaryDTO> ml = markService.getClassMarkList(eo.get().getExamId());
            if (ml.isEmpty()) continue;
            doc.add(new Paragraph(cr.getDisplayName()).setFont(bold).setFontSize(13).setFontColor(HEADER_COLOR).setMarginTop(10));
            Table t = new Table(UnitValue.createPercentArray(new float[]{1,2,3,2,1,1,1})).setWidth(UnitValue.createPercentValue(100));
            for (String h : new String[]{"#","Adm No.","Name","Subjects Sat","Total","Average","Grade"}) addHeaderCell(t,h,bold);
            boolean alt=false;
            for (StudentMarkSummaryDTO s : ml) {
                DeviceRgb rc = alt?ALT_ROW_COLOR:null;
                addCell(t,String.valueOf(s.getPosition()),regular,rc); addCell(t,s.getAdmissionNumber(),regular,rc);
                addCell(t,s.getFullName(),regular,rc); addCell(t,String.valueOf(s.getSubjectMarks().size()),regular,rc);
                addCell(t,String.format("%.1f",s.getTotalScore()),regular,rc); addCell(t,String.format("%.2f",s.getAverage()),regular,rc);
                String g = getGrade(s.getAverage());
                Cell gc = new Cell().add(new Paragraph(g).setFont(bold).setFontSize(9).setFontColor(getGradeColor(g))).setTextAlignment(TextAlignment.CENTER).setVerticalAlignment(VerticalAlignment.MIDDLE);
                if (rc!=null) gc.setBackgroundColor(rc); t.addCell(gc); alt=!alt;
            }
            doc.add(t);
            addSubjectAveragesTable(doc, ml, bold);
            // Over students who sat the exam only (no zeros for absentees)
            double ca=ml.stream().filter(x->x.getSubjectMarks()!=null && !x.getSubjectMarks().isEmpty())
                    .mapToDouble(x->x.getAverage()!=null?x.getAverage():0).average().orElse(0);
            doc.add(new Paragraph(String.format("Class Average: %.2f  |  Students: %d",ca,ml.size())).setFont(bold).setFontSize(10).setFontColor(HEADER_COLOR).setMarginBottom(10));
        }
        doc.close(); return baos.toByteArray();
    }

    // ══════════════════════════════════════════════════════════════
    //  EXAM DETECTION HELPERS
    // ══════════════════════════════════════════════════════════════
    private List<ExamSlot> detectExamSlots(List<Exam> exams, Long studentId) {
        List<ExamSlot> slots = new ArrayList<>();
        Optional<Exam> opener = exams.stream().filter(e->e.getExamName().toLowerCase().contains("opener")).findFirst();
        Optional<Exam> mid    = exams.stream().filter(e->{ String n=e.getExamName().toLowerCase(); return n.contains("mid")&&!n.contains("opener"); }).findFirst();
        Optional<Exam> end    = exams.stream().filter(e->e.getExamName().toLowerCase().contains("end")).findFirst();
        if (opener.isPresent()) slots.add(new ExamSlot("OPENER",   loadMarks(opener.get(), studentId)));
        if (mid.isPresent())    slots.add(new ExamSlot("MID TERM", loadMarks(mid.get(), studentId)));
        if (end.isPresent())    slots.add(new ExamSlot("END TERM", loadMarks(end.get(), studentId)));
        return slots;
    }
    private Map<String,BigDecimal> loadMarks(Exam exam, Long studentId) {
        Map<String,BigDecimal> m = new HashMap<>();
        markService.getClassMarkList(exam.getExamId()).stream().filter(s->s.getStudentId().equals(studentId)).findFirst()
            .ifPresent(sd->sd.getSubjectMarks().forEach(sm->{ if(sm.getScore()!=null) m.put(sm.getSubjectName(),sm.getScore()); }));
        return m;
    }
    /** Every student who has at least one mark in any of these exam slots. */
    private Set<Long> studentsWithMarks(List<BatchExamSlot> slots) {
        Set<Long> ids = new HashSet<>();
        for (BatchExamSlot bs : slots)
            bs.allMarks.forEach((id, marks) -> { if (!marks.isEmpty()) ids.add(id); });
        return ids;
    }

    private List<BatchExamSlot> detectBatchExamSlots(List<Exam> exams) {
        List<BatchExamSlot> slots = new ArrayList<>();
        Optional<Exam> opener = exams.stream().filter(e->e.getExamName().toLowerCase().contains("opener")).findFirst();
        Optional<Exam> mid    = exams.stream().filter(e->{ String n=e.getExamName().toLowerCase(); return n.contains("mid")&&!n.contains("opener"); }).findFirst();
        Optional<Exam> end    = exams.stream().filter(e->e.getExamName().toLowerCase().contains("end")).findFirst();
        if (opener.isPresent()) slots.add(new BatchExamSlot("OPENER",   loadBatchMarks(opener.get())));
        if (mid.isPresent())    slots.add(new BatchExamSlot("MID TERM", loadBatchMarks(mid.get())));
        if (end.isPresent())    slots.add(new BatchExamSlot("END TERM", loadBatchMarks(end.get())));
        return slots;
    }
    private Map<Long,Map<String,BigDecimal>> loadBatchMarks(Exam exam) {
        Map<Long,Map<String,BigDecimal>> all = new HashMap<>();
        for (StudentMarkSummaryDTO sd : markService.getClassMarkList(exam.getExamId())) {
            Map<String,BigDecimal> sub = new HashMap<>();
            sd.getSubjectMarks().forEach(sm->{ if(sm.getScore()!=null) sub.put(sm.getSubjectName(),sm.getScore()); });
            all.put(sd.getStudentId(), sub);
        }
        return all;
    }

    // ══════════════════════════════════════════════════════════════
    //  TABLE HEADER BUILDERS
    // ══════════════════════════════════════════════════════════════
    private Table buildDynamicTableHeader(List<String> examHeaders, float bf, float hf) throws Exception {
        int n = examHeaders.size();
        float[] w = new float[1 + (n*2) + 2];
        if (n==1)      { w[0]=34; w[1]=13; w[2]=13; w[3]=20; w[4]=20; }
        else if (n==2) { w[0]=30; w[1]=10; w[2]=10; w[3]=10; w[4]=10; w[5]=15; w[6]=15; }
        else           { w[0]=22; for(int i=0;i<3;i++){w[1+i*2]=8;w[2+i*2]=8;} w[7]=15; w[8]=15; }
        Table t = new Table(UnitValue.createPercentArray(w)).setWidth(UnitValue.createPercentValue(100)).setMarginTop(5);
        PdfFont hb = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLD);
        t.addHeaderCell(new Cell(2,1).add(new Paragraph("LEARNING AREAS").setFont(hb).setFontSize(hf)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setVerticalAlignment(VerticalAlignment.MIDDLE).setPadding(4));
        for (String h : examHeaders) t.addHeaderCell(new Cell(1,2).add(new Paragraph(h).setFont(hb).setFontSize(hf)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(4));
        t.addHeaderCell(new Cell(1,2).add(new Paragraph("TERMLY AVERAGE").setFont(hb).setFontSize(hf)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(4));
        for (int i=0;i<n+1;i++) {
            t.addHeaderCell(new Cell().add(new Paragraph("MARKS").setFont(hb).setFontSize(hf-1)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(3));
            t.addHeaderCell(new Cell().add(new Paragraph("LEVEL").setFont(hb).setFontSize(hf-1)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(3));
        }
        return t;
    }
    private Table buildLegacyTableHeader(float bf, float hf) throws Exception {
        Table t = new Table(UnitValue.createPercentArray(new float[]{30,10,10,10,10,15,15})).setWidth(UnitValue.createPercentValue(100)).setMarginTop(8);
        PdfFont hb = PdfFontFactory.createFont(com.itextpdf.io.font.constants.StandardFonts.HELVETICA_BOLD);
        t.addHeaderCell(new Cell(2,1).add(new Paragraph("LEARNING AREAS").setFont(hb).setFontSize(hf)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setVerticalAlignment(VerticalAlignment.MIDDLE).setPadding(6));
        t.addHeaderCell(new Cell(1,2).add(new Paragraph("MID TERM").setFont(hb).setFontSize(hf)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(6));
        t.addHeaderCell(new Cell(1,2).add(new Paragraph("END TERM").setFont(hb).setFontSize(hf)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(6));
        t.addHeaderCell(new Cell(1,2).add(new Paragraph("TERMLY AVERAGE").setFont(hb).setFontSize(hf)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(6));
        for (String s : new String[]{"MARKS","LEVEL","MARKS","LEVEL","MARKS","LEVEL"})
            t.addHeaderCell(new Cell().add(new Paragraph(s).setFont(hb).setFontSize(hf-1)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(4));
        return t;
    }

    // ══════════════════════════════════════════════════════════════
    //  SHARED BUILDERS
    // ══════════════════════════════════════════════════════════════
    private void buildReportHeader(Document doc, PdfFont bold, PdfFont regular, PdfFont italic) throws Exception {
        Table ht = new Table(UnitValue.createPercentArray(new float[]{18,82})).setWidth(UnitValue.createPercentValue(100));
        try (InputStream ls = ReportService.class.getResourceAsStream("/static/school_logo.png")) {
            if (ls!=null) ht.addCell(new Cell().add(new Image(ImageDataFactory.create(ls.readAllBytes())).setWidth(HEADER_LOGO_SIZE).setHeight(HEADER_LOGO_SIZE)).setBorder(Border.NO_BORDER).setVerticalAlignment(VerticalAlignment.MIDDLE).setHorizontalAlignment(HorizontalAlignment.CENTER));
            else ht.addCell(new Cell().setBorder(Border.NO_BORDER));
        } catch (Exception ignored) { ht.addCell(new Cell().setBorder(Border.NO_BORDER)); }
        ht.addCell(new Cell()
            .add(new Paragraph("SANTA ANA CALM WATERS ACADEMY").setFont(bold).setFontSize(13).setTextAlignment(TextAlignment.CENTER))
            .add(new Paragraph("PO BOX 65039 - 00618 Ruaraka").setFont(regular).setFontSize(8).setTextAlignment(TextAlignment.CENTER))
            .add(new Paragraph("Contact: 0722479793/0113581219/0737107950").setFont(regular).setFontSize(8).setTextAlignment(TextAlignment.CENTER))
            .add(new Paragraph("Email: calmwaters91@gmail.com").setFont(regular).setFontSize(8).setTextAlignment(TextAlignment.CENTER))
            .add(new Paragraph("MOTTO: SERVING GOD & HUMANITY THROUGH EDUCATION").setFont(italic).setFontSize(7).setTextAlignment(TextAlignment.CENTER))
            .setBorder(Border.NO_BORDER));
        doc.add(ht);
    }
    private void buildNameGradeRow(Document doc, PdfFont bold, String name, String grade) {
        Table t = new Table(UnitValue.createPercentArray(new float[]{70,30})).setWidth(UnitValue.createPercentValue(100)).setMarginTop(8);
        t.addCell(new Cell().add(new Paragraph("LEARNER'S NAME:  "+name.toUpperCase()).setFont(bold).setFontSize(10)).setBorder(Border.NO_BORDER));
        t.addCell(new Cell().add(new Paragraph(grade).setFont(bold).setFontSize(10).setTextAlignment(TextAlignment.RIGHT)).setBorder(Border.NO_BORDER));
        doc.add(t);
    }
    private void buildRubric(Document doc, PdfFont bold, PdfFont regular) {
        doc.add(new Paragraph(" ").setMarginTop(6));
        Table r = new Table(UnitValue.createPercentArray(new float[]{14,11,11,11,11,11,11,11,9})).setWidth(UnitValue.createPercentValue(100));
        for (String l : new String[]{"RUBRIC","EE 1","EE 2","ME 1","ME 2","AE 1","AE 2","BE 1","BE 2"})
            r.addCell(new Cell().add(new Paragraph(l).setFont(bold).setFontSize(9)).setBackgroundColor(TABLE_HEADER_BG).setTextAlignment(TextAlignment.CENTER).setPadding(4));
        for (String m : new String[]{"MARK","90-100","75-89","58-74","41-57","31-40","21-30","11-20","1-10"})
            r.addCell(new Cell().add(new Paragraph(m).setFont(regular).setFontSize(9)).setTextAlignment(TextAlignment.CENTER).setPadding(4));
        doc.add(r);
    }
    private void addSchoolHeader(Document doc, PdfFont bold, PdfFont regular) throws Exception {
        Table ht = new Table(UnitValue.createPercentArray(new float[]{12,88})).setWidth(UnitValue.createPercentValue(100));
        try (InputStream ls = ReportService.class.getResourceAsStream("/static/school_logo.png")) {
            if (ls!=null) ht.addCell(new Cell().add(new Image(ImageDataFactory.create(ls.readAllBytes())).setWidth(45).setHeight(45)).setBorder(Border.NO_BORDER).setVerticalAlignment(VerticalAlignment.MIDDLE));
            else ht.addCell(new Cell().setBorder(Border.NO_BORDER));
        } catch (Exception ignored) { ht.addCell(new Cell().setBorder(Border.NO_BORDER)); }
        ht.addCell(new Cell().add(new Paragraph("SANTA ANA CALM WATERS ACADEMY").setFont(bold).setFontSize(14).setTextAlignment(TextAlignment.CENTER).setFontColor(HEADER_COLOR)).setBorder(Border.NO_BORDER));
        doc.add(ht);
    }

    // ── Cell helpers ──
    private void addHeaderCell(Table t, String text, PdfFont f) { addHeaderCell(t,text,f,9f); }
    private void addHeaderCell(Table t, String text, PdfFont f, float fs) {
        t.addHeaderCell(new Cell().add(new Paragraph(text).setFont(f).setFontSize(fs)).setBackgroundColor(HEADER_COLOR).setFontColor(ColorConstants.WHITE).setTextAlignment(TextAlignment.CENTER).setPadding(4));
    }
    private void addCell(Table t, String text, PdfFont f, DeviceRgb bg) { addCell(t,text,f,bg,9f); }
    private void addCell(Table t, String text, PdfFont f, DeviceRgb bg, float fs) {
        Cell c = new Cell().add(new Paragraph(text!=null?text:"-").setFont(f).setFontSize(fs)).setTextAlignment(TextAlignment.CENTER).setVerticalAlignment(VerticalAlignment.MIDDLE).setPadding(3);
        if (bg!=null) c.setBackgroundColor(bg); t.addCell(c);
    }
    /**
     * School-wide report: one compact row of per-subject averages under each
     * class's table. Mean over students who have a mark in that subject
     * ("no mark" is not counted as zero), coloured by the CBC grade of the mean.
     */
    private void addSubjectAveragesTable(Document doc, List<StudentMarkSummaryDTO> ml, PdfFont bold) {
        LinkedHashMap<String, double[]> sums = new LinkedHashMap<>();   // subject -> {sum, count}
        for (StudentMarkSummaryDTO stu : ml) {
            for (SubjectMarkDTO sm : stu.getSubjectMarks()) {
                if (sm.getScore() == null) continue;
                double[] acc = sums.computeIfAbsent(sm.getSubjectName(), k -> new double[2]);
                acc[0] += sm.getScore().doubleValue();
                acc[1]++;
            }
        }
        if (sums.isEmpty()) return;

        float fs = sums.size() > 8 ? 7f : 8f;
        float[] widths = new float[sums.size() + 1];
        widths[0] = 2.2f;
        for (int i = 1; i < widths.length; i++) widths[i] = 1f;
        Table avgTable = new Table(UnitValue.createPercentArray(widths)).setWidth(UnitValue.createPercentValue(100)).setMarginTop(4);

        addHeaderCell(avgTable, "Subject", bold, fs);
        for (String name : sums.keySet()) addHeaderCell(avgTable, name, bold, fs);

        avgTable.addCell(summaryCell("Subject Average", bold, fs));
        for (double[] acc : sums.values()) {
            double avg = acc[0] / acc[1];
            Cell c = summaryCell(String.format("%.1f", avg), bold, fs);
            c.setFontColor(getGradeColor(getGrade(avg)));
            avgTable.addCell(c);
        }
        doc.add(avgTable);
    }

    // Bold cell on the shaded summary row (marklist "Subject Average")
    private Cell summaryCell(String text, PdfFont f, float fs) {
        return new Cell().add(new Paragraph(text).setFont(f).setFontSize(fs))
                .setTextAlignment(TextAlignment.CENTER).setVerticalAlignment(VerticalAlignment.MIDDLE)
                .setPadding(4).setBackgroundColor(TOTAL_ROW_BG);
    }
    private void addSummaryCell(Table t, String text, PdfFont f, float fs) { t.addCell(summaryCell(text, f, fs)); }
    private void addMarkCell(Table t, String text, PdfFont f, float fs, DeviceRgb bg, TextAlignment a, float mh) {
        Cell c = new Cell().add(new Paragraph(text!=null?text:"").setFont(f).setFontSize(fs)).setTextAlignment(a).setVerticalAlignment(VerticalAlignment.MIDDLE).setPadding(4).setMinHeight(mh);
        if (bg!=null) c.setBackgroundColor(bg); t.addCell(c);
    }

    // ── Mark formatting ──
    // Shows marks as entered: 90.00 -> "90", 72.50 -> "72.5". No rounding, so half marks are never lost.
    private String fmtMark(BigDecimal score) {
        if (score == null) return "";
        BigDecimal s = score.stripTrailingZeros();
        if (s.scale() < 0) s = s.setScale(0); // stripTrailingZeros turns 100 into 1E+2 internally
        return s.toPlainString();
    }

    /**
     * Subjects shown on a term report: every active subject for the level, plus
     * any archived subject that still has marks this term (so archiving a subject
     * never silently drops marks from a report card).
     */
    private List<Subject> reportSubjects(String levelType, List<BatchExamSlot> slots) {
        Set<String> withMarks = new HashSet<>();
        for (BatchExamSlot bs : slots)
            for (Map<String, BigDecimal> m : bs.allMarks.values()) withMarks.addAll(m.keySet());
        return subjectRepository.findByLevelType(levelType).stream()
                .filter(sub -> sub.isActiveSubject() || withMarks.contains(sub.getSubjectName()))
                .collect(Collectors.toList());
    }

    // ── Sizing helpers ──
    private float rowHeight(int n)  { return n<=5?52f:n<=7?42f:n<=9?34f:26f; }
    private float bodyFont(int n)   { return n<=5?12f:n<=7?11f:n<=9?10f:9f; }
    private float headerFont(int n) { return n<=7?10f:9f; }

    // ── Grade helpers ──
    private String getGrade(double score) {
        return markService.calculateCbcGrade(java.math.BigDecimal.valueOf(score));
    }
    private DeviceRgb getGradeColor(String g) {
        if (g==null) return new DeviceRgb(0,0,0);
        if (g.startsWith("EE")) return EE_COLOR; if (g.startsWith("ME")) return ME_COLOR;
        if (g.startsWith("AE")) return AE_COLOR; if (g.startsWith("BE")) return BE_COLOR;
        return new DeviceRgb(0,0,0);
    }
    private String gradeLabel(int gl) {
        if (gl==-2) return "PLAYGROUP"; if (gl==-1) return "PP1";
        if (gl== 0) return "PP2"; return "GRADE " + gl;
    }
    private String getLevelLabel(int gl) {
        if (gl==-2) return "PLAYGROUP"; if (gl==-1) return "PRE-PRIMARY ONE (PP1)";
        if (gl== 0) return "PRE-PRIMARY TWO (PP2)"; return "";
    }
    private String generateFacilitatorComment(String fn, String dg, int gl) {
        String n = fn!=null?fn:"The learner";
        return switch(dg) {
            case "EE1" -> n+" has demonstrated exceptional mastery this term. Outstanding performance \u2014 keep reaching higher!";
            case "EE2" -> n+" has excelled this term and shows strong understanding. Maintain this excellent effort.";
            case "ME1" -> n+" has met expectations with commendable performance. A little more effort will take you to excellence.";
            case "ME2" -> n+" has met expectations this term. Encourage continued practice to improve further.";
            case "AE1" -> n+" is approaching expectations. With more dedication and revision, improvement is very achievable.";
            case "AE2" -> n+" is working towards expectations. Additional support and practice at home is recommended.";
            case "BE1" -> n+" requires significant support this term. Please engage closely with the class teacher for an improvement plan.";
            case "BE2" -> n+" needs urgent academic intervention. Regular revision and parental support are strongly advised.";
            default    -> n+" has completed the term. Continued effort and dedication will lead to improvement.";
        };
    }
}