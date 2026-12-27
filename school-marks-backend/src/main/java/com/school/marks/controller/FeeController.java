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

    /** Printed black book for one class and term */
    @GetMapping("/terms/{year}/{term}/class/{classId}/black-book")
    public org.springframework.http.ResponseEntity<byte[]> blackBook(@PathVariable String year, @PathVariable int term,
                                                                     @PathVariable Long classId) throws Exception {
        check(year, term);
        Integer grade = jdbc.query("SELECT grade_level FROM classes WHERE class_id = ? AND academic_year = ?",
                rs -> rs.next() ? rs.getInt(1) : null, classId, year);
        if (grade == null) throw new IllegalArgumentException("No such class in " + year);
        String name = switch (grade) { case -2 -> "Playgroup"; case -1 -> "PP1"; case 0 -> "PP2"; default -> "Grade " + grade; };
        byte[] pdf = printService.blackBook(year, term, name, FeeService.termMonth(term), fees.classBook(year, term, classId));
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Disposition", "inline; filename=\"Black book " + name + " Term " + term + " " + year + ".pdf\"")
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF).body(pdf);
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
