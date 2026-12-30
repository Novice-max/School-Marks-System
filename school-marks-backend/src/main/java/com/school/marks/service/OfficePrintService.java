package com.school.marks.service;

import com.itextpdf.io.font.constants.StandardFonts;
import com.itextpdf.io.image.ImageDataFactory;
import com.itextpdf.kernel.colors.Color;
import com.itextpdf.kernel.colors.ColorConstants;
import com.itextpdf.kernel.colors.DeviceRgb;
import com.itextpdf.kernel.events.PdfDocumentEvent;
import com.itextpdf.kernel.font.PdfFont;
import com.itextpdf.kernel.font.PdfFontFactory;
import com.itextpdf.kernel.geom.PageSize;
import com.itextpdf.kernel.geom.Rectangle;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfPage;
import com.itextpdf.kernel.pdf.PdfWriter;
import com.itextpdf.kernel.pdf.canvas.PdfCanvas;
import com.itextpdf.kernel.pdf.extgstate.PdfExtGState;
import com.itextpdf.kernel.pdf.xobject.PdfImageXObject;
import com.itextpdf.layout.Document;
import com.itextpdf.layout.borders.Border;
import com.itextpdf.layout.borders.SolidBorder;
import com.itextpdf.layout.element.AreaBreak;
import com.itextpdf.layout.element.Cell;
import com.itextpdf.layout.element.Image;
import com.itextpdf.layout.element.Paragraph;
import com.itextpdf.layout.element.Tab;
import com.itextpdf.layout.element.Table;
import com.itextpdf.layout.element.Text;
import com.itextpdf.layout.properties.TextAlignment;
import com.itextpdf.layout.properties.UnitValue;
import com.itextpdf.layout.properties.VerticalAlignment;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Printed lists for the school office, as A4 portrait PDFs with the school
 * letterhead and a faint logo watermark: class registers, the admission
 * numbers list and the learner movement report.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfficePrintService {

    private final OfficeService office;
    private final AcademicYearService academicYearService;

    private static final Color NAVY = new DeviceRgb(45, 27, 112);
    private static final Color TINT = new DeviceRgb(232, 229, 241);   // light navy for table heads
    private static final Color LINE = new DeviceRgb(110, 110, 110);
    private static final Color MUTED = new DeviceRgb(90, 90, 90);
    private static final float MARGIN = 34f;                         // 12 mm
    private static final float ROW_H = 15.6f;                        // 5.5 mm: 35 learners fit on one page
    private static final String SCHOOL = "SANTA ANA CALM WATERS ACADEMY & J.S.S";
    private static final String MOTTO = "Serving God & Humanity";
    private static final String ADDRESS = "P.O. Box 65039-00618 Nairobi  ·  Tel: 0722 479 793 / 0737 107 950  ·  calmwaters91@gmail.com";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private static byte[] logoBytes;

    private static synchronized byte[] logo() {
        if (logoBytes == null) {
            try (InputStream in = OfficePrintService.class.getResourceAsStream("/static/office_logo.png")) {
                logoBytes = in == null ? new byte[0] : in.readAllBytes();
            } catch (Exception e) {
                log.warn("Office logo could not be read", e);
                logoBytes = new byte[0];
            }
        }
        return logoBytes;
    }

    /** One PDF being written, with its fonts and logo. */
    private static final class Pdf {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final PdfDocument pdf = new PdfDocument(new PdfWriter(out));
        final Document doc;
        final PdfFont reg, bold, italic;
        final PdfImageXObject logo;

        Pdf() throws Exception {
            reg = PdfFontFactory.createFont(StandardFonts.HELVETICA);
            bold = PdfFontFactory.createFont(StandardFonts.HELVETICA_BOLD);
            italic = PdfFontFactory.createFont(StandardFonts.HELVETICA_OBLIQUE);
            byte[] b = logo();
            PdfImageXObject x = null;
            if (b.length > 0) {
                try { x = new PdfImageXObject(ImageDataFactory.create(b)); }
                catch (Exception e) { log.warn("Office logo could not be decoded", e); }
            }
            logo = x;
            pdf.setDefaultPageSize(PageSize.A4);
            pdf.addEventHandler(PdfDocumentEvent.END_PAGE, this::decorate);
            doc = new Document(pdf, PageSize.A4);
            doc.setMargins(MARGIN, MARGIN, MARGIN + 6, MARGIN);
            doc.setFont(reg).setFontSize(9);
        }

        /** Watermark behind the page, printed date and page number at the bottom. */
        private void decorate(com.itextpdf.kernel.events.Event e) {
            try {
                PdfDocumentEvent de = (PdfDocumentEvent) e;
                PdfPage page = de.getPage();
                Rectangle ps = page.getPageSize();
                // the front page of a book with a year mark shows the year instead of the logo
                if (logo != null && !(frontMark != null && pdf.getPageNumber(page) == 1)) {
                    float w = 354f;                                   // 125 mm
                    float h = w * logo.getHeight() / logo.getWidth();
                    PdfCanvas under = new PdfCanvas(page.newContentStreamBefore(), page.getResources(), pdf);
                    under.saveState().setExtGState(new PdfExtGState().setFillOpacity(0.07f));
                    under.addXObjectWithTransformationMatrix(logo, w, 0, 0, h,
                            (ps.getWidth() - w) / 2, (ps.getHeight() - h) / 2 - 20);
                    under.restoreState().release();
                }
                PdfCanvas over = new PdfCanvas(page);
                String printed = "Printed " + LocalDate.now(ZoneId.of("Africa/Nairobi")).format(LONG);
                over.beginText().setFontAndSize(reg, 7.5f).setFillColor(MUTED)
                        .moveText(MARGIN, 20).showText(printed).endText();
                over.release();
            } catch (Exception ex) {
                log.warn("Page decoration failed", ex);   // never lose the list over a watermark
            }
        }

        /** Big slanted text behind the first page (e.g. the black book's year); null = none. */
        String frontMark;

        /** Closes the PDF, then writes "Page X of Y" on every page (and the front-page mark). */
        byte[] finish() throws Exception {
            doc.close();
            ByteArrayOutputStream done = new ByteArrayOutputStream();
            try (PdfDocument d = new PdfDocument(new com.itextpdf.kernel.pdf.PdfReader(new java.io.ByteArrayInputStream(out.toByteArray())),
                                                 new PdfWriter(done))) {
                PdfFont f = PdfFontFactory.createFont(StandardFonts.HELVETICA);
                PdfFont fb = PdfFontFactory.createFont(StandardFonts.HELVETICA_BOLD);
                int n = d.getNumberOfPages();
                for (int i = 1; i <= n; i++) {
                    PdfPage page = d.getPage(i);
                    Rectangle ps = page.getPageSize();
                    if (i == 1 && frontMark != null) {
                        float size = 190f;
                        float w = fb.getWidth(frontMark, size);
                        double a = Math.toRadians(52);
                        float cx = ps.getWidth() / 2, cy = ps.getHeight() / 2 - 30;
                        PdfCanvas under = new PdfCanvas(page.newContentStreamBefore(), page.getResources(), d);
                        under.saveState().setExtGState(new PdfExtGState().setFillOpacity(0.075f))
                             .beginText().setFontAndSize(fb, size).setFillColor(NAVY)
                             .setTextMatrix((float) Math.cos(a), (float) Math.sin(a), (float) -Math.sin(a), (float) Math.cos(a),
                                     cx - (float) Math.cos(a) * w / 2 + (float) Math.sin(a) * size * 0.35f,
                                     cy - (float) Math.sin(a) * w / 2 - (float) Math.cos(a) * size * 0.35f)
                             .showText(frontMark).endText().restoreState().release();
                    }
                    String num = "Page " + i + " of " + n;
                    PdfCanvas over = new PdfCanvas(page);
                    over.beginText().setFontAndSize(f, 7.5f).setFillColor(MUTED)
                        .moveText(ps.getWidth() - MARGIN - f.getWidth(num, 7.5f), 20).showText(num).endText().release();
                }
            }
            return done.toByteArray();
        }

        // ── building blocks ──

        /** Logo, school name, motto, address, navy title band and the info row. */
        void header(String title, String[][] info) {
            Table h = new Table(UnitValue.createPointArray(new float[]{68, 391, 68})).useAllAvailableWidth();
            Cell lc = new Cell().setBorder(Border.NO_BORDER).setPadding(0).setVerticalAlignment(VerticalAlignment.MIDDLE);
            if (logo != null) lc.add(new Image(logo).setWidth(60));
            h.addCell(lc);
            Cell mid = new Cell().setBorder(Border.NO_BORDER).setTextAlignment(TextAlignment.CENTER)
                    .setVerticalAlignment(VerticalAlignment.MIDDLE).setPadding(0);
            mid.add(new Paragraph(SCHOOL).setFont(bold).setFontSize(15).setFontColor(NAVY).setMargin(0));
            mid.add(new Paragraph(MOTTO).setFont(italic).setFontSize(8.5f).setFontColor(MUTED).setMarginTop(2).setMarginBottom(0));
            mid.add(new Paragraph(ADDRESS).setFontSize(8.5f).setFontColor(MUTED).setMarginTop(2).setMarginBottom(0));
            h.addCell(mid);
            h.addCell(new Cell().setBorder(Border.NO_BORDER));
            h.setBorderBottom(new SolidBorder(NAVY, 2.2f)).setMarginBottom(7);
            for (int k = 0; k < 3; k++) h.getCell(0, k).setPaddingBottom(6);
            doc.add(h);

            doc.add(new Paragraph(title).setFont(bold).setFontSize(11).setCharacterSpacing(2)
                    .setFontColor(ColorConstants.WHITE).setBackgroundColor(NAVY)
                    .setTextAlignment(TextAlignment.CENTER).setPadding(4).setMargin(0).setMarginBottom(7));

            Table row = new Table(UnitValue.createPercentArray(info.length)).useAllAvailableWidth().setMarginBottom(8);
            for (String[] kv : info) {
                Cell c = new Cell().setBorder(new SolidBorder(new DeviceRgb(150, 150, 150), 0.6f)).setPadding(4).setPaddingLeft(6);
                c.add(new Paragraph(kv[0].toUpperCase(Locale.ROOT)).setFontSize(6.5f).setFontColor(MUTED)
                        .setCharacterSpacing(0.5f).setMargin(0));
                c.add(new Paragraph(kv[1]).setFont(bold).setFontSize(9.5f).setMargin(0).setMarginTop(1));
                row.addCell(c);
            }
            doc.add(row);
        }

        Cell th(String text, TextAlignment align) { return th(text, align, 1, 1); }

        Cell th(String text, TextAlignment align, int rows, int cols) {
            return new Cell(rows, cols).add(new Paragraph(text).setMargin(0)).setFont(bold).setFontSize(8).setFontColor(NAVY)
                    .setBackgroundColor(TINT).setBorder(new SolidBorder(LINE, 0.6f)).setTextAlignment(align)
                    .setVerticalAlignment(VerticalAlignment.MIDDLE).setPaddingTop(1).setPaddingBottom(1).setPaddingLeft(4).setPaddingRight(4);
        }

        Cell td(String text, TextAlignment align) { return td(text, align, 1); }

        Cell td(String text, TextAlignment align, int cols) {
            return new Cell(1, cols).add(new Paragraph(text == null ? "" : text).setMargin(0).setMultipliedLeading(1.05f))
                    .setFontSize(9).setBorder(new SolidBorder(LINE, 0.6f)).setTextAlignment(align)
                    .setVerticalAlignment(VerticalAlignment.MIDDLE).setHeight(ROW_H)
                    .setPaddingTop(0).setPaddingBottom(0).setPaddingLeft(4).setPaddingRight(4);
        }

        void section(String text) {
            doc.add(new Paragraph(text).setFont(bold).setFontSize(10.5f).setFontColor(NAVY)
                    .setBorderBottom(new SolidBorder(new DeviceRgb(200, 200, 200), 0.6f))
                    .setMarginTop(8).setMarginBottom(4).setPaddingBottom(2));
        }

        /** Signature lines: a top rule over each label, side by side. */
        void signatures(String... labels) {
            Table t = new Table(UnitValue.createPercentArray(new float[]{46, 8, 46})).useAllAvailableWidth().setMarginTop(22);
            for (int i = 0; i < 2; i++) {
                if (i == 1) t.addCell(new Cell().setBorder(Border.NO_BORDER));
                String l = i < labels.length ? labels[i] : null;
                Cell c = new Cell().setBorder(Border.NO_BORDER).setPadding(0).setPaddingTop(2);
                if (l != null) c.setBorderTop(new SolidBorder(ColorConstants.BLACK, 0.8f)).add(new Paragraph(l).setMargin(0).setFontSize(9));
                t.addCell(c);
            }
            doc.add(t);
        }
    }

    // ═══════════════════════ class register ═══════════════════════

    public byte[] register(Long classId, int term) throws Exception {
        String year = academicYearService.currentYear();
        List<Map<String, Object>> classes = office.classLists(classId);
        if (classes.isEmpty()) throw new IllegalArgumentException("No class found");
        Pdf p = new Pdf();
        String[] days = {"M", "T", "W", "T", "F", "M", "T", "W", "T", "F"};
        boolean first = true;
        for (Map<String, Object> c : classes) {
            if (!first) p.doc.add(new AreaBreak());
            first = false;
            List<Map<String, Object>> learners = learners(c);
            p.header("CLASS REGISTER", new String[][]{
                    {"Class", shortName(c)}, {"Term", "Term " + term + " · " + year},
                    {"Class teacher", teacher(c)}, {"Learners", String.valueOf(learners.size())}});

            float[] w = new float[14];
            w[0] = 20; w[1] = 34; w[2] = 153; w[3] = 23;
            for (int i = 4; i < 14; i++) w[i] = 29.7f;
            Table t = new Table(UnitValue.createPointArray(w)).useAllAvailableWidth().setFixedLayout();
            t.addHeaderCell(p.th("#", TextAlignment.CENTER, 2, 1));
            t.addHeaderCell(p.th("Adm", TextAlignment.LEFT, 2, 1));
            t.addHeaderCell(p.th("Name", TextAlignment.LEFT, 2, 1));
            t.addHeaderCell(p.th("Sex", TextAlignment.CENTER, 2, 1));
            for (int k = 0; k < 2; k++)
                t.addHeaderCell(p.th("Week ____  from ____/____", TextAlignment.CENTER, 1, 5).setFontSize(7));
            for (String d : days) t.addHeaderCell(p.th(d, TextAlignment.CENTER).setPadding(1));
            int i = 0;
            for (Map<String, Object> l : learners) {
                t.addCell(p.td(String.valueOf(++i), TextAlignment.CENTER).setFontColor(MUTED));
                t.addCell(p.td(str(l.get("admission_number")), TextAlignment.LEFT));
                t.addCell(p.td(fullName(l), TextAlignment.LEFT));
                t.addCell(p.td(sexLetter(l), TextAlignment.CENTER));
                for (int k = 0; k < 10; k++) t.addCell(p.td("", TextAlignment.CENTER).setPadding(0));
            }
            t.addCell(p.td("Present (count)", TextAlignment.LEFT, 4).setFont(p.bold).setBackgroundColor(new DeviceRgb(240, 238, 246)));
            for (int k = 0; k < 10; k++) t.addCell(p.td("", TextAlignment.CENTER).setPadding(0));
            p.doc.add(t);
            p.signatures("Class teacher's signature", "Head teacher's signature");
        }
        return p.finish();
    }

    // ═══════════════════════ admission numbers list ═══════════════════════

    public byte[] admissionList(Long classId, int term) throws Exception {
        String year = academicYearService.currentYear();
        List<Map<String, Object>> classes = office.classLists(classId);
        if (classes.isEmpty()) throw new IllegalArgumentException("No class found");
        Pdf p = new Pdf();
        boolean first = true;
        for (Map<String, Object> c : classes) {
            if (!first) p.doc.add(new AreaBreak());
            first = false;
            List<Map<String, Object>> learners = new ArrayList<>(learners(c));
            learners.sort(Comparator.comparingLong(l -> admNo(str(l.get("admission_number")))));
            p.header("ADMISSION NUMBERS LIST", new String[][]{
                    {"Class", shortName(c)}, {"Term", "Term " + term + " · " + year},
                    {"Class teacher", teacher(c)}, {"Learners", String.valueOf(learners.size())}});
            Table t = new Table(UnitValue.createPointArray(new float[]{26, 58, 373, 70})).useAllAvailableWidth().setFixedLayout();
            t.addHeaderCell(p.th("#", TextAlignment.CENTER));
            t.addHeaderCell(p.th("Adm No.", TextAlignment.LEFT));
            t.addHeaderCell(p.th("Name", TextAlignment.LEFT));
            t.addHeaderCell(p.th("Gender", TextAlignment.LEFT));
            int i = 0;
            for (Map<String, Object> l : learners) {
                t.addCell(p.td(String.valueOf(++i), TextAlignment.CENTER).setFontColor(MUTED));
                t.addCell(p.td(str(l.get("admission_number")), TextAlignment.LEFT));
                t.addCell(p.td(fullName(l), TextAlignment.LEFT));
                String s = sexLetter(l);
                t.addCell(p.td(s.equals("M") ? "Male" : s.equals("F") ? "Female" : "", TextAlignment.LEFT));
            }
            p.doc.add(t);
        }
        return p.finish();
    }

    // ═══════════════════════ learner movement ═══════════════════════

    @SuppressWarnings("unchecked")
    public byte[] movement(String year, int term) throws Exception {
        Map<String, Object> m = office.movement(year, term);
        List<Map<String, Object>> joined = (List<Map<String, Object>>) m.get("newcomers");
        List<Map<String, Object>> left = (List<Map<String, Object>>) m.get("leavers");
        List<Map<String, Object>> rows = office.movementByClass(year, term, joined, left);
        int start = 0, now = 0;
        for (Map<String, Object> r : rows) { start += (int) r.get("start"); now += (int) r.get("end"); }
        String period = term == 0 ? "School year " + year : "Term " + term + " · " + year;

        Pdf p = new Pdf();
        p.header("LEARNER MOVEMENT", new String[][]{
                {"Period", period}, {"Roll at start", String.valueOf(start)},
                {"Joined / Left", "+" + joined.size() + " / -" + left.size()}, {"Roll at end", String.valueOf(now)}});

        p.section("Summary by class");
        Table s = new Table(UnitValue.createPercentArray(new float[]{30, 14, 14, 14, 14, 14})).useAllAvailableWidth();
        for (String h : new String[]{"Class", "Roll at start", "Joined", "Left", "Roll at end", "Change"})
            s.addHeaderCell(p.th(h, h.equals("Class") ? TextAlignment.LEFT : TextAlignment.CENTER));
        int tj = 0, tl = 0;
        for (Map<String, Object> r : rows) {
            int j = (int) r.get("joined"), l = (int) r.get("left");
            tj += j; tl += l;
            s.addCell(p.td(str(r.get("name")), TextAlignment.LEFT));
            s.addCell(p.td(String.valueOf(r.get("start")), TextAlignment.CENTER));
            s.addCell(p.td(dash(j), TextAlignment.CENTER));
            s.addCell(p.td(dash(l), TextAlignment.CENTER));
            s.addCell(p.td(String.valueOf(r.get("end")), TextAlignment.CENTER));
            s.addCell(p.td(signed(j - l), TextAlignment.CENTER));
        }
        Color tot = new DeviceRgb(240, 238, 246);
        s.addCell(p.td("Whole school", TextAlignment.LEFT).setFont(p.bold).setBackgroundColor(tot));
        for (String v : new String[]{String.valueOf(start), String.valueOf(tj), String.valueOf(tl), String.valueOf(now), signed(tj - tl)})
            s.addCell(p.td(v, TextAlignment.CENTER).setFont(p.bold).setBackgroundColor(tot));
        p.doc.add(s);

        p.section("Newcomers (" + joined.size() + ")");
        if (joined.isEmpty()) p.doc.add(none(p, "No learner joined in this period."));
        else {
            Table t = new Table(UnitValue.createPointArray(new float[]{22, 50, 160, 70, 70, 155})).useAllAvailableWidth();
            for (String h : new String[]{"#", "Adm No.", "Name", "Class", "Joined", "Previous school"})
                t.addHeaderCell(p.th(h, h.equals("#") ? TextAlignment.CENTER : TextAlignment.LEFT));
            int i = 0;
            for (Map<String, Object> r : joined) {
                t.addCell(p.td(String.valueOf(++i), TextAlignment.CENTER).setFontColor(MUTED));
                t.addCell(p.td(str(r.get("admissionNumber")), TextAlignment.LEFT));
                t.addCell(p.td(str(r.get("fullName")), TextAlignment.LEFT));
                t.addCell(p.td(str(r.get("className")), TextAlignment.LEFT));
                t.addCell(p.td(date(r.get("date")), TextAlignment.LEFT));
                t.addCell(p.td(r.get("previousSchool") == null ? "—" : str(r.get("previousSchool")), TextAlignment.LEFT));
            }
            p.doc.add(t);
        }

        p.section("Transfers out / left (" + left.size() + ")");
        if (left.isEmpty()) p.doc.add(none(p, "No learner left in this period."));
        else {
            Table t = new Table(UnitValue.createPointArray(new float[]{22, 50, 225, 115, 115})).useAllAvailableWidth();
            for (String h : new String[]{"#", "Adm No.", "Name", "Class", "Left"})
                t.addHeaderCell(p.th(h, h.equals("#") ? TextAlignment.CENTER : TextAlignment.LEFT));
            int i = 0;
            for (Map<String, Object> r : left) {
                t.addCell(p.td(String.valueOf(++i), TextAlignment.CENTER).setFontColor(MUTED));
                t.addCell(p.td(str(r.get("admissionNumber")), TextAlignment.LEFT));
                t.addCell(p.td(str(r.get("fullName")), TextAlignment.LEFT));
                t.addCell(p.td(str(r.get("className")), TextAlignment.LEFT));
                t.addCell(p.td(date(r.get("date")), TextAlignment.LEFT));
            }
            p.doc.add(t);
        }
        p.signatures("Prepared by (School office)");
        return p.finish();
    }

    // ═══════════════════════ fees black book ═══════════════════════

    private static final Color BOOK_RED = new DeviceRgb(179, 38, 30);
    private static final Color BOOK_BLUE = new DeviceRgb(31, 78, 154);
    private static final Color BOOK_RULE = new DeviceRgb(157, 179, 218);
    private static final DateTimeFormatter BOOK_DAY = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH);
    private static final DateTimeFormatter BOOK_DAY_YEAR = DateTimeFormatter.ofPattern("MMM d ''yy", Locale.ENGLISH);

    /**
     * The black book for one class and a whole school year, laid out like the school's book:
     * one account per learner, Terms 1–3 one under the other, money received on the left, fees
     * invoiced on the right, each term balanced with Balance c/d → Balance b/d.
     */
    @SuppressWarnings("unchecked")
    public byte[] yearBlackBook(String year, String className, List<Map<String, Object>> accounts) throws Exception {
        // Pass 1 lays the book out and notes the page(s) each account lands on; pass 2 prints it
        // with those page numbers in the contents. Both passes are the same size, so pages match.
        Map<Integer, int[]> pages = new HashMap<>();
        blackBook(year, className, accounts, pages, true);
        return blackBook(year, className, accounts, pages, false);
    }

    @SuppressWarnings("unchecked")
    private byte[] blackBook(String year, String className, List<Map<String, Object>> accounts,
                             Map<Integer, int[]> pages, boolean measuring) throws Exception {
        Pdf p = new Pdf();
        p.frontMark = year;
        long net = 0;
        for (Map<String, Object> a : accounts) {
            List<Map<String, Object>> terms = (List<Map<String, Object>>) a.get("terms");
            net += (long) terms.get(terms.size() - 1).get("cd");
        }
        p.header("FEES BLACK BOOK", new String[][]{
                {"Class", className}, {"School year", year + " · Terms 1–3"},
                {"Accounts", String.valueOf(accounts.size())},
                {"Balance c/d (latest term)", net == 0 ? "NIL" : net < 0 ? "Cr " + money(-net) : money(net)}});
        if (accounts.isEmpty()) {
            p.doc.add(new Paragraph("No fees or receipts for this class in " + year + ".").setFont(p.italic).setFontColor(MUTED));
            return p.finish();
        }

        // Contents: every learner and the page their account is on
        p.doc.add(new Paragraph("CONTENTS").setFont(p.bold).setFontSize(9.5f).setFontColor(NAVY)
                .setCharacterSpacing(1.5f).setMarginTop(10).setMarginBottom(3));
        Table toc = new Table(UnitValue.createPercentArray(new float[]{7, 11, 66, 16})).useAllAvailableWidth();
        String[] th = {"No", "Adm", "Learner", "Page"};
        for (int i = 0; i < th.length; i++)
            toc.addHeaderCell(new Cell().setBorder(Border.NO_BORDER).setBorderBottom(new SolidBorder(NAVY, 1f))
                    .setPadding(2).setPaddingLeft(4).setPaddingRight(4)
                    .setTextAlignment(i == 3 ? TextAlignment.RIGHT : TextAlignment.LEFT)
                    .add(new Paragraph(th[i]).setFont(p.bold).setFontSize(8.5f).setFontColor(BOOK_RED).setMargin(0)));
        for (int i = 0; i < accounts.size(); i++) {
            Map<String, Object> a = accounts.get(i);
            int[] pg = pages.get(i);
            String where = measuring || pg == null ? "00–00" : pg[0] == pg[1] ? String.valueOf(pg[0]) : pg[0] + "–" + pg[1];
            String extra = str(a.get("status")).equals("ACTIVE") ? "" : str(a.get("status")).equals("GRADUATED") ? "  (graduated)" : "  (left)";
            String[] v = {String.valueOf(i + 1), str(a.get("admissionNumber")), str(a.get("fullName")), where};
            for (int c = 0; c < 4; c++) {
                Paragraph para = new Paragraph(v[c]).setFontSize(9).setMargin(0);
                if (c == 2 && !extra.isEmpty()) para.add(new Text(extra).setFontColor(MUTED).setFontSize(7.5f));
                if (c == 3) para.setFont(p.bold);
                toc.addCell(new Cell().setBorder(Border.NO_BORDER).setPadding(1.6f).setPaddingLeft(4).setPaddingRight(4)
                        .setBorderBottom(new com.itextpdf.layout.borders.DottedBorder(new DeviceRgb(190, 190, 190), 0.6f))
                        .setTextAlignment(c == 3 ? TextAlignment.RIGHT : TextAlignment.LEFT).add(para));
            }
        }
        p.doc.add(toc);
        p.doc.add(new AreaBreak());

        int schoolYear = Integer.parseInt(year);
        for (int i = 0; i < accounts.size(); i++) {
            Map<String, Object> a = accounts.get(i);
            List<Map<String, Object>> terms = (List<Map<String, Object>>) a.get("terms");
            long last = (long) terms.get(terms.size() - 1).get("cd");
            String status = last == 0 ? "NIL" : last > 0 ? "owes " + money(last) : "in credit " + money(-last);
            Table name = new Table(UnitValue.createPercentArray(new float[]{65, 35})).useAllAvailableWidth();
            name.addCell(new Cell().setBorder(Border.NO_BORDER).setPadding(0).add(new Paragraph()
                    .add(new Text(str(a.get("fullName"))).setFont(p.bold).setFontSize(10.5f))
                    .add(new Text("  ·  Adm " + a.get("admissionNumber")).setFontColor(BOOK_BLUE).setFontSize(10.5f))
                    .add(new Text(str(a.get("status")).equals("ACTIVE") ? "" : str(a.get("status")).equals("GRADUATED") ? "  (graduated)" : "  (left)").setFontColor(MUTED).setFontSize(8.5f))
                    .setMargin(0)));
            name.addCell(new Cell().setBorder(Border.NO_BORDER).setPadding(0).setTextAlignment(TextAlignment.RIGHT)
                    .setVerticalAlignment(VerticalAlignment.BOTTOM)
                    .add(new Paragraph("Balance c/d after Term " + terms.get(terms.size() - 1).get("term") + ": " + status).setFontSize(8.5f).setMargin(0)));
            name.setBorderBottom(new SolidBorder(BOOK_BLUE, 1f)).setMarginBottom(2);
            com.itextpdf.layout.element.Div account = new com.itextpdf.layout.element.Div().setKeepTogether(true).setMarginBottom(14);
            account.add(name);
            for (Map<String, Object> t : terms) {
                int term = (int) t.get("term");
                account.add(new Paragraph("TERM " + term + " · " + year).setFont(p.bold).setFontSize(8.5f).setFontColor(NAVY)
                        .setCharacterSpacing(1).setBackgroundColor(new DeviceRgb(241, 239, 248)).setPadding(2).setPaddingLeft(5)
                        .setMarginTop(5).setMarginBottom(0));
                account.add(termTable(p, t, com.school.marks.service.FeeService.termMonth(term), schoolYear));
            }
            if (measuring) account.setNextRenderer(new PageNoter(account, i, pages));
            p.doc.add(account);
        }
        return p.finish();
    }

    /** Notes the first and last page an account is drawn on (an account that runs over has two). */
    private static final class PageNoter extends com.itextpdf.layout.renderer.DivRenderer {
        private final int key;
        private final Map<Integer, int[]> pages;
        PageNoter(com.itextpdf.layout.element.Div d, int key, Map<Integer, int[]> pages) { super(d); this.key = key; this.pages = pages; }
        @Override public com.itextpdf.layout.renderer.IRenderer getNextRenderer() {
            return new PageNoter((com.itextpdf.layout.element.Div) modelElement, key, pages);
        }
        @Override public void draw(com.itextpdf.layout.renderer.DrawContext ctx) {
            super.draw(ctx);
            int pg = getOccupiedArea().getPageNumber();
            pages.merge(key, new int[]{pg, pg}, (o, x) -> new int[]{Math.min(o[0], pg), Math.max(o[1], pg)});
        }
    }

    /** One term of one account: receipts left, fees right, balanced and double-ruled. */
    @SuppressWarnings("unchecked")
    private Table termTable(Pdf p, Map<String, Object> a, String month, int schoolYear) {
        long bd = (long) a.get("bd"), cd = (long) a.get("cd");
        List<String[]> left = new ArrayList<>(), right = new ArrayList<>();
        if (bd < 0) left.add(new String[]{"", "Balance b/d", money(-bd), "b"});
        for (Map<String, Object> r : (List<Map<String, Object>>) a.get("receiptList")) {
            LocalDate d = (LocalDate) r.get("date");
            left.add(new String[]{d.format(d.getYear() == schoolYear ? BOOK_DAY : BOOK_DAY_YEAR), str(r.get("receiptNo")), money((long) r.get("amount")), ""});
        }
        if (bd > 0) right.add(new String[]{"", "Balance b/d", money(bd), "b"});
        for (Map<String, Object> c : (List<Map<String, Object>>) a.get("charges"))
            right.add(new String[]{month, c.get("name") != null ? str(c.get("name")) : itemName(str(c.get("item"))), money((long) c.get("amount")), ""});
        if (cd > 0) left.add(new String[]{"", "Balance c/d", money(cd), "b"});
        if (cd < 0) right.add(new String[]{"", "Balance c/d", money(-cd), "b"});
        long total = Math.max(bd, 0) + (long) a.get("charged") + Math.max(-cd, 0);

        Table t = new Table(UnitValue.createPointArray(new float[]{44, 126, 62, 44, 189, 62})).useAllAvailableWidth().setFixedLayout();
        String[] heads = {"Date", "Receipt No.", "Amount", "Date", "Details", "Amount"};
        for (int i = 0; i < heads.length; i++)
            t.addCell(bookCell(heads[i], i, p).setFontColor(BOOK_RED).setFont(p.bold).setFontSize(8)
                    .setBorderBottom(new SolidBorder(BOOK_BLUE, 0.8f)));
        int n = Math.max(left.size(), right.size());
        for (int r = 0; r < n; r++) {
            String[] l = r < left.size() ? left.get(r) : new String[]{"", "", "", ""};
            String[] g = r < right.size() ? right.get(r) : new String[]{"", "", "", ""};
            for (int i = 0; i < 6; i++) {
                String[] side = i < 3 ? l : g;
                Cell c = bookCell(side[i % 3], i, p);
                if ("b".equals(side[3]) && i % 3 != 0) c.setFont(p.italic).setFontColor(new DeviceRgb(70, 70, 70));
                t.addCell(c);
            }
        }
        for (int i = 0; i < 6; i++) {
            Cell c = bookCell(i % 3 == 2 ? money(total) : "", i, p).setBorderBottom(Border.NO_BORDER);
            if (i % 3 == 2) c.setFont(p.bold).setBorderTop(new SolidBorder(ColorConstants.BLACK, 0.8f))
                    .setBorderBottom(new com.itextpdf.layout.borders.DoubleBorder(ColorConstants.BLACK, 2f));
            t.addCell(c);
        }
        return t;
    }

    // ═══════════════════════ invoice & payments (like the manager's Excel) ═══════════════════════

    /**
     * The whole school's invoice and payments for one term, one landscape page per class, laid out
     * like the manager's Excel: class and term on top, rotated headings, Times New Roman, TOTAL row.
     * Amount paid = receipts typed up to now. Each class is a map with name, items (headings) and rows.
     */
    @SuppressWarnings("unchecked")
    public byte[] invoicePdf(String termTitle, List<Map<String, Object>> classes) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfDocument pdf = new PdfDocument(new PdfWriter(out));
        pdf.getDocumentInfo().setTitle("Invoice " + termTitle);
        PdfFont tr = PdfFontFactory.createFont(StandardFonts.TIMES_ROMAN);
        PdfFont tb = PdfFontFactory.createFont(StandardFonts.TIMES_BOLD);
        byte[] lb = logo();
        PdfImageXObject logo = lb.length > 0 ? new PdfImageXObject(ImageDataFactory.create(lb)) : null;
        pdf.addEventHandler(PdfDocumentEvent.END_PAGE, e -> {
            if (logo == null) return;
            PdfPage page = ((PdfDocumentEvent) e).getPage();
            Rectangle ps = page.getPageSize();
            float w = 400f, h = w * logo.getHeight() / logo.getWidth();
            PdfCanvas under = new PdfCanvas(page.newContentStreamBefore(), page.getResources(), pdf);
            under.saveState().setExtGState(new PdfExtGState().setFillOpacity(0.07f));
            under.addXObjectWithTransformationMatrix(logo, w, 0, 0, h, (ps.getWidth() - w) / 2, (ps.getHeight() - h) / 2);
            under.restoreState().release();
        });
        Document doc = new Document(pdf, PageSize.A4.rotate());
        doc.setMargins(22, 20, 22, 20);
        Color line = ColorConstants.BLACK;
        // Page plan: each class starts on a new page. A class that can fit on one page is squeezed onto it
        // (rows down to 13 pt). A longer class runs over several pages, and the last page always carries
        // at least 4 learners with the TOTAL, so TOTAL never sits alone under a repeated header.
        final float usable = PageSize.A4.rotate().getHeight() - 44f;   // page height minus top/bottom margins
        final float headH = 124f, totalH = 21f, normalRow = 18f, minRow = 13f, border = 1.2f;  // measured on the printed page
        boolean first = true;
        for (Map<String, Object> c : classes) {
            List<String> items = (List<String>) c.get("headings");
            List<Map<String, Object>> rows = (List<Map<String, Object>>) c.get("rows");
            int n = items.size();
            float[] w = new float[6 + n + 1];
            w[0] = 26; w[1] = 40; w[2] = 230; w[3] = 52;
            for (int i = 0; i < n; i++) w[4 + i] = 52;
            w[4 + n] = 62; w[5 + n] = 58; w[6 + n] = 58;
            List<String> rot = new ArrayList<>();
            rot.add("BBF"); rot.addAll(items); rot.add("AMOUNT INVOICE"); rot.add("AMOUNT PAID"); rot.add("BALANCE DUE");

            float room = usable - headH - totalH;
            float rowH;
            List<List<Map<String, Object>>> pages = new ArrayList<>();
            if (rows.size() * (minRow + border) <= room) {
                rowH = Math.min(normalRow, rows.isEmpty() ? normalRow : room / rows.size() - border);
                pages.add(rows);
            } else {
                rowH = normalRow;
                int per = Math.max(1, (int) ((usable - headH) / (rowH + border)));      // rows per full page
                int lastRoom = Math.max(1, (int) (room / (rowH + border)));            // rows that fit with the TOTAL
                List<Integer> sizes = new ArrayList<>();
                int left = rows.size();
                while (left > lastRoom) { int take = Math.min(per, left - Math.min(4, lastRoom)); sizes.add(take); left -= take; }
                sizes.add(left);
                int at = 0;
                for (int k : sizes) { pages.add(rows.subList(at, at + k)); at += k; }
            }
            float fsRow = rowH < 15.5f ? 9f : 10f;

            long[] tot = new long[rot.size()];
            for (Map<String, Object> r : rows) {
                long[] v = (long[]) r.get("values");
                for (int i = 0; i < v.length; i++) tot[i] += v[i];
            }
            int no = 0;
            for (int pi = 0; pi < pages.size(); pi++) {
                if (!first) doc.add(new AreaBreak());
                first = false;
                Table t = new Table(UnitValue.createPointArray(w)).useAllAvailableWidth().setFixedLayout();
                // Title row: class name over the name column, term across the figures
                t.addHeaderCell(new Cell(1, 2).setBorder(Border.NO_BORDER));
                t.addHeaderCell(new Cell().add(new Paragraph(str(c.get("sheet")) + (pages.size() > 1 ? "  (" + (pi + 1) + "/" + pages.size() + ")" : "")).setMargin(0))
                        .setFont(tb).setFontSize(11).setBorder(new SolidBorder(line, 0.6f)).setPaddingLeft(4));
                t.addHeaderCell(new Cell(1, w.length - 3).add(new Paragraph(termTitle).setMargin(0)).setFont(tb).setFontSize(11)
                        .setBorder(new SolidBorder(line, 0.6f)).setTextAlignment(TextAlignment.CENTER));
                for (String h : new String[]{"NO", "ADM", "PUPIL'S NAME"})
                    t.addHeaderCell(new Cell().add(new Paragraph(h).setMargin(0)).setFont(tb).setFontSize(9)
                            .setBorder(new SolidBorder(line, 0.6f)).setVerticalAlignment(VerticalAlignment.BOTTOM).setTextAlignment(TextAlignment.CENTER));
                for (String h : rot) t.addHeaderCell(new Cell().add(new Paragraph(h).setMargin(0).setRotationAngle(Math.PI / 2))
                        .setFont(tb).setFontSize(8.5f).setHeight(92).setBorder(new SolidBorder(line, 0.6f))
                        .setVerticalAlignment(VerticalAlignment.BOTTOM).setTextAlignment(TextAlignment.CENTER).setPadding(2));
                for (Map<String, Object> r : pages.get(pi)) {
                    no++;
                    t.addCell(xlRow(String.valueOf(no), tr, TextAlignment.CENTER, line, rowH, fsRow));
                    t.addCell(xlRow(str(r.get("adm")), tb, TextAlignment.LEFT, line, rowH, fsRow));
                    t.addCell(xlRow(str(r.get("name")), tr, TextAlignment.LEFT, line, rowH, fsRow));
                    long[] v = (long[]) r.get("values");     // BBF, items..., invoiced, paid, balance
                    for (int i = 0; i < v.length; i++) {
                        boolean always = i >= v.length - 3;    // invoiced, paid, balance always show a figure
                        boolean isBold = i == v.length - 3 || i == v.length - 1;
                        String txt = v[i] == 0 && !always ? "" : (v[i] < 0 ? "-" + money(-v[i]) : money(v[i]));
                        if (i == v.length - 2 && v[i] == 0) txt = "";      // amount paid blank until something is paid
                        t.addCell(xlRow(txt, isBold ? tb : tr, TextAlignment.RIGHT, line, rowH, fsRow));
                    }
                }
                if (pi == pages.size() - 1) {
                    t.addCell(new Cell(1, 3).add(new Paragraph("TOTAL").setMargin(0)).setFont(tb).setFontSize(10)
                            .setBorder(new SolidBorder(line, 0.6f)).setTextAlignment(TextAlignment.CENTER).setPadding(3));
                    for (long v : tot) t.addCell(xl(v < 0 ? "-" + money(-v) : money(v), tb, TextAlignment.RIGHT, line));
                }
                doc.add(t);
            }
        }
        if (classes.isEmpty()) doc.add(new Paragraph("No classes for this term."));
        doc.close();
        return out.toByteArray();
    }

    // ═══════════════════════ learners' invoices (one A4 page each) ═══════════════════════

    private static final String INVOICE_PO_BOX = "P.O BOX 65039-00618";
    private static final DateTimeFormatter SLASH = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static byte[] invoiceLogoBytes;

    private static synchronized byte[] invoiceLogo() {
        if (invoiceLogoBytes == null) {
            try (InputStream in = OfficePrintService.class.getResourceAsStream("/static/invoice_logo.png")) {
                invoiceLogoBytes = in == null ? logo() : in.readAllBytes();
            } catch (Exception e) {
                log.warn("Invoice logo could not be read", e);
                invoiceLogoBytes = logo();
            }
        }
        return invoiceLogoBytes;
    }

    /**
     * The school's invoice, one learner per A4 page, laid out like the invoice Excel:
     * address, invoice box (term, date, number), Bill to, the items, total and how to pay.
     * Each row is a map from FeeService.printRows / issueInvoices.
     */
    @SuppressWarnings("unchecked")
    public byte[] learnerInvoices(String year, int term, List<Map<String, Object>> rows) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfDocument pdf = new PdfDocument(new PdfWriter(out));
        pdf.getDocumentInfo().setTitle("Invoices Term " + term + " " + year);
        PdfFont tr = PdfFontFactory.createFont(StandardFonts.TIMES_ROMAN);
        PdfFont tb = PdfFontFactory.createFont(StandardFonts.TIMES_BOLD);
        PdfFont ti = PdfFontFactory.createFont(StandardFonts.TIMES_ITALIC);
        PdfFont tbi = PdfFontFactory.createFont(StandardFonts.TIMES_BOLDITALIC);
        byte[] lb = invoiceLogo();
        PdfImageXObject logo = null;
        if (lb.length > 0) {
            try { logo = new PdfImageXObject(ImageDataFactory.create(lb)); }
            catch (Exception e) { log.warn("Invoice logo could not be decoded", e); }
        }
        Color line = ColorConstants.BLACK;
        float fs = 11.5f, rowH = 17.5f, left = 47f;
        String heading = "INVOICE: TERM " + term + " " + year;

        for (Map<String, Object> r : rows) {
            PdfPage page = pdf.addNewPage(PageSize.A4);
            Rectangle ps = page.getPageSize();
            float H = ps.getHeight();

            // Watermark: the school badge stretched wide behind the bill and the items
            if (logo != null) {
                float w = 480f, h = 420f;
                PdfCanvas under = new PdfCanvas(page.newContentStreamBefore(), page.getResources(), pdf);
                under.saveState().setExtGState(new PdfExtGState().setFillOpacity(0.08f));
                under.addXObjectWithTransformationMatrix(logo, w, 0, 0, h, (ps.getWidth() - w) / 2, H - 600f);
                under.restoreState().release();
            }
            PdfCanvas pc = new PdfCanvas(page);

            // School name and address, top left
            com.itextpdf.layout.Canvas head = new com.itextpdf.layout.Canvas(pc, new Rectangle(left, 0, 400, H - 70));
            for (String txt : new String[]{"SANTA ANA CALM WATERS ACADEMY", INVOICE_PO_BOX, "RUARAKA, NAIROBI", "KENYA"})
                head.add(new Paragraph(txt).setFont(tb).setFontSize(13.5f).setMargin(0).setFixedLeading(20.5f));
            head.close();

            // Invoice box, right
            Table box = new Table(UnitValue.createPointArray(new float[]{124.5f, 124.5f})).setFixedLayout();
            box.addCell(new Cell(1, 2).add(new Paragraph(heading).setMargin(0)).setFont(tb).setFontSize(fs)
                    .setTextAlignment(TextAlignment.CENTER).setBorder(new SolidBorder(line, 0.75f)).setHeight(rowH).setPadding(1.5f));
            box.addCell(invCell("Date:", tb, fs, TextAlignment.CENTER, line, rowH));
            box.addCell(invCell("Invoice No:", tb, fs, TextAlignment.CENTER, line, rowH));
            String d = str(r.get("invoiceDate"));
            box.addCell(invCell(d.isEmpty() ? "" : LocalDate.parse(d).format(SLASH), tb, fs, TextAlignment.CENTER, line, rowH));
            box.addCell(invCell(r.get("invoiceNo") == null ? "" : String.valueOf(r.get("invoiceNo")), tr, fs, TextAlignment.CENTER, line, rowH));
            place(pc, box, 324f, 170f, 249f, H);

            // Bill to, left
            Table bill = new Table(UnitValue.createPointArray(new float[]{277f})).setFixedLayout();
            String cls = str(r.get("className"));
            bill.addCell(invCell("BILL TO:-", tb, fs, TextAlignment.CENTER, line, rowH));
            bill.addCell(invCell(str(r.get("fullName")).toUpperCase(Locale.ENGLISH), tb, fs, TextAlignment.CENTER, line, rowH));
            bill.addCell(invCell((cls.isEmpty() ? "" : cls.toUpperCase(Locale.ENGLISH) + "  ·  ") + "ADM " + str(r.get("admissionNumber")),
                    tb, fs, TextAlignment.CENTER, line, rowH));
            place(pc, bill, left, 255f, 277f, H);

            // Items
            Map<String, Long> lines = (Map<String, Long>) r.get("lines");
            long bd = ((Number) r.get("bd")).longValue();
            long total = ((Number) r.get("total")).longValue();
            Table t = new Table(UnitValue.createPointArray(new float[]{28f, 235f, 112f, 151f})).setFixedLayout();
            t.addCell(invCell("NO", tb, fs, TextAlignment.CENTER, line, rowH).setPaddingLeft(1).setPaddingRight(1));
            t.addCell(invCell("ITEM DESCRIPTION", tb, fs, TextAlignment.LEFT, line, rowH));
            t.addCell(invCell("PRICE", tb, fs, TextAlignment.CENTER, line, rowH));
            t.addCell(invCell("AMOUNT (Ksh)", tb, fs, TextAlignment.CENTER, line, rowH));
            Object[][] items = {
                    {bd < 0 ? new Text("Overpayment").setFont(tr) : new Text("Balance due").setFont(tr), null, bd},
                    {new Text("Admission fee ").setFont(tr), new Text("(Once)").setFont(ti), lines.getOrDefault("REGISTRATION", 0L)},
                    {new Text("Tuition fee @ ").setFont(tr), new Text("Term").setFont(ti), lines.getOrDefault("TUITION", 0L)},
                    {new Text("Transport @ ").setFont(tr), new Text("Term (Optional)").setFont(ti), lines.getOrDefault("TRANSPORT", 0L)},
                    {new Text("Lunch @ ").setFont(tr), new Text("Term (Optional)").setFont(ti), lines.getOrDefault("LUNCH", 0L)},
                    {new Text("Uniform").setFont(tr), null, lines.getOrDefault("UNIFORM", 0L)},
            };
            // Extras (Saturday classes, swimming, trips, ...) follow, each on its own line under its own name
            List<Map<String, Object>> extras = (List<Map<String, Object>>) r.getOrDefault("extras", List.of());
            List<Object[]> all = new ArrayList<>(Arrays.asList(items));
            for (Map<String, Object> e : extras) all.add(new Object[]{new Text(str(e.get("name"))).setFont(tr), null, ((Number) e.get("amount")).longValue(), true});
            int blanks = Math.max(1, 4 - extras.size());
            float lineH = all.size() + blanks > 10 ? Math.max(11.5f, rowH * 10f / (all.size() + blanks)) : rowH;
            Color extraFill = new DeviceRgb(255, 247, 214);
            int no = 0;
            for (Object[] it : all) {
                no++;
                boolean isExtra = it.length > 3;
                Color fill = isExtra ? extraFill : null;
                Cell cNo = invCell(String.valueOf(no), tr, fs, TextAlignment.RIGHT, line, lineH);
                if (fill != null) cNo.setBackgroundColor(fill);
                t.addCell(cNo);
                Paragraph desc = new Paragraph().setMargin(0).add((Text) it[0]);
                if (it[1] != null) desc.add((Text) it[1]);
                Cell cDesc = new Cell().add(desc).setFontSize(fs).setBorder(new SolidBorder(line, 0.75f)).setHeight(lineH)
                        .setPaddingTop(1.5f).setPaddingBottom(0).setPaddingLeft(4).setVerticalAlignment(VerticalAlignment.MIDDLE);
                Cell cPrice = invCell("", tr, fs, TextAlignment.CENTER, line, lineH);
                long v = (Long) it[2];
                Cell cAmt = invCell(v == 0 ? "" : v < 0 ? "(" + money(-v) + ")" : money(v), tr, fs, TextAlignment.CENTER, line, lineH);
                if (fill != null) { cDesc.setBackgroundColor(fill); cPrice.setBackgroundColor(fill); cAmt.setBackgroundColor(fill); }
                t.addCell(cDesc); t.addCell(cPrice); t.addCell(cAmt);
            }
            for (int i = 0; i < blanks; i++) for (int c = 0; c < 4; c++) t.addCell(invCell("", tr, fs, TextAlignment.CENTER, line, lineH));
            t.addCell(invCell("", tr, fs, TextAlignment.CENTER, line, 58f));
            t.addCell(invCell("", tr, fs, TextAlignment.CENTER, line, 58f));
            t.addCell(invCell("TOTAL", tb, fs, TextAlignment.CENTER, line, 58f));
            t.addCell(invCell(total < 0 ? "(" + money(-total) + ")" : money(total), tb, fs, TextAlignment.CENTER, line, 58f));
            place(pc, t, left, 356f, 526f, H);

            // How to pay
            com.itextpdf.layout.Canvas pay = new com.itextpdf.layout.Canvas(pc, new Rectangle(left, 0, 480, H - 664f));
            pay.add(new Paragraph(new Text("MODE OF PAYMENT").setUnderline()).setFont(tb).setFontSize(fs).setMargin(0).setPaddingLeft(28).setFixedLeading(16.5f));
            pay.add(payLine("1", new Text("PAYBILL NO: ").setFont(tr), new Text("309054").setFont(tb), fs));
            pay.add(payLine("", new Text("ACCOUNT NO: NAME & CLASS OF YOUR CHILD").setFont(tr), null, fs));
            pay.add(payLine("", new Text(" ").setFont(tr), null, fs));
            pay.add(payLine("2", new Text("CO-OP BANK").setFont(tr), null, fs));
            pay.add(payLine("", new Text("JKIA BRANCH").setFont(tr), null, fs));
            pay.add(payLine("", new Text("A/C NO:- ").setFont(tr), new Text("01192767261000").setFont(tb), fs));
            pay.add(payLine("", new Text("A/C NAME:- SANTA ANA CALM WATERS ACADEMY").setFont(tr), null, fs));
            pay.close();

            com.itextpdf.layout.Canvas nb = new com.itextpdf.layout.Canvas(pc, new Rectangle(left, 0, 526f, H - 806f));
            nb.add(new Paragraph("N/B:- WE DON'T ACCEPT CASH PAYMENT").setFont(tbi).setFontSize(fs)
                    .setFontColor(new DeviceRgb(230, 0, 0)).setTextAlignment(TextAlignment.CENTER).setMargin(0));
            nb.close();
            pc.release();
        }
        if (rows.isEmpty()) {
            Document doc = new Document(pdf);
            doc.add(new Paragraph("No invoices to print."));
            doc.close();
        } else pdf.close();
        return out.toByteArray();
    }

    /** Lays a table out with its top edge {@code top} points below the top of the page. */
    private static void place(PdfCanvas pc, Table t, float x, float top, float width, float pageH) {
        com.itextpdf.layout.Canvas c = new com.itextpdf.layout.Canvas(pc, new Rectangle(x, 0, width + 1, pageH - top));
        c.add(t.setWidth(width));
        c.close();
    }

    private static Cell invCell(String text, PdfFont f, float size, TextAlignment a, Color line, float h) {
        return new Cell().add(new Paragraph(text).setMargin(0)).setFont(f).setFontSize(size).setTextAlignment(a)
                .setBorder(new SolidBorder(line, 0.75f)).setHeight(h).setVerticalAlignment(VerticalAlignment.MIDDLE)
                .setPaddingTop(1.5f).setPaddingBottom(0).setPaddingLeft(4).setPaddingRight(4);
    }

    private static Paragraph payLine(String no, Text a, Text b, float size) {
        Paragraph p = new Paragraph().setMargin(0).setFontSize(size).setFixedLeading(16.5f);
        p.add(new Text(no).setFont(a.getProperty(com.itextpdf.layout.properties.Property.FONT)).setFontSize(size));
        p.add(new Tab());
        p.add(a);
        if (b != null) p.add(b);
        p.addTabStops(new com.itextpdf.layout.element.TabStop(28f));
        return p;
    }

    /** A figure cell of a fixed height, so a class can be fitted onto one page. */
    private static Cell xlRow(String text, PdfFont f, TextAlignment a, Color line, float h, float size) {
        return new Cell().add(new Paragraph(text).setMargin(0).setFixedLeading(size + 1)).setFont(f).setFontSize(size).setTextAlignment(a)
                .setBorder(new SolidBorder(line, 0.6f)).setVerticalAlignment(VerticalAlignment.MIDDLE).setHeight(h)
                .setPaddingTop(0).setPaddingBottom(0).setPaddingLeft(4).setPaddingRight(4);
    }

    private static Cell xl(String text, PdfFont f, TextAlignment a, Color line) {
        return new Cell().add(new Paragraph(text).setMargin(0)).setFont(f).setFontSize(10).setTextAlignment(a)
                .setBorder(new SolidBorder(line, 0.6f)).setVerticalAlignment(VerticalAlignment.MIDDLE)
                .setPaddingTop(2.5f).setPaddingBottom(2.5f).setPaddingLeft(4).setPaddingRight(4);
    }

    private static Cell bookCell(String text, int col, Pdf p) {
        Cell c = new Cell().add(new Paragraph(text == null ? "" : text).setMargin(0)).setFontSize(9)
                .setBorder(Border.NO_BORDER).setBorderBottom(new SolidBorder(BOOK_RULE, 0.5f))
                .setPaddingTop(2).setPaddingBottom(2).setPaddingLeft(4).setPaddingRight(4).setHeight(14.5f);
        if (col % 3 == 2) c.setTextAlignment(TextAlignment.RIGHT);
        if (col != 5) c.setBorderRight(new SolidBorder(BOOK_RULE, 0.5f));
        if (col == 3) c.setBorderLeft(new SolidBorder(BOOK_RED, 1.4f));
        return c;
    }

    private static String money(long n) { return String.format("%,d", n); }

    private static String itemName(String item) {
        return switch (item) {
            case "REGISTRATION" -> "Registration"; case "TUITION" -> "Tuition"; case "TRANSPORT" -> "Transport";
            case "LUNCH" -> "Lunch"; case "SATURDAY_CLASSES" -> "Saturday classes"; case "PROJECT_TRIP" -> "Project / trip";
            case "UNIFORM" -> "Uniform"; case "EXTRA" -> "Extra"; default -> "Other";
        };
    }

    // ═══════════════════════ school transfer letter ═══════════════════════

    /** The school's transfer letter, as on the paper version, with the code printed small at the bottom right. */
    public byte[] transferLetter(Map<String, String> l, String code) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfDocument pdf = new PdfDocument(new PdfWriter(out));
        pdf.getDocumentInfo().setTitle("School transfer letter");
        PdfFont serif = PdfFontFactory.createFont(StandardFonts.TIMES_ROMAN);
        PdfFont serifBold = PdfFontFactory.createFont(StandardFonts.TIMES_BOLD);
        PdfFont serifItalic = PdfFontFactory.createFont(StandardFonts.TIMES_ITALIC);
        PdfFont fill = PdfFontFactory.createFont(StandardFonts.HELVETICA_BOLD);
        byte[] lb = logo();
        PdfImageXObject logo = lb.length > 0 ? new PdfImageXObject(ImageDataFactory.create(lb)) : null;

        // Frame, watermark and code are drawn on the page itself
        PdfPage page = pdf.addNewPage(PageSize.A4);
        Rectangle ps = page.getPageSize();
        PdfCanvas under = new PdfCanvas(page.newContentStreamBefore(), page.getResources(), pdf);
        under.saveState();   // keep colours and line widths from leaking into the letter text
        float o = 28f;
        under.setLineWidth(2.6f).rectangle(o, o, ps.getWidth() - 2 * o, ps.getHeight() - 2 * o).stroke();
        float i = o + 6.5f;
        under.setLineWidth(0.8f).rectangle(i, i, ps.getWidth() - 2 * i, ps.getHeight() - 2 * i).stroke();
        if (logo != null) {
            float w = 380f, h = w * logo.getHeight() / logo.getWidth();
            under.saveState().setExtGState(new PdfExtGState().setFillOpacity(0.07f));
            under.addXObjectWithTransformationMatrix(logo, w, 0, 0, h, (ps.getWidth() - w) / 2, (ps.getHeight() - h) / 2 - 30);
            under.restoreState();
        }
        under.beginText().setFontAndSize(PdfFontFactory.createFont(StandardFonts.HELVETICA), 6.5f)
                .setFillColor(new DeviceRgb(150, 150, 150))
                .moveText(ps.getWidth() - i - 8 - 6.5f * 0.556f * code.length(), i + 6).showText(code).endText();
        under.restoreState().release();

        Document doc = new Document(pdf, PageSize.A4);
        doc.setMargins(i + 30, i + 40, i + 30, i + 40);
        doc.setFont(serif).setFontSize(13.5f);

        if (logo != null) doc.add(new Image(logo).setWidth(98).setHorizontalAlignment(com.itextpdf.layout.properties.HorizontalAlignment.CENTER));
        doc.add(centre("SANTA ANA CALM WATERS ACADEMY", serifBold, 17).setMarginTop(6));
        doc.add(centre("P.O BOX 65039-00618 NAIROBI", serifBold, 13));
        doc.add(centre("TEL: 0722479793/0737107950", serifBold, 13));
        doc.add(centre("calmwaters91@gmail.com", serif, 12.5f).setFontColor(new DeviceRgb(31, 95, 168)).setUnderline());
        doc.add(centre("SCHOOL TRANSFER LETTER", serifBold, 17).setUnderline(0.9f, -2.5f).setMarginTop(26).setMarginBottom(24));

        doc.add(new Paragraph().setMultipliedLeading(1.75f).setMargin(0)
                .add(new Text("This is to certify that  ")).add(fillIn(l.get("name"), fill)).add(new Text("\n"))
                .add(new Text("was enrolled in this school in ")).add(fillIn(l.get("joinedClass"), fill))
                .add(new Text(" in ")).add(fillIn(l.get("joinedMonth"), fill))
                .add(new Text(" and left in ")).add(fillIn(l.get("leftMonth"), fill))
                .add(new Text(" having completed the approved course for ")).add(fillIn(l.get("classLeft") + ".", fill)));

        doc.add(new Paragraph().setMarginTop(20).setMarginBottom(0)
                .add(new Text("Date of birth (in admission register) ")).add(fillIn(l.get("dateOfBirth"), fill)));

        Paragraph first = idLine("ADMISSION NUMBER", l.get("admissionNumber"), fill).setMarginTop(22);
        doc.add(first);
        if (!l.get("kemis").isEmpty()) doc.add(idLine("KEMIS NUMBER", l.get("kemis"), fill));
        if (!l.get("assessment").isEmpty()) doc.add(idLine("ASSESSMENT NUMBER", l.get("assessment"), fill));

        doc.add(new Paragraph("School rubber stamp").setFont(serifBold).setUnderline().setMarginTop(34).setMarginBottom(0));
        doc.add(new Paragraph("Sign:" + ".".repeat(48)).setMarginTop(58).setMarginBottom(0));
        doc.add(new Paragraph("Date:" + ".".repeat(48)).setMarginTop(14).setMarginBottom(0));

        doc.showTextAligned(new Paragraph("This certificate is issued without any erasure or alteration whatsoever")
                        .setFont(serifItalic).setFontSize(12.5f),
                ps.getWidth() / 2, i + 30, 1, TextAlignment.CENTER, VerticalAlignment.BOTTOM, 0);
        doc.close();
        return out.toByteArray();
    }

    private static Paragraph centre(String text, PdfFont font, float size) {
        return new Paragraph(text).setFont(font).setFontSize(size).setTextAlignment(TextAlignment.CENTER).setMargin(0).setMarginTop(2);
    }

    private static Text fillIn(String text, PdfFont font) {
        return new Text(text == null ? "" : text).setFont(font).setFontSize(13).setUnderline(0.8f, -2f);
    }

    private static Paragraph idLine(String label, String value, PdfFont font) {
        return new Paragraph().setMargin(0).setMarginTop(8).add(new Text(label + " : ")).add(fillIn(value, font));
    }

    // ── helpers ──

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> learners(Map<String, Object> c) {
        return (List<Map<String, Object>>) c.get("learners");
    }

    private static String shortName(Map<String, Object> c) {
        return str(c.get("name")).replace(" (JSS)", "");
    }

    private static String teacher(Map<String, Object> c) {
        Object t = c.get("classTeacher");
        return t == null ? "Tr. ________________" : "Tr. " + t;
    }

    private static String fullName(Map<String, Object> l) {
        return (str(l.get("first_name")) + " " + str(l.get("last_name"))).trim();
    }

    private static String sexLetter(Map<String, Object> l) {
        String g = str(l.get("gender")).trim().toUpperCase(Locale.ROOT);
        return g.isEmpty() ? "" : g.substring(0, 1);
    }

    private static long admNo(String s) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return Long.MAX_VALUE; }
    }

    private static Paragraph none(Pdf p, String text) {
        return new Paragraph(text).setFont(p.italic).setFontColor(MUTED).setMargin(0).setMarginTop(2);
    }

    private static String dash(int n) { return n == 0 ? "–" : String.valueOf(n); }
    private static String signed(int n) { return n == 0 ? "–" : (n > 0 ? "+" + n : "-" + (-n)); }
    private static String str(Object o) { return o == null ? "" : o.toString(); }

    private static String date(Object o) {
        if (o instanceof LocalDate d) return d.format(DAY);
        return o == null ? "—" : o.toString();
    }
}
