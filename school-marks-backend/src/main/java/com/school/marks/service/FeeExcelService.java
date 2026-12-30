package com.school.marks.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.openxml4j.opc.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.List;

/**
 * The manager's invoice Excel, both ways.
 *  - Export: one sheet per class, laid out like the school's own file (Times New Roman,
 *    rotated headings, formulas for AMOUNT INVOICE and BALANCE DUE, TOTAL row), with the
 *    logo as a print watermark (Excel's header-picture watermark: shows in print and PDF).
 *  - Import: reads a file in that layout and fills the term's invoice (items only; payments
 *    always come from receipts). Learners are matched to our admission numbers; a preview
 *    shows every match, skip and warning before anything is saved.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeeExcelService {

    private final FeeService fees;
    private final JdbcTemplate jdbc;

    /**
     * Heading in the file → our item. "X:name" is an extra. Any other money column between the name
     * and AMOUNT INVOICE is read as an extra under its own heading (e.g. SWIMMING).
     */
    private static final Map<String, String> HEADINGS = Map.ofEntries(
            Map.entry("REGISTRATION", "REGISTRATION"), Map.entry("TUITION", "TUITION"),
            Map.entry("TRANSPORT", "TRANSPORT"), Map.entry("LUNCH", "LUNCH"),
            Map.entry("SATURDAY CLASSES", "X:Saturday classes"), Map.entry("SATURDAY CLASS", "X:Saturday classes"),
            Map.entry("PROJECT/TRIP", "X:Project / trip"), Map.entry("PROJECT / TRIP", "X:Project / trip"),
            Map.entry("PROJECTS", "X:Project / trip"), Map.entry("PROJECT", "X:Project / trip"),
            Map.entry("TRIP", "X:Project / trip"), Map.entry("UNIFORM", "UNIFORM"), Map.entry("UNIFORMS", "UNIFORM"));
    /** Not money columns, never read as extras */
    private static final Set<String> NOT_EXTRA = Set.of("NO", "NO.", "ADM", "BBF", "B.B.F", "AMOUNT PAID", "PAID", "BALANCE DUE",
            "BALANCE", "OVERPAYMENT", "AMOUNT INVOICE", "AMOUNT INVOICED", "INVOICED", "TOTAL");
    private static final Map<String, String> HEADING_NAME = Map.of(
            "REGISTRATION", "REGISTRATION", "TUITION", "TUITION", "TRANSPORT", "TRANSPORT", "LUNCH", "LUNCH", "UNIFORM", "UNIFORM");

    /** Column heading for a column key: a fixed item, or an extra ("X:Swimming" → SWIMMING). */
    static String heading(String key) {
        return key.startsWith("X:") ? key.substring(2).toUpperCase(Locale.ROOT) : HEADING_NAME.getOrDefault(key, key);
    }

    /** A learner's figures by column key: fixed items, and each extra as "X:Name" (same name, any capitals, added together). */
    @SuppressWarnings("unchecked")
    static Map<String, Long> figures(Map<String, Object> r, Map<String, String> spelling) {
        Map<String, Long> m = new LinkedHashMap<>((Map<String, Long>) r.get("items"));
        for (Map<String, Object> e : (List<Map<String, Object>>) r.getOrDefault("extras", List.of())) {
            String name = e.get("name").toString();
            String key = "X:" + spelling.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> name);
            m.merge(key, (Long) e.get("amount"), Long::sum);
        }
        return m;
    }


    public static String termTitleOf(int term, String year) { return termTitle(term, year); }

    static String termTitle(int term, String year) {
        return (term == 1 ? "1ST" : term == 2 ? "2ND" : "3RD") + " TERM  " + year;
    }

    static String sheetName(int grade) {
        return switch (grade) { case -2 -> "PLAY GROUP"; case -1 -> "PP1"; case 0 -> "PP2"; default -> "GRADE " + grade; };
    }

    // ═══════════════════════ export ═══════════════════════

    @Transactional(readOnly = true)
    public byte[] export(String year, int term) throws Exception { return export(year, term, null); }

    /** As above; onlyClass = just that class's sheet. */
    public byte[] export(String year, int term, Long onlyClass) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Font title = wb.createFont(); title.setFontName("Times New Roman"); title.setFontHeightInPoints((short) 14); title.setBold(true);
            Font body = wb.createFont(); body.setFontName("Times New Roman"); body.setFontHeightInPoints((short) 16);
            Font bold = wb.createFont(); bold.setFontName("Times New Roman"); bold.setFontHeightInPoints((short) 16); bold.setBold(true);
            short money = wb.createDataFormat().getFormat("#,##0");

            CellStyle sTitle = box(wb, title, false); sTitle.setAlignment(HorizontalAlignment.LEFT);
            CellStyle sTerm = box(wb, title, false); sTerm.setAlignment(HorizontalAlignment.CENTER);
            CellStyle sHead = box(wb, title, false); sHead.setAlignment(HorizontalAlignment.CENTER); sHead.setVerticalAlignment(VerticalAlignment.BOTTOM);
            CellStyle sHeadUp = box(wb, title, false); sHeadUp.setRotation((short) 90); sHeadUp.setAlignment(HorizontalAlignment.CENTER); sHeadUp.setVerticalAlignment(VerticalAlignment.BOTTOM);
            CellStyle sText = box(wb, body, false);
            CellStyle sNo = box(wb, body, false); sNo.setAlignment(HorizontalAlignment.CENTER);
            CellStyle sAdm = box(wb, bold, false);
            CellStyle sNum = box(wb, body, false); sNum.setDataFormat(money);
            CellStyle sNumB = box(wb, bold, false); sNumB.setDataFormat(money);

            byte[] watermark = watermark();
            PackagePartName wmPart = null;
            if (watermark != null) {
                wmPart = PackagingURIHelper.createPartName("/xl/media/watermark.png");
                PackagePart img = wb.getPackage().createPart(wmPart, "image/png");
                try (OutputStream o = img.getOutputStream()) { o.write(watermark); }
            }
            Map<String, String> spelling = new HashMap<>();
            List<String> extrasAll = null;   // every sheet lists only the extras its own class uses
            for (Map<String, Object> c : fees.classesOf(year)) {
                Long classId = (Long) c.get("classId");
                if (onlyClass != null && !onlyClass.equals(classId)) continue;
                int grade = (int) c.get("gradeLevel");
                List<Map<String, Object>> rows = fees.invoiceRows(year, term, classId).stream()
                        .filter(r -> (long) r.get("bd") != 0 || (long) r.get("charged") != 0 || (long) r.get("received") != 0
                                || "ACTIVE".equals(r.get("status")))
                        .toList();
                List<String> items = itemsUsed(rows, extrasAll, spelling);
                XSSFSheet sh = wb.createSheet(uniqueName(wb, sheetName(grade)));
                int nItems = items.size();
                int cInv = 4 + nItems, cPaid = cInv + 1, cBal = cInv + 2;

                Row r0 = sh.createRow(0); r0.setHeightInPoints(18.75f);
                cell(r0, 2, sheetName(grade), sTitle);
                cell(r0, 3, termTitle(term, year), sTerm);
                for (int i = 4; i <= cBal; i++) r0.createCell(i).setCellStyle(sTerm);
                sh.addMergedRegion(new CellRangeAddress(0, 0, 3, cBal));

                Row r1 = sh.createRow(1); r1.setHeightInPoints(144);
                cell(r1, 0, "NO", sHead); cell(r1, 1, "ADM", sHead); cell(r1, 2, "PUPIL'S NAME", sHead);
                cell(r1, 3, "BBF", sHeadUp);
                for (int i = 0; i < nItems; i++) cell(r1, 4 + i, heading(items.get(i)), sHeadUp);
                cell(r1, cInv, "AMOUNT INVOICE", sHeadUp); cell(r1, cPaid, "AMOUNT PAID", sHeadUp); cell(r1, cBal, "BALANCE DUE", sHeadUp);

                int rn = 2;
                for (Map<String, Object> r : rows) {
                    Row row = sh.createRow(rn); row.setHeightInPoints(30);
                    cell(row, 0, rn - 1, sNo);
                    cell(row, 1, numOrText(r.get("admissionNumber")), sAdm);
                    String name = r.get("fullName").toString().toUpperCase(Locale.ROOT) + (Boolean.TRUE.equals(r.get("sponsored")) ? " (SPONSORED)" : "");
                    cell(row, 2, name, sText);
                    long bd = (long) r.get("bd");
                    if (bd != 0) cell(row, 3, bd, sNum); else row.createCell(3).setCellStyle(sNum);
                    Map<String, Long> it = figures(r, spelling);
                    for (int i = 0; i < nItems; i++) {
                        Long v = it.get(items.get(i));
                        if (v != null && v != 0) cell(row, 4 + i, v, sNum); else row.createCell(4 + i).setCellStyle(sNum);
                    }
                    int x = rn + 1;
                    Cell inv = row.createCell(cInv); inv.setCellFormula("SUM(" + col(3) + x + ":" + col(cInv - 1) + x + ")"); inv.setCellStyle(sNumB);
                    long paid = (long) r.get("received");
                    if (paid != 0) cell(row, cPaid, paid, sNum); else row.createCell(cPaid).setCellStyle(sNum);
                    Cell bal = row.createCell(cBal); bal.setCellFormula(col(cInv) + x + "-" + col(cPaid) + x); bal.setCellStyle(sNumB);
                    rn++;
                }
                Row tot = sh.createRow(rn); tot.setHeightInPoints(30);
                cell(tot, 0, "TOTAL", sHead); tot.createCell(1).setCellStyle(sHead); tot.createCell(2).setCellStyle(sHead);
                sh.addMergedRegion(new CellRangeAddress(rn, rn, 0, 2));
                for (int i = 3; i <= cBal; i++) {
                    Cell t = tot.createCell(i);
                    if (rn > 2) t.setCellFormula("SUM(" + col(i) + "3:" + col(i) + rn + ")"); else t.setCellValue(0);
                    t.setCellStyle(sNumB);
                }

                sh.setColumnWidth(0, 5 * 256); sh.setColumnWidth(1, 9 * 256); sh.setColumnWidth(2, 50 * 256); sh.setColumnWidth(3, 12 * 256);
                for (int i = 4; i < cInv; i++) sh.setColumnWidth(i, 13 * 256);
                sh.setColumnWidth(cInv, 14 * 256); sh.setColumnWidth(cPaid, 15 * 256); sh.setColumnWidth(cBal, 15 * 256);
                PrintSetup ps = sh.getPrintSetup();
                ps.setLandscape(true); ps.setPaperSize(PrintSetup.A4_PAPERSIZE); ps.setFitWidth((short) 1);
                // Up to 30 learners: the whole class on one page. More: two pages split in the middle,
                // so the TOTAL row always prints together with half the class, never alone.
                int learners = rn - 2;
                if (learners <= 30) ps.setFitHeight((short) 1);
                else { ps.setFitHeight((short) 2); sh.setRowBreak(1 + (learners + 1) / 2); }
                sh.setFitToPage(true);
                sh.setMargin(Sheet.LeftMargin, 0.28); sh.setMargin(Sheet.RightMargin, 0.28);
                sh.setMargin(Sheet.TopMargin, 0.33); sh.setMargin(Sheet.BottomMargin, 0.33);
                sh.setRepeatingRows(new CellRangeAddress(1, 1, 0, cBal));
                if (wmPart != null) addWatermark(wb, sh, wmPart);
            }
            if (wb.getNumberOfSheets() == 0) wb.createSheet("NO CLASSES");
            wb.setForceFormulaRecalculation(true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** The same sheets as the Excel export, ready for the PDF: per class its headings and each learner's figures. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> sheets(String year, int term, Long onlyClass) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, String> spelling = new HashMap<>();
        List<String> extrasAll = null;   // every sheet lists only the extras its own class uses
        for (Map<String, Object> c : fees.classesOf(year)) {
            Long classId = (Long) c.get("classId");
            if (onlyClass != null && !onlyClass.equals(classId)) continue;
            int grade = (int) c.get("gradeLevel");
            List<Map<String, Object>> rows = fees.invoiceRows(year, term, classId).stream()
                    .filter(r -> (long) r.get("bd") != 0 || (long) r.get("charged") != 0 || (long) r.get("received") != 0
                            || "ACTIVE".equals(r.get("status")))
                    .toList();
            List<String> items = itemsUsed(rows, extrasAll, spelling);
            List<Map<String, Object>> lines = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                Map<String, Long> it = figures(r, spelling);
                long[] v = new long[items.size() + 4];
                v[0] = (long) r.get("bd");
                for (int i = 0; i < items.size(); i++) v[1 + i] = it.getOrDefault(items.get(i), 0L);
                long inv = v[0] + (long) r.get("charged"), paid = (long) r.get("received");
                v[items.size() + 1] = inv; v[items.size() + 2] = paid; v[items.size() + 3] = inv - paid;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("adm", r.get("admissionNumber"));
                m.put("name", r.get("fullName").toString().toUpperCase(Locale.ROOT) + (Boolean.TRUE.equals(r.get("sponsored")) ? " (SPONSORED)" : ""));
                m.put("values", v);
                lines.add(m);
            }
            Map<String, Object> sh = new LinkedHashMap<>();
            sh.put("sheet", sheetName(grade));
            sh.put("headings", items.stream().map(FeeExcelService::heading).toList());
            sh.put("rows", lines);
            out.add(sh);
        }
        return out;
    }

    /**
     * Columns, in the school's order: Registration, Tuition, Transport, Lunch, then the extras, then Uniform.
     * Extras: only the ones this class uses (most used first), on single-class and whole-school exports alike.
     */
    private static List<String> itemsUsed(List<Map<String, Object>> rows, List<String> extrasAll, Map<String, String> spelling) {
        LinkedHashMap<String, Long> used = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) figures(r, spelling).forEach((k, v) -> { if (v != null && v != 0) used.merge(k, 1L, Long::sum); });
        List<String> extras = extrasAll != null ? extrasAll
                : used.entrySet().stream().filter(e -> e.getKey().startsWith("X:"))
                    .sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).map(Map.Entry::getKey).toList();
        List<String> out = new ArrayList<>(List.of("REGISTRATION", "TUITION", "TRANSPORT", "LUNCH"));
        out.addAll(extras);
        out.add("UNIFORM");
        return out;
    }

    private static CellStyle box(XSSFWorkbook wb, Font f, boolean wrap) {
        CellStyle s = wb.createCellStyle();
        s.setFont(f);
        s.setBorderTop(BorderStyle.THIN); s.setBorderBottom(BorderStyle.THIN);
        s.setBorderLeft(BorderStyle.THIN); s.setBorderRight(BorderStyle.THIN);
        s.setVerticalAlignment(VerticalAlignment.CENTER);
        s.setWrapText(wrap);
        return s;
    }

    private static void cell(Row r, int c, Object v, CellStyle s) {
        Cell x = r.createCell(c);
        if (v instanceof Number n) x.setCellValue(n.doubleValue()); else x.setCellValue(v == null ? "" : v.toString());
        x.setCellStyle(s);
    }

    private static Object numOrText(Object adm) {
        String a = adm == null ? "" : adm.toString().trim();
        return a.matches("\\d{1,9}") ? (Object) Long.parseLong(a) : a;
    }

    private static String col(int i) { return org.apache.poi.ss.util.CellReference.convertNumToColString(i); }

    private static String uniqueName(XSSFWorkbook wb, String name) {
        String n = name; int k = 2;
        while (wb.getSheet(n) != null) n = name + " (" + k++ + ")";
        return n;
    }

    /** The school logo, widened 10% so it doesn't look thin, faded to a watermark. */
    static byte[] watermark() {
        try (InputStream in = FeeExcelService.class.getResourceAsStream("/static/office_logo.png")) {
            if (in == null) return null;
            BufferedImage big = ImageIO.read(in);
            int w = 480, h = Math.round(480f * big.getHeight() / big.getWidth());
            BufferedImage src = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g0 = src.createGraphics();
            g0.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g0.drawImage(big, 0, 0, w, h, null);
            g0.dispose();
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.10f));
            g.drawImage(src, 0, 0, null);
            g.dispose();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            ImageIO.write(out, "png", bo);
            return bo.toByteArray();
        } catch (Exception e) {
            log.warn("Watermark could not be made", e);
            return null;
        }
    }

    /**
     * Excel's own watermark: a picture in the page header (Insert › Header & Footer › Picture).
     * It sits behind the cells, shows in Page Layout view, print and PDF, and never gets in the way of typing.
     */
    private static void addWatermark(XSSFWorkbook wb, XSSFSheet sh, PackagePartName imgName) throws Exception {
        OPCPackage pkg = wb.getPackage();
        int idx = wb.getSheetIndex(sh) + 1;

        PackagePartName vmlName = PackagingURIHelper.createPartName("/xl/drawings/vmlDrawingHF" + idx + ".vml");
        PackagePart vml = pkg.createPart(vmlName, "application/vnd.openxmlformats-officedocument.vmlDrawing");
        PackageRelationship toImg = vml.addRelationship(imgName, TargetMode.INTERNAL,
                "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image");
        // Page is landscape A4 (~842 × 595 pt); the picture is about half the page wide and pushed down to the middle
        String xml = """
            <xml xmlns:v="urn:schemas-microsoft-com:vml" xmlns:o="urn:schemas-microsoft-com:office:office" xmlns:x="urn:schemas-microsoft-com:office:excel">
             <o:shapelayout v:ext="edit"><o:idmap v:ext="edit" data="%d"/></o:shapelayout>
             <v:shapetype id="_x0000_t75" coordsize="21600,21600" o:spt="75" o:preferrelative="t" path="m@4@5l@4@11@9@11@9@5xe" filled="f" stroked="f">
              <v:stroke joinstyle="miter"/>
              <v:formulas><v:f eqn="if lineDrawn pixelLineWidth 0"/><v:f eqn="sum @0 1 0"/><v:f eqn="sum 0 0 @1"/><v:f eqn="prod @2 1 2"/>
               <v:f eqn="prod @3 21600 pixelWidth"/><v:f eqn="prod @3 21600 pixelHeight"/><v:f eqn="sum @0 0 1"/><v:f eqn="prod @6 1 2"/>
               <v:f eqn="prod @7 21600 pixelWidth"/><v:f eqn="sum @8 21600 0"/><v:f eqn="prod @7 21600 pixelHeight"/><v:f eqn="sum @10 21600 0"/></v:formulas>
              <v:path o:extrusionok="f" gradientshapeok="t" o:connecttype="rect"/><o:lock v:ext="edit" aspectratio="t"/>
             </v:shapetype>
             <v:shape id="CH" o:spid="_x0000_s%d" type="#_x0000_t75" style="position:absolute;margin-left:0;margin-top:0;width:420pt;height:%dpt;z-index:1">
              <v:imagedata o:relid="%s" o:title="watermark"/><o:lock v:ext="edit" rotation="t"/>
             </v:shape>
            </xml>""".formatted(idx, 1024 + idx * 10, Math.round(420.0 * 0.83), toImg.getId());
        try (OutputStream o = vml.getOutputStream()) { o.write(xml.getBytes(StandardCharsets.UTF_8)); }

        PackageRelationship toVml = sh.getPackagePart().addRelationship(vmlName, TargetMode.INTERNAL,
                "http://schemas.openxmlformats.org/officeDocument/2006/relationships/vmlDrawing");
        sh.getCTWorksheet().addNewLegacyDrawingHF().setId(toVml.getId());
        // Blank lines push the picture from the header down towards the middle of the page
        sh.getHeader().setCenter("\n\n\n\n\n\n&G");
        sh.setMargin(Sheet.HeaderMargin, 0.3);
    }

    // ═══════════════════════ import ═══════════════════════

    /** One learner row found in the file */
    private record Line(String sheet, int row, String adm, String name, Map<String, Long> items,
                        Long bbf, Long invoiced, Long paid, Long balance) {}

    /**
     * Reads the file and, with apply = false, only reports what would happen. With apply = true the
     * term's invoice for every matched learner is replaced by the file's items, and the file's own
     * figures are kept for checking against the receipts.
     */
    @Transactional
    public Map<String, Object> importFile(String year, int term, byte[] file, boolean apply, Map<String, Long> chosenByUser) throws Exception {
        Map<String, Long> manual = chosenByUser == null ? Map.of() : chosenByUser;
        if (fees.isClosed(year, term)) throw new IllegalArgumentException("Term " + term + " " + year + " is closed — its invoice can't change");
        List<Line> lines = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            FormulaEvaluator ev = wb.getCreationHelper().createFormulaEvaluator();
            for (Sheet sh : wb) readSheet(sh, ev, lines, skipped);
        } catch (org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException | org.apache.poi.EmptyFileException e) {
            throw new IllegalArgumentException("That isn't an Excel (.xlsx) file");
        }
        if (lines.isEmpty()) throw new IllegalArgumentException("No learner rows found — the file needs ADM and PUPIL'S NAME headings like the school's invoice");

        // Our learners
        Map<String, Map<String, Object>> byAdm = new HashMap<>();
        List<Map<String, Object>> all = jdbc.queryForList("SELECT student_id, admission_number, first_name, last_name, status FROM students");
        for (Map<String, Object> s : all) byAdm.put(s.get("admission_number").toString().trim(), s);

        List<Map<String, Object>> matched = new ArrayList<>(), unmatched = new ArrayList<>(), warnings = new ArrayList<>();
        Map<Long, Line> chosen = new LinkedHashMap<>();
        // Pass 1: rows you matched yourself, then admission number + name. Pass 2: the rest by name alone,
        // never taking a learner already matched in pass 1.
        Map<Line, Map<String, Object>> firstPass = new HashMap<>();
        Set<Long> taken = new HashSet<>();
        for (Line l : lines) {
            String where = l.sheet() + " row " + l.row();
            Map<String, Object> s = byAdm.get(l.adm());
            if (manual.containsKey(where)) {
                Long pick = manual.get(where);
                if (pick == null || pick == 0) continue;
                s = all.stream().filter(x -> ((Number) x.get("student_id")).longValue() == pick).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("The learner chosen for " + where + " no longer exists"));
            } else if (s == null || !nameFits(l.name(), name(s))) continue;
            firstPass.put(l, s);
            taken.add(((Number) s.get("student_id")).longValue());
        }
        for (Line l : lines) {
            String where = l.sheet() + " row " + l.row();
            Map<String, Object> s = firstPass.get(l);
            String how = manual.containsKey(where) ? "chosen by you" : "admission number and name";
            if (manual.containsKey(where) && (manual.get(where) == null || manual.get(where) == 0)) {
                skipped.add(where + ": " + l.name() + " — skipped by you");
                continue;
            }
            if (s == null) {
                // Name alone: the words must match exactly (no spelling allowance) and point to one free learner
                List<Map<String, Object>> c = all.stream()
                        .filter(x -> !taken.contains(((Number) x.get("student_id")).longValue()) && exactWords(l.name(), name(x)) >= 2).toList();
                if (c.size() == 1) {
                    s = c.get(0);
                    taken.add(((Number) s.get("student_id")).longValue());
                    how = "name only — check: file has adm " + l.adm() + ", ours is " + s.get("admission_number");
                }
            }
            long itemSum = l.items().values().stream().mapToLong(Long::longValue).sum();
            if (s == null) {
                unmatched.add(Map.of("where", where, "adm", l.adm(), "name", l.name(), "invoiced", nz(l.invoiced())));
                continue;
            }
            Long sid = ((Number) s.get("student_id")).longValue();
            if (chosen.containsKey(sid)) {
                warnings.add(Map.of("where", where, "text", l.name() + " appears twice in the file — only the first row is used"));
                continue;
            }
            if (l.invoiced() != null && nz(l.bbf()) + itemSum != l.invoiced()) {
                if (itemSum == 0)
                    warnings.add(Map.of("where", where, "text", l.name() + ": invoiced " + fmt(l.invoiced()) + " with no items"
                            + (nz(l.bbf()) != 0 ? " (BBF " + fmt(nz(l.bbf())) + ")" : "") + " — nothing is charged; ask the manager what it was for"));
                else
                    warnings.add(Map.of("where", where, "text", l.name() + ": the file says invoiced " + fmt(l.invoiced()) + " but BBF + items = "
                            + fmt(nz(l.bbf()) + itemSum) + " — the items are used"));
            }
            chosen.put(sid, l);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", sid);
            m.put("ours", s.get("admission_number") + " " + name(s));
            m.put("file", l.adm() + " " + l.name());
            m.put("how", how);
            m.put("charged", itemSum);
            m.put("sponsored", l.name().toUpperCase(Locale.ROOT).contains("SPONSOR"));
            matched.add(m);
        }

        long totalItems = chosen.values().stream().mapToLong(l -> l.items().values().stream().mapToLong(Long::longValue).sum()).sum();
        long existing = jdbc.queryForObject("SELECT count(DISTINCT student_id) FROM fee_charges WHERE academic_year = ? AND term = ?", Long.class, year, term);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rowsRead", lines.size());
        out.put("matched", matched);
        out.put("unmatched", unmatched);
        out.put("skipped", skipped);
        out.put("warnings", warnings);
        out.put("totalCharged", totalItems);
        out.put("learnersAlreadyInvoiced", existing);
        out.put("applied", false);

        if (apply) {
            String src = "Imported Excel T" + term + " " + year;
            for (Map.Entry<Long, Line> e : chosen.entrySet()) {
                long sid = e.getKey(); Line l = e.getValue();
                jdbc.update("DELETE FROM fee_charges WHERE student_id = ? AND academic_year = ? AND term = ?", sid, year, term);
                for (Map.Entry<String, Long> it : l.items().entrySet())
                    if (it.getValue() != 0) {
                        boolean extra = it.getKey().startsWith("X:");
                        jdbc.update("INSERT INTO fee_charges (student_id, academic_year, term, item, label, amount, source, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, now())",
                                sid, year, term, extra ? "EXTRA" : it.getKey(), extra ? it.getKey().substring(2) : "", it.getValue(), src);
                    }
                jdbc.update("DELETE FROM fee_excel_figures WHERE student_id = ? AND academic_year = ? AND term = ?", sid, year, term);
                jdbc.update("INSERT INTO fee_excel_figures (student_id, academic_year, term, bbf, invoiced, paid, balance, excel_ref) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                        sid, year, term, l.bbf(), l.invoiced(), l.paid(), l.balance(),
                        ("T" + term + " " + year + " · " + l.sheet() + " row " + l.row() + " · " + l.name() + " (" + l.adm() + ")"));
                // The first term the books keep: the file's BBF is the opening balance
                boolean earlier = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM fee_charges WHERE student_id = ? AND (CAST(academic_year AS int) * 10 + term) < ?)
                            OR EXISTS (SELECT 1 FROM fee_opening_balances WHERE student_id = ? AND (CAST(academic_year AS int) * 10 + term) < ?)""",
                        Boolean.class, sid, Integer.parseInt(year) * 10 + term, sid, Integer.parseInt(year) * 10 + term));
                if (!earlier && l.bbf() != null && l.bbf() != 0) {
                    jdbc.update("DELETE FROM fee_opening_balances WHERE student_id = ? AND academic_year = ? AND term = ?", sid, year, term);
                    jdbc.update("INSERT INTO fee_opening_balances (student_id, academic_year, term, amount, source) VALUES (?, ?, ?, ?, ?)",
                            sid, year, term, l.bbf(), "BBF on " + src);
                }
                if (l.name().toUpperCase(Locale.ROOT).contains("SPONSOR")) jdbc.update("UPDATE students SET sponsored = true WHERE student_id = ?", sid);
            }
            fees.logImport(year, term, chosen.size(), totalItems);
            out.put("applied", true);
        }
        return out;
    }

    private void readSheet(Sheet sh, FormulaEvaluator ev, List<Line> lines, List<String> skipped) {
        int head = -1;
        Map<Integer, String> cols = new HashMap<>();
        Integer cAdm = null, cName = null, cBbf = null, cInv = null, cPaid = null, cBal = null, cOver = null;
        for (int r = 0; r <= Math.min(sh.getLastRowNum(), 10) && head < 0; r++) {
            Row row = sh.getRow(r);
            if (row == null) continue;
            for (Cell c : row) {
                String t = text(c, ev).toUpperCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
                if (t.equals("ADM") || t.startsWith("ADM ")) cAdm = c.getColumnIndex();
                if (t.contains("NAME")) cName = c.getColumnIndex();
            }
            if (cAdm != null && cName != null) {
                head = r;
                Map<Integer, String> unknown = new HashMap<>();
                for (Cell c : row) {
                    String t = text(c, ev).toUpperCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
                    int i = c.getColumnIndex();
                    if (!t.isEmpty() && !HEADINGS.containsKey(t) && !NOT_EXTRA.contains(t) && !t.contains("NAME")
                            && !t.startsWith("B.B.F") && !t.startsWith("BAL B/F") && !t.startsWith("AMOUNT") && !t.startsWith("BALANCE")
                            && !t.startsWith("OVERPAYMENT") && !t.startsWith("ADM")) unknown.put(i, t);
                    if (HEADINGS.containsKey(t)) cols.put(i, HEADINGS.get(t));
                    else if (t.equals("BBF") || t.startsWith("B.B.F") || t.startsWith("BAL B/F")) cBbf = i;
                    else if (t.startsWith("AMOUNT INVOICE") || t.equals("INVOICED")) cInv = i;
                    else if (t.startsWith("AMOUNT PAID") || t.equals("PAID")) cPaid = i;
                    else if (t.startsWith("BALANCE")) cBal = i;
                    else if (t.startsWith("OVERPAYMENT")) cOver = i;
                }
                // Any other heading between the name and AMOUNT INVOICE is an extra (SWIMMING, MUSIC, ...)
                int from = Math.max(cName, cBbf == null ? cName : cBbf);
                Integer to = cInv;
                for (Map.Entry<Integer, String> u : unknown.entrySet())
                    if (u.getKey() > from && (to == null || u.getKey() < to)) cols.put(u.getKey(), "X:" + FeeService.tidyExtraName(u.getValue()));
            } else { cAdm = null; cName = null; }
        }
        if (head < 0) { skipped.add("Sheet " + sh.getSheetName() + ": no ADM / PUPIL'S NAME headings — skipped"); return; }
        for (int r = head + 1; r <= sh.getLastRowNum(); r++) {
            Row row = sh.getRow(r);
            if (row == null) continue;
            String adm = text(row.getCell(cAdm), ev).replaceAll("\\.0$", "").trim();
            String name = text(row.getCell(cName), ev).replaceAll("\\s+", " ").trim();
            if (name.toUpperCase(Locale.ROOT).startsWith("TOTAL") || adm.toUpperCase(Locale.ROOT).startsWith("TOTAL")) continue;
            if (adm.isEmpty() && name.isEmpty()) continue;
            if (name.isEmpty()) { skipped.add(sh.getSheetName() + " row " + (r + 1) + ": adm " + adm + " has no name — skipped"); continue; }
            if (!adm.matches("\\d{1,9}")) { skipped.add(sh.getSheetName() + " row " + (r + 1) + ": " + name + " has no admission number — skipped"); continue; }
            Map<String, Long> items = new LinkedHashMap<>();
            for (Map.Entry<Integer, String> e : cols.entrySet()) {
                Long v = number(row.getCell(e.getKey()), ev);
                if (v != null && v != 0) items.merge(e.getValue(), v, Long::sum);
            }
            Long bal = number(cBal == null ? null : row.getCell(cBal), ev);
            Long over = number(cOver == null ? null : row.getCell(cOver), ev);
            if (bal != null && over != null) bal = bal - over;
            lines.add(new Line(sh.getSheetName().trim(), r + 1, adm, name, items,
                    number(cBbf == null ? null : row.getCell(cBbf), ev), number(cInv == null ? null : row.getCell(cInv), ev),
                    number(cPaid == null ? null : row.getCell(cPaid), ev), bal));
        }
    }

    private static String text(Cell c, FormulaEvaluator ev) {
        if (c == null) return "";
        try {
            CellValue v = ev.evaluate(c);
            if (v == null) return "";
            return switch (v.getCellType()) {
                case NUMERIC -> { double d = v.getNumberValue(); yield d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d); }
                case STRING -> v.getStringValue();
                case BOOLEAN -> String.valueOf(v.getBooleanValue());
                default -> "";
            };
        } catch (Exception e) { return c.toString(); }
    }

    private static Long number(Cell c, FormulaEvaluator ev) {
        String t = text(c, ev).replace(",", "").trim();
        if (t.isEmpty() || t.equals("-")) return null;
        try { return Math.round(Double.parseDouble(t)); } catch (Exception e) { return null; }
    }

    private static String name(Map<String, Object> s) { return s.get("first_name") + " " + s.get("last_name"); }

    private static Set<String> words(String s) {
        Set<String> w = new HashSet<>(Arrays.asList(s.toUpperCase(Locale.ROOT).replaceAll("\\(.*?\\)", " ").replaceAll("[^A-Z ]", " ").trim().split("\\s+")));
        w.remove("");
        return w;
    }

    private static int exactWords(String a, String b) { Set<String> x = words(a); x.retainAll(words(b)); return x.size(); }

    /** Words in common, allowing small spelling differences (MYLEENE/MYLEEN, MYLAH/MYLA). */
    private static int sharedWords(String a, String b) {
        int n = 0;
        Set<String> wb = words(b);
        for (String x : words(a)) for (String y : wb) if (similar(x, y)) { n++; break; }
        return n;
    }

    private static boolean similar(String x, String y) {
        if (x.equals(y)) return true;
        if (Math.min(x.length(), y.length()) < 4) return false;
        if (x.startsWith(y) || y.startsWith(x)) return true;
        return Math.abs(x.length() - y.length()) <= 1 && distance(x, y) <= 1;
    }

    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    /** Same learner if at least one word of the name is shared (spellings differ a lot between files). */
    private static boolean nameFits(String file, String ours) { return sharedWords(file, ours) >= 1; }

    private static long nz(Long v) { return v == null ? 0 : v; }
    private static String fmt(long v) { return String.format("%,d", v); }
}
