package com.school.marks.controller;

import com.school.marks.model.FeeReceipt;
import com.school.marks.service.FeeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Fees (black book): secretary and superadmin only. */
@RestController
@RequestMapping("/api/fees")
@RequiredArgsConstructor
public class FeeController {

    private final FeeService fees;
    private final com.school.marks.service.OfficePrintService printService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final com.school.marks.service.FeeExcelService excel;

    private static org.springframework.http.ResponseEntity<byte[]> file(byte[] b, String name, String type) {
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition", (type.contains("pdf") ? "inline" : "attachment") + "; filename=\"" + name + "\"")
                .contentType(org.springframework.http.MediaType.parseMediaType(type)).body(b);
    }

    private String className(Long classId, String year) {
        Integer grade = jdbc.query("SELECT grade_level FROM classes WHERE class_id = ? AND academic_year = ?",
                rs -> rs.next() ? rs.getInt(1) : null, classId, year);
        if (grade == null) throw new IllegalArgumentException("No such class in " + year);
        return switch (grade) { case -2 -> "Playgroup"; case -1 -> "PP1"; case 0 -> "PP2"; default -> "Grade " + grade; };
    }

    // ── years and classes ──

    @GetMapping("/years")
    public List<String> years() { return fees.years(); }

    @GetMapping("/years/{year}/classes")
    public List<Map<String, Object>> classes(@PathVariable String year) {
        check(year, 1);
        return fees.classesOf(year);
    }

    /** Whole-year black book for one class (Terms 1–3) */
    @GetMapping("/years/{year}/class/{classId}/black-book")
    public org.springframework.http.ResponseEntity<byte[]> blackBook(@PathVariable String year, @PathVariable Long classId) throws Exception {
        check(year, 1);
        String name = className(classId, year);
        return file(printService.yearBlackBook(year, name, fees.yearBook(year, classId)),
                "Black book " + name + " " + year + ".pdf", "application/pdf");
    }

    // ── invoices ──

    @GetMapping("/terms/{year}/{term}/class/{classId}/invoice")
    public List<Map<String, Object>> invoice(@PathVariable String year, @PathVariable int term, @PathVariable Long classId) {
        check(year, term);
        className(classId, year);
        return fees.invoiceRows(year, term, classId);
    }

    @PutMapping("/charges")
    public Map<String, Object> setCharge(@RequestBody Map<String, Object> body) { return fees.setCharge(body); }

    /** Replaces one learner's extras for a term. Body: {academicYear, term, extras: [{name, amount}]} */
    @PutMapping("/students/{id}/extras")
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> setExtras(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        String year = String.valueOf(body.get("academicYear"));
        int term;
        try { term = Integer.parseInt(String.valueOf(body.get("term"))); } catch (Exception e) { throw new IllegalArgumentException("Term must be 1, 2 or 3"); }
        Object list = body.get("extras");
        return fees.setExtras(id, year, term, list instanceof List<?> l ? (List<Map<String, Object>>) l : List.of());
    }

    @GetMapping("/terms/{year}/{term}/extra-names")
    public List<String> extraNames(@PathVariable String year, @PathVariable int term) {
        check(year, term);
        return fees.extraNames(year, term);
    }

    @PostMapping("/terms/{year}/{term}/class/{classId}/copy-previous")
    public Map<String, Object> copyPrevious(@PathVariable String year, @PathVariable int term, @PathVariable Long classId) {
        check(year, term);
        className(classId, year);
        return Map.of("items", fees.copyPrevious(year, term, classId));
    }

    @PostMapping("/terms/{year}/{term}/class/{classId}/set-item")
    public Map<String, Object> setItem(@PathVariable String year, @PathVariable int term, @PathVariable Long classId,
                                       @RequestBody Map<String, Object> body) {
        check(year, term);
        className(classId, year);
        long amount;
        try { amount = Math.round(Double.parseDouble(String.valueOf(body.get("amount")).replace(",", ""))); }
        catch (Exception e) { throw new IllegalArgumentException("Enter the amount in shillings"); }
        return Map.of("learners", fees.setItemForClass(year, term, classId, String.valueOf(body.get("item")), amount));
    }

    @PutMapping("/students/{studentId}/sponsored")
    public Map<String, Object> sponsored(@PathVariable Long studentId, @RequestBody Map<String, Object> body) {
        boolean on = Boolean.TRUE.equals(body.get("sponsored"));
        fees.setSponsored(studentId, on);
        return Map.of("studentId", studentId, "sponsored", on);
    }

    /** Invoice & payments, like the manager's Excel: whole school, or one class with classId */
    @GetMapping("/terms/{year}/{term}/invoice.pdf")
    public org.springframework.http.ResponseEntity<byte[]> invoicePdf(@PathVariable String year, @PathVariable int term,
                                                                      @RequestParam(required = false) Long classId) throws Exception {
        check(year, term);
        String label = classId == null ? "whole school" : className(classId, year);
        return file(printService.invoicePdf(com.school.marks.service.FeeExcelService.termTitleOf(term, year), excel.sheets(year, term, classId)),
                "Invoice Term " + term + " " + year + " " + label + ".pdf", "application/pdf");
    }

    // ── printed invoices (one page per learner) ──

    @GetMapping("/terms/{year}/{term}/print-invoices")
    public List<Map<String, Object>> printList(@PathVariable String year, @PathVariable int term,
                                               @RequestParam(required = false) Long classId) {
        check(year, term);
        if (classId != null) className(classId, year);
        return fees.printRows(year, term, classId);
    }

    /**
     * Prints learners' invoices. Body: date (yyyy-MM-dd, used only for invoices printed for the first time),
     * studentIds (the ticked learners; empty = the whole class, or whole school when classId is empty).
     */
    @PostMapping("/terms/{year}/{term}/print-invoices.pdf")
    public org.springframework.http.ResponseEntity<byte[]> printInvoices(@PathVariable String year, @PathVariable int term,
                                                                         @RequestBody Map<String, Object> body) throws Exception {
        check(year, term);
        Long classId = body.get("classId") == null || body.get("classId").toString().isBlank() ? null : Long.valueOf(body.get("classId").toString());
        String label = classId == null ? "whole school" : className(classId, year);
        java.time.LocalDate date = null;
        if (body.get("date") != null && !body.get("date").toString().isBlank()) {
            try { date = java.time.LocalDate.parse(body.get("date").toString()); }
            catch (Exception e) { throw new IllegalArgumentException("The invoice date could not be read"); }
        }
        List<Long> ids = new java.util.ArrayList<>();
        if (body.get("studentIds") instanceof List<?> l) for (Object o : l) ids.add(Long.valueOf(o.toString()));
        List<Map<String, Object>> rows = fees.issueInvoices(year, term, classId, ids, date);
        String name = rows.size() == 1 ? "Invoice " + rows.get(0).get("admissionNumber") + " " + rows.get(0).get("fullName")
                : "Invoices " + label;
        return file(printService.learnerInvoices(year, term, rows), name + " Term " + term + " " + year + ".pdf", "application/pdf");
    }

    @GetMapping("/terms/{year}/{term}/invoice.xlsx")
    public org.springframework.http.ResponseEntity<byte[]> invoiceXlsx(@PathVariable String year, @PathVariable int term,
                                                                       @RequestParam(required = false) Long classId) throws Exception {
        check(year, term);
        String label = classId == null ? "" : " " + className(classId, year).toUpperCase(java.util.Locale.ENGLISH);
        return file(excel.export(year, term, classId), "INVOICE TERM " + term + " " + year + label + ".xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    /** Import an invoice Excel. apply=false only shows what would happen. */
    @PostMapping(value = "/terms/{year}/{term}/import", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> importInvoice(@PathVariable String year, @PathVariable int term,
                                             @RequestParam("file") org.springframework.web.multipart.MultipartFile upload,
                                             @RequestParam(defaultValue = "false") boolean apply,
                                             @RequestParam(required = false) String matches) throws Exception {
        check(year, term);
        if (upload == null || upload.isEmpty()) throw new IllegalArgumentException("Choose the Excel file");
        if (upload.getSize() > 5 * 1024 * 1024) throw new IllegalArgumentException("The file is over 5 MB");
        String n = upload.getOriginalFilename() == null ? "" : upload.getOriginalFilename().toLowerCase();
        if (!n.endsWith(".xlsx")) throw new IllegalArgumentException("Choose an Excel .xlsx file (Save As → Excel Workbook if it is .xls)");
        Map<String, Long> chosen = new java.util.HashMap<>();
        if (matches != null && !matches.isBlank()) {
            try {
                com.fasterxml.jackson.databind.JsonNode m = new com.fasterxml.jackson.databind.ObjectMapper().readTree(matches);
                m.fields().forEachRemaining(e -> chosen.put(e.getKey(), e.getValue().isNull() ? 0L : e.getValue().asLong()));
            } catch (Exception e) { throw new IllegalArgumentException("The chosen matches could not be read"); }
        }
        return excel.importFile(year, term, upload.getBytes(), apply, chosen);
    }

    @GetMapping("/terms/{year}/{term}")
    public Map<String, Object> summary(@PathVariable String year, @PathVariable int term) {
        check(year, term);
        return fees.termSummary(year, term);
    }

    @GetMapping("/terms/{year}/{term}/learners")
    public List<Map<String, Object>> learners(@PathVariable String year, @PathVariable int term,
                                              @RequestParam(required = false) Long classId) {
        check(year, term);
        return fees.termRows(year, term, classId);
    }

    @GetMapping("/students/{studentId}")
    public Map<String, Object> book(@PathVariable Long studentId) {
        return fees.learnerBook(studentId);
    }

    @GetMapping("/students/{studentId}/receipts")
    public List<Map<String, Object>> receipts(@PathVariable Long studentId, @RequestParam String year, @RequestParam int term) {
        check(year, term);
        return fees.receiptsFor(studentId, year, term);
    }

    @PostMapping("/receipts")
    public Map<String, Object> add(@RequestBody Map<String, Object> body) {
        FeeReceipt r = fees.addReceipt(body);
        return Map.of("receiptId", r.getReceiptId(), "receiptNo", r.getReceiptNo());
    }

    @PutMapping("/receipts/{receiptId}")
    public Map<String, Object> update(@PathVariable Long receiptId, @RequestBody Map<String, Object> body) {
        FeeReceipt r = fees.updateReceipt(receiptId, body);
        return Map.of("receiptId", r.getReceiptId(), "receiptNo", r.getReceiptNo());
    }

    @DeleteMapping("/receipts/{receiptId}")
    public Map<String, Object> delete(@PathVariable Long receiptId) {
        fees.deleteReceipt(receiptId);
        return Map.of("deleted", true);
    }

    private static void check(String year, int term) {
        if (year == null || !year.matches("\\d{4}")) throw new IllegalArgumentException("School year must look like 2026");
        if (term < 1 || term > 3) throw new IllegalArgumentException("Term must be 1, 2 or 3");
    }
}
