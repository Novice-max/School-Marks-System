package com.school.marks.service;

import com.school.marks.model.FeeReceipt;
import com.school.marks.model.Student;
import com.school.marks.repository.FeeReceiptRepository;
import com.school.marks.repository.FeeTermStatusRepository;
import com.school.marks.repository.StudentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * The black book. For every learner and term:
 *   b/d  = opening balance (Term 1 2026) + all earlier charges − all earlier receipts
 *   c/d  = b/d + charges this term − receipts this term
 * Positive = owed to the school, negative = credit (overpayment carried forward).
 * Nothing is stored except the opening balances, the charges and the receipts, so the
 * figures always add up.
 */
@Service
@RequiredArgsConstructor
public class FeeService {

    private final JdbcTemplate jdbc;
    private final FeeReceiptRepository receiptRepository;
    private final FeeTermStatusRepository termStatusRepository;
    private final StudentRepository studentRepository;
    private final AuditService audit;

    /** Order key for (year, term), e.g. 2026·1 → 20261 */
    private static int key(String year, int term) { return Integer.parseInt(year) * 10 + term; }

    private static final String PERIOD = "(CAST(%s.academic_year AS int) * 10 + %s.term)";

    /**
     * One row per learner for a term: b/d, charges, receipts, c/d and the Excel's figures.
     * classId null = whole school. Learners are grouped by their class in that school year.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> termRows(String year, int term, Long classId) {
        int k = key(year, term);
        String sql = """
            WITH learners AS (
                SELECT s.student_id, s.admission_number, s.first_name, s.last_name, s.status,
                       e.class_id, c.grade_level
                FROM students s
                LEFT JOIN student_enrollments e ON e.student_id = s.student_id AND e.academic_year = ?
                LEFT JOIN classes c ON c.class_id = e.class_id
                WHERE e.enrollment_id IS NOT NULL
                   OR EXISTS (SELECT 1 FROM fee_charges x WHERE x.student_id = s.student_id AND x.academic_year = ? AND x.term = ?)
                   OR EXISTS (SELECT 1 FROM fee_receipts x WHERE x.student_id = s.student_id AND x.academic_year = ? AND x.term = ?)
            )
            SELECT l.*,
              COALESCE((SELECT sum(o.amount) FROM fee_opening_balances o WHERE o.student_id = l.student_id AND %s <= ?), 0)
            + COALESCE((SELECT sum(x.amount) FROM fee_charges x WHERE x.student_id = l.student_id AND %s < ?), 0)
            - COALESCE((SELECT sum(r.amount) FROM fee_receipts r WHERE r.student_id = l.student_id AND NOT r.cancelled AND %s < ?), 0) AS bd,
              COALESCE((SELECT sum(x.amount) FROM fee_charges x WHERE x.student_id = l.student_id AND x.academic_year = ? AND x.term = ?), 0) AS charged,
              COALESCE((SELECT sum(r.amount) FROM fee_receipts r WHERE r.student_id = l.student_id AND NOT r.cancelled AND r.academic_year = ? AND r.term = ?), 0) AS received,
              (SELECT count(*) FROM fee_receipts r WHERE r.student_id = l.student_id AND NOT r.cancelled AND r.academic_year = ? AND r.term = ?) AS receipts,
              f.bbf AS excel_bbf, f.invoiced AS excel_invoiced, f.paid AS excel_paid, f.balance AS excel_balance
            FROM learners l
            LEFT JOIN fee_excel_figures f ON f.student_id = l.student_id AND f.academic_year = ? AND f.term = ?
            WHERE (CAST(? AS bigint) IS NULL OR l.class_id = ?)
            ORDER BY l.grade_level NULLS LAST, l.first_name, l.last_name
            """.formatted(String.format(PERIOD, "o", "o"), String.format(PERIOD, "x", "x"), String.format(PERIOD, "r", "r"));
        return jdbc.query(sql, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", rs.getLong("student_id"));
            m.put("admissionNumber", rs.getString("admission_number"));
            m.put("fullName", rs.getString("first_name") + " " + rs.getString("last_name"));
            m.put("status", rs.getString("status"));
            m.put("classId", rs.getObject("class_id"));
            m.put("gradeLevel", rs.getObject("grade_level"));
            long bd = rs.getLong("bd"), ch = rs.getLong("charged"), rc = rs.getLong("received");
            m.put("bd", bd);
            m.put("charged", ch);
            m.put("received", rc);
            m.put("cd", bd + ch - rc);
            m.put("receipts", rs.getLong("receipts"));
            m.put("excelBbf", rs.getObject("excel_bbf"));
            m.put("excelInvoiced", rs.getObject("excel_invoiced"));
            m.put("excelPaid", rs.getObject("excel_paid"));
            m.put("excelBalance", rs.getObject("excel_balance"));
            Object ep = rs.getObject("excel_paid");
            m.put("matchesExcel", ep == null ? null : ((Number) ep).longValue() == rc);
            return m;
        }, year, year, term, year, term, k, k, k, year, term, year, term, year, term, year, term, classId, classId);
    }

    /** Per class totals for a term, plus whole-school totals. */
    @Transactional(readOnly = true)
    public Map<String, Object> termSummary(String year, int term) {
        List<Map<String, Object>> rows = termRows(year, term, null);
        Map<Object, Map<String, Object>> byClass = new LinkedHashMap<>();
        Map<Long, String> names = new HashMap<>();
        jdbc.query("SELECT class_id, grade_level FROM classes WHERE academic_year = ?", rs -> {
            names.put(rs.getLong("class_id"), className(rs.getInt("grade_level")));
        }, year);
        long[] tot = new long[7];
        for (Map<String, Object> r : rows) {
            Object cid = r.get("classId");
            Map<String, Object> c = byClass.computeIfAbsent(cid == null ? "none" : cid, x -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("classId", cid);
                m.put("name", cid == null ? "Not in a class" : names.getOrDefault(((Number) cid).longValue(), "?"));
                for (String f : List.of("learners", "bd", "charged", "received", "cd", "excelPaid", "mismatches")) m.put(f, 0L);
                return m;
            });
            add(c, "learners", 1);
            add(c, "bd", (long) r.get("bd"));
            add(c, "charged", (long) r.get("charged"));
            add(c, "received", (long) r.get("received"));
            add(c, "cd", (long) r.get("cd"));
            if (r.get("excelPaid") != null) add(c, "excelPaid", ((Number) r.get("excelPaid")).longValue());
            if (Boolean.FALSE.equals(r.get("matchesExcel"))) add(c, "mismatches", 1);
        }
        for (Map<String, Object> c : byClass.values()) {
            String[] f = {"learners", "bd", "charged", "received", "cd", "excelPaid", "mismatches"};
            for (int i = 0; i < f.length; i++) tot[i] += (long) c.get(f[i]);
        }
        Map<String, Object> total = new LinkedHashMap<>();
        String[] f = {"learners", "bd", "charged", "received", "cd", "excelPaid", "mismatches"};
        for (int i = 0; i < f.length; i++) total.put(f[i], tot[i]);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("year", year);
        out.put("term", term);
        out.put("closed", termStatusRepository.existsByAcademicYearAndTerm(year, term));
        out.put("classes", new ArrayList<>(byClass.values()));
        out.put("total", total);
        out.put("receiptNumbers", receiptNumberCheck(year, term));
        return out;
    }


    private static void add(Map<String, Object> m, String k, long v) { m.put(k, (long) m.get(k) + v); }

    // ════════════════════════ invoices ════════════════════════

    /** Items in the order the school's invoice Excel shows them */
    /** The fixed items, one figure each per learner and term. Everything else is an extra (item EXTRA + its name). */
    public static final List<String> ITEMS = List.of("REGISTRATION", "TUITION", "TRANSPORT", "LUNCH", "UNIFORM");

    /** How a charge line is named on screen and on paper: the extra's own name, or the item's. */
    public static String chargeName(String item, String label) {
        if ("EXTRA".equals(item)) return label == null || label.isBlank() ? "Extra" : label;
        return switch (item) {
            case "REGISTRATION" -> "Registration"; case "TUITION" -> "Tuition"; case "TRANSPORT" -> "Transport";
            case "LUNCH" -> "Lunch"; case "UNIFORM" -> "Uniform"; case "SATURDAY_CLASSES" -> "Saturday classes";
            case "PROJECT_TRIP" -> "Project / trip"; default -> "Other";
        };
    }

    /** "  saturday   CLASSES " → "Saturday classes": one spelling per extra, so totals and Excel columns group. */
    public static String tidyExtraName(String raw) {
        String n = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (n.isEmpty()) return n;
        boolean shouting = n.equals(n.toUpperCase(Locale.ROOT)) && n.chars().anyMatch(Character::isLetter);
        if (shouting) n = n.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    /** School years the fee books can be opened for (2026 is the first). */
    @Transactional(readOnly = true)
    public List<String> years() {
        return jdbc.queryForList("SELECT DISTINCT academic_year FROM classes WHERE academic_year >= '2026' ORDER BY academic_year", String.class);
    }

    /** Classes of a school year, in grade order: id and name. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> classesOf(String year) {
        return jdbc.query("SELECT class_id, grade_level FROM classes WHERE academic_year = ? ORDER BY grade_level, class_id", (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("classId", rs.getLong(1));
            m.put("gradeLevel", rs.getInt(2));
            m.put("name", className(rs.getInt(2)));
            return m;
        }, year);
    }

    /** The invoice grid for one class and term: each learner's items plus BBF, invoiced, paid, balance. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> invoiceRows(String year, int term, Long classId) {
        List<Map<String, Object>> rows = termRows(year, term, classId);
        Map<Long, Map<String, Long>> items = new HashMap<>();
        Map<Long, List<Map<String, Object>>> extras = new HashMap<>();
        jdbc.query("SELECT student_id, item, label, amount FROM fee_charges WHERE academic_year = ? AND term = ? ORDER BY charge_id", rs -> {
            if ("EXTRA".equals(rs.getString(2))) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("name", chargeName("EXTRA", rs.getString(3)));
                e.put("amount", rs.getLong(4));
                extras.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(e);
            } else items.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>()).merge(rs.getString(2), rs.getLong(4), Long::sum);
        }, year, term);
        Map<Long, Boolean> sponsored = new HashMap<>();
        jdbc.query("SELECT student_id, COALESCE(sponsored, false) FROM students", rs -> { sponsored.put(rs.getLong(1), rs.getBoolean(2)); });
        for (Map<String, Object> r : rows) {
            long id = (long) r.get("studentId");
            r.put("items", items.getOrDefault(id, Map.of()));
            List<Map<String, Object>> ex = extras.getOrDefault(id, List.of());
            r.put("extras", ex);
            r.put("extrasTotal", ex.stream().mapToLong(e -> (long) e.get("amount")).sum());
            r.put("sponsored", sponsored.getOrDefault(id, false));
            r.put("invoiced", (long) r.get("bd") + (long) r.get("charged"));
        }
        return rows;
    }

    /** Sets one item of one learner's invoice; 0 or blank removes it. */
    @Transactional
    public Map<String, Object> setCharge(Map<String, Object> b) {
        Long sid = b.get("studentId") == null ? null : Long.valueOf(b.get("studentId").toString());
        if (sid == null || !studentRepository.existsById(sid)) throw new IllegalArgumentException("Choose the learner");
        String year = str(b.get("academicYear"));
        if (year == null || !year.matches("\\d{4}")) throw new IllegalArgumentException("School year must look like 2026");
        int term = intOf(b.get("term"), "Term must be 1, 2 or 3");
        if (term < 1 || term > 3) throw new IllegalArgumentException("Term must be 1, 2 or 3");
        String item = str(b.get("item"));
        if (item == null || !ITEMS.contains(item)) throw new IllegalArgumentException("Unknown fee item");
        requireOpen(year, term);
        long amount;
        String a = str(b.get("amount"));
        try { amount = a == null ? 0 : Math.round(Double.parseDouble(a.replace(",", ""))); }
        catch (Exception e) { throw new IllegalArgumentException("Enter the amount in shillings"); }
        if (amount < 0) throw new IllegalArgumentException("The amount can't be negative");
        if (amount > 1_000_000) throw new IllegalArgumentException("Check the amount — over 1,000,000");
        Long before = jdbc.query("SELECT amount FROM fee_charges WHERE student_id = ? AND academic_year = ? AND term = ? AND item = ? AND label = ''",
                rs -> rs.next() ? rs.getLong(1) : null, sid, year, term, item);
        if (amount == 0) {
            jdbc.update("DELETE FROM fee_charges WHERE student_id = ? AND academic_year = ? AND term = ? AND item = ? AND label = ''", sid, year, term, item);
        } else {
            jdbc.update("""
                    INSERT INTO fee_charges (student_id, academic_year, term, item, label, amount, source, created_at)
                    VALUES (?, ?, ?, ?, '', ?, ?, now())
                    ON CONFLICT (student_id, academic_year, term, item, label) DO UPDATE SET amount = EXCLUDED.amount, source = EXCLUDED.source""",
                    sid, year, term, item, amount, "Typed by " + currentUser());
        }
        logChange(sid, "Invoice T" + term + " " + year + " " + item + ": " + (before == null ? 0 : before) + " → " + amount);
        return Map.of("studentId", sid, "item", item, "amount", amount);
    }

    /**
     * Replaces one learner's extras for a term with the list given: [{name, amount}]. Names are tidied
     * ("SWIMMING" → "Swimming"); the same name twice is refused; an empty list removes them all.
     */
    @Transactional
    public List<Map<String, Object>> setExtras(Long sid, String year, int term, List<Map<String, Object>> list) {
        if (sid == null || !studentRepository.existsById(sid)) throw new IllegalArgumentException("Choose the learner");
        if (year == null || !year.matches("\\d{4}")) throw new IllegalArgumentException("School year must look like 2026");
        if (term < 1 || term > 3) throw new IllegalArgumentException("Term must be 1, 2 or 3");
        requireOpen(year, term);
        LinkedHashMap<String, Long> clean = new LinkedHashMap<>();
        for (Map<String, Object> e : list == null ? List.<Map<String, Object>>of() : list) {
            String name = tidyExtraName(str(e.get("name")));
            String a = str(e.get("amount"));
            if (name.isEmpty() && (a == null || a.isBlank())) continue;
            if (name.isEmpty()) throw new IllegalArgumentException("Give every extra a name");
            if (name.length() > 40) throw new IllegalArgumentException("Keep the extra's name under 40 letters: " + name);
            long amount;
            try { amount = a == null ? 0 : Math.round(Double.parseDouble(a.replace(",", ""))); }
            catch (Exception ex) { throw new IllegalArgumentException("Enter the amount for " + name + " in shillings"); }
            if (amount <= 0) throw new IllegalArgumentException("Enter an amount above 0 for " + name);
            if (amount > 1_000_000) throw new IllegalArgumentException("Check the amount for " + name + " — over 1,000,000");
            String key = name.toLowerCase(Locale.ROOT);
            if (clean.keySet().stream().anyMatch(k -> k.equalsIgnoreCase(key))) throw new IllegalArgumentException(name + " is listed twice");
            clean.put(name, amount);
        }
        String before = jdbc.query("SELECT label, amount FROM fee_charges WHERE student_id = ? AND academic_year = ? AND term = ? AND item = 'EXTRA' ORDER BY charge_id",
                rs -> { StringBuilder b = new StringBuilder(); while (rs.next()) b.append(b.length() > 0 ? ", " : "").append(rs.getString(1)).append(' ').append(rs.getLong(2)); return b.toString(); },
                sid, year, term);
        jdbc.update("DELETE FROM fee_charges WHERE student_id = ? AND academic_year = ? AND term = ? AND item = 'EXTRA'", sid, year, term);
        String src = "Typed by " + currentUser();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, Long> e : clean.entrySet()) {
            jdbc.update("INSERT INTO fee_charges (student_id, academic_year, term, item, label, amount, source, created_at) VALUES (?, ?, ?, 'EXTRA', ?, ?, ?, now())",
                    sid, year, term, e.getKey(), e.getValue(), src);
            out.add(Map.of("name", e.getKey(), "amount", e.getValue()));
        }
        String after = out.stream().map(m -> m.get("name") + " " + m.get("amount")).reduce((x, y) -> x + ", " + y).orElse("");
        logChange(sid, "Extras T" + term + " " + year + ": [" + (before == null ? "" : before) + "] → [" + after + "]");
        return out;
    }

    /** Names of extras used in a term (whole school), most used first, for the suggestion chips. */
    @Transactional(readOnly = true)
    public List<String> extraNames(String year, int term) {
        return jdbc.queryForList("""
                SELECT label FROM fee_charges WHERE item = 'EXTRA' AND label <> ''
                  AND (CAST(academic_year AS int) * 10 + term) BETWEEN ? AND ?
                GROUP BY label ORDER BY count(*) DESC, label LIMIT 20""", String.class, key(year, term) - 10, key(year, term));
    }

    /**
     * Starts a term's invoice from the term before: each learner of the class who has nothing
     * invoiced yet gets last term's items again (one-off items, registration and uniform, are not copied).
     */
    @Transactional
    public int copyPrevious(String year, int term, Long classId) {
        requireOpen(year, term);
        String py = term == 1 ? String.valueOf(Integer.parseInt(year) - 1) : year;
        int pt = term == 1 ? 3 : term - 1;
        int n = jdbc.update("""
                INSERT INTO fee_charges (student_id, academic_year, term, item, label, amount, source, created_at)
                SELECT p.student_id, ?, ?, p.item, p.label, p.amount, ?, now()
                FROM fee_charges p
                JOIN student_enrollments e ON e.student_id = p.student_id AND e.academic_year = ? AND e.class_id = ?
                JOIN students s ON s.student_id = p.student_id
                WHERE p.academic_year = ? AND p.term = ? AND p.item NOT IN ('REGISTRATION', 'UNIFORM')
                  AND NOT COALESCE(s.sponsored, false) AND s.status = 'ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM fee_charges c WHERE c.student_id = p.student_id AND c.academic_year = ? AND c.term = ?)
                """, year, term, "Copied from T" + pt + " " + py, year, classId, py, pt, year, term);
        logChange(null, "Invoice T" + term + " " + year + ": copied " + n + " items from T" + pt + " " + py + " for class " + classId);
        return n;
    }

    /** Gives every active learner of the class the same amount for one item (sponsored learners skipped for fixed items, included for extras). */
    @Transactional
    public int setItemForClass(String year, int term, Long classId, String item, long amount) {
        requireOpen(year, term);
        String label = "";
        if (item != null && item.startsWith("EXTRA:")) {
            label = tidyExtraName(item.substring(6));
            if (label.isEmpty()) throw new IllegalArgumentException("Type the extra's name");
            if (label.length() > 40) throw new IllegalArgumentException("Keep the extra's name under 40 letters");
            item = "EXTRA";
        } else if (!ITEMS.contains(item)) throw new IllegalArgumentException("Unknown fee item");
        if (amount <= 0 || amount > 1_000_000) throw new IllegalArgumentException("Enter an amount between 1 and 1,000,000");
        // Sponsors cover the fixed items; extras (swimming, trips…) are still paid by the family
        String who = label.isEmpty() ? "s.status = 'ACTIVE' AND NOT COALESCE(s.sponsored, false)" : "s.status = 'ACTIVE'";
        if (!label.isEmpty())   // the same extra typed with other capitals is replaced, not doubled
            jdbc.update("""
                    DELETE FROM fee_charges x USING student_enrollments e, students s
                    WHERE x.student_id = e.student_id AND s.student_id = e.student_id AND e.academic_year = ? AND e.class_id = ?
                      AND s.status = 'ACTIVE'
                      AND x.academic_year = ? AND x.term = ? AND x.item = 'EXTRA' AND lower(x.label) = lower(?) AND x.label <> ?""",
                    year, classId, year, term, label, label);
        int n = jdbc.update("""
                INSERT INTO fee_charges (student_id, academic_year, term, item, label, amount, source, created_at)
                SELECT e.student_id, ?, ?, ?, ?, ?, ?, now()
                FROM student_enrollments e JOIN students s ON s.student_id = e.student_id
                WHERE e.academic_year = ? AND e.class_id = ? AND""" + " " + who + """
                ON CONFLICT (student_id, academic_year, term, item, label) DO UPDATE SET amount = EXCLUDED.amount, source = EXCLUDED.source
                """, year, term, item, label, amount, "Whole class, by " + currentUser(), year, classId);
        logChange(null, "Invoice T" + term + " " + year + ": " + chargeName(item, label) + " = " + amount + " for " + n + " learners of class " + classId);
        return n;
    }

    @Transactional
    public void setSponsored(Long studentId, boolean on) {
        if (jdbc.update("UPDATE students SET sponsored = ? WHERE student_id = ?", on, studentId) == 0)
            throw new NoSuchElementException("Learner not found");
        logChange(studentId, on ? "Marked as sponsored" : "Sponsored tag removed");
    }

    public boolean isClosed(String year, int term) { return termStatusRepository.existsByAcademicYearAndTerm(year, term); }

    void logImport(String year, int term, int learners, long total) {
        logChange(null, "Invoice T" + term + " " + year + " imported from Excel: " + learners + " learners, " + String.format("%,d", total) + " charged");
    }

    private void logChange(Long studentId, String text) {
        try { audit.record(AuditService.STUDENTS, "UPDATE", "fee_charges", studentId, text); }
        catch (Exception ignored) { /* the change itself matters more than its log line */ }
    }

    /**
     * Whole-year black book for one class: each learner's three terms (BBF, items, receipts, c/d),
     * learners with nothing in the year left out.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> yearBook(String year, Long classId) {
        Map<Long, Map<String, Object>> byLearner = new LinkedHashMap<>();
        for (int term = 1; term <= 3; term++) {
            for (Map<String, Object> a : classBook(year, term, classId)) {
                Map<String, Object> l = byLearner.computeIfAbsent((Long) a.get("studentId"), k -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("studentId", a.get("studentId"));
                    m.put("fullName", a.get("fullName"));
                    m.put("admissionNumber", a.get("admissionNumber"));
                    m.put("status", a.get("status"));
                    m.put("terms", new ArrayList<Map<String, Object>>());
                    return m;
                });
                a.put("term", term);
                @SuppressWarnings("unchecked") var terms = (List<Map<String, Object>>) l.get("terms");
                terms.add(a);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>(byLearner.values());
        out.sort(Comparator.comparing(m -> m.get("fullName").toString()));
        return out;
    }

    /** Month a term's fees are invoiced in (printed as the date of the charges). */
    public static String termMonth(int term) {
        return switch (term) { case 1 -> "Jan"; case 2 -> "May"; default -> "Aug"; };
    }

    /**
     * One class, one term: every learner's account with BBF, the items charged and the
     * receipts, for the printed black book. Learners with nothing at all in the term are left out.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> classBook(String year, int term, Long classId) {
        List<Map<String, Object>> rows = termRows(year, term, classId);
        Map<Long, List<Map<String, Object>>> charges = new HashMap<>();
        Map<Long, List<Map<String, Object>>> receipts = new HashMap<>();
        jdbc.query("""
                SELECT x.student_id, x.item, x.amount, x.label FROM fee_charges x
                JOIN student_enrollments e ON e.student_id = x.student_id AND e.academic_year = x.academic_year AND e.class_id = ?
                WHERE x.academic_year = ? AND x.term = ? ORDER BY x.charge_id""", rs -> {
            charges.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(Map.of("item", rs.getString(2), "amount", rs.getLong(3), "name", chargeName(rs.getString(2), rs.getString(4))));
        }, classId, year, term);
        jdbc.query("""
                SELECT r.student_id, r.receipt_date, r.receipt_no, r.amount FROM fee_receipts r
                JOIN student_enrollments e ON e.student_id = r.student_id AND e.academic_year = r.academic_year AND e.class_id = ?
                WHERE r.academic_year = ? AND r.term = ? AND NOT r.cancelled ORDER BY r.receipt_date, r.receipt_no""", rs -> {
            receipts.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(Map.of("date", rs.getDate(2).toLocalDate(), "receiptNo", rs.getString(3), "amount", rs.getLong(4)));
        }, classId, year, term);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            long id = (long) r.get("studentId");
            if ((long) r.get("bd") == 0 && (long) r.get("charged") == 0 && (long) r.get("received") == 0) continue;
            Map<String, Object> a = new LinkedHashMap<>(r);
            a.put("charges", charges.getOrDefault(id, List.of()));
            a.put("receiptList", receipts.getOrDefault(id, List.of()));
            out.add(a);
        }
        return out;
    }

    /** A learner's black book: every term from the first with figures, with items and receipts. */
    @Transactional(readOnly = true)
    public Map<String, Object> learnerBook(Long studentId) {
        Student s = studentRepository.findById(studentId).orElseThrow(() -> new NoSuchElementException("Learner not found"));
        TreeMap<Integer, Map<String, Object>> terms = new TreeMap<>();
        java.util.function.Function<Integer, Map<String, Object>> t = k -> terms.computeIfAbsent(k, x -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("year", String.valueOf(x / 10));
            m.put("term", x % 10);
            m.put("opening", 0L);
            m.put("charges", new ArrayList<Map<String, Object>>());
            m.put("receipts", new ArrayList<Map<String, Object>>());
            return m;
        });
        jdbc.query("SELECT academic_year, term, amount FROM fee_opening_balances WHERE student_id = ?", rs -> {
            Map<String, Object> m = t.apply(key(rs.getString(1), rs.getInt(2)));
            m.put("opening", (long) m.get("opening") + rs.getLong(3));
        }, studentId);
        jdbc.query("SELECT academic_year, term, item, amount, label FROM fee_charges WHERE student_id = ? ORDER BY charge_id", rs -> {
            @SuppressWarnings("unchecked") var list = (List<Map<String, Object>>) t.apply(key(rs.getString(1), rs.getInt(2))).get("charges");
            list.add(Map.of("item", rs.getString(3), "amount", rs.getLong(4), "name", chargeName(rs.getString(3), rs.getString(5))));
        }, studentId);
        jdbc.query("""
                SELECT receipt_id, academic_year, term, receipt_no, receipt_date, amount, method, reference, entered_by
                FROM fee_receipts WHERE student_id = ? AND NOT cancelled ORDER BY receipt_date, receipt_no""", rs -> {
            @SuppressWarnings("unchecked") var list = (List<Map<String, Object>>) t.apply(key(rs.getString(2), rs.getInt(3))).get("receipts");
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("receiptId", rs.getLong(1));
            r.put("receiptNo", rs.getString(4));
            r.put("date", rs.getDate(5).toLocalDate());
            r.put("amount", rs.getLong(6));
            r.put("method", rs.getString(7));
            r.put("reference", rs.getString(8));
            r.put("enteredBy", rs.getString(9));
            list.add(r);
        }, studentId);
        long running = 0;
        for (Map<String, Object> m : terms.values()) {
            long bd = running + (long) m.get("opening");
            @SuppressWarnings("unchecked") long ch = ((List<Map<String, Object>>) m.get("charges")).stream().mapToLong(x -> (long) x.get("amount")).sum();
            @SuppressWarnings("unchecked") long rc = ((List<Map<String, Object>>) m.get("receipts")).stream().mapToLong(x -> (long) x.get("amount")).sum();
            m.put("bd", bd);
            m.put("charged", ch);
            m.put("received", rc);
            m.put("cd", bd + ch - rc);
            m.put("closed", termStatusRepository.existsByAcademicYearAndTerm((String) m.get("year"), (int) m.get("term")));
            running = bd + ch - rc;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("studentId", studentId);
        out.put("fullName", s.getFullName());
        out.put("admissionNumber", s.getAdmissionNumber());
        out.put("terms", new ArrayList<>(terms.values()));
        out.put("balance", running);
        return out;
    }

    // ── receipts ──

    @Transactional(readOnly = true)
    public List<Map<String, Object>> receiptsFor(Long studentId, String year, int term) {
        return jdbc.query("""
                SELECT receipt_id, receipt_no, receipt_date, amount, method, reference, entered_by
                FROM fee_receipts WHERE student_id = ? AND academic_year = ? AND term = ? AND NOT cancelled
                ORDER BY receipt_date, receipt_no""", (rs, i) -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("receiptId", rs.getLong(1));
            r.put("receiptNo", rs.getString(2));
            r.put("date", rs.getDate(3).toLocalDate());
            r.put("amount", rs.getLong(4));
            r.put("method", rs.getString(5));
            r.put("reference", rs.getString(6));
            r.put("enteredBy", rs.getString(7));
            return r;
        }, studentId, year, term);
    }

    /** Records a receipt (or a cancelled/spoilt one, which needs only its number and a reason). */
    @Transactional
    public FeeReceipt addReceipt(Map<String, Object> b) {
        FeeReceipt r = new FeeReceipt();
        fill(r, b, true);
        return receiptRepository.save(r);
    }

    @Transactional
    public FeeReceipt updateReceipt(Long receiptId, Map<String, Object> b) {
        FeeReceipt r = receiptRepository.findById(receiptId).orElseThrow(() -> new NoSuchElementException("Receipt not found"));
        requireOpen(r.getAcademicYear(), r.getTerm());
        String before = describe(r);
        fill(r, b, false);
        FeeReceipt saved = receiptRepository.save(r);
        logChange(saved.getStudentId(), "Receipt corrected: " + before + " → " + describe(saved));
        return saved;
    }

    @Transactional
    public void deleteReceipt(Long receiptId) {
        FeeReceipt r = receiptRepository.findById(receiptId).orElseThrow(() -> new NoSuchElementException("Receipt not found"));
        requireOpen(r.getAcademicYear(), r.getTerm());
        receiptRepository.delete(r);
        logChange(r.getStudentId(), "Receipt deleted: " + describe(r));
    }

    private void fill(FeeReceipt r, Map<String, Object> b, boolean isNew) {
        String no = str(b.get("receiptNo"));
        if (no == null || !no.matches("[0-9A-Za-z/-]{1,20}")) throw new IllegalArgumentException("Enter the receipt number as printed");
        no = no.toUpperCase(Locale.ROOT);
        String finalNo = no;
        receiptRepository.findByReceiptNo(no).ifPresent(o -> {
            if (!Objects.equals(o.getReceiptId(), r.getReceiptId()))
                throw new IllegalArgumentException("Receipt " + finalNo + " is already entered"
                        + (o.getStudentId() == null ? " (cancelled)" : " for " + studentLabel(o.getStudentId())));
        });
        String year = str(b.get("academicYear"));
        if (year == null || !year.matches("\\d{4}")) throw new IllegalArgumentException("School year must look like 2026");
        int term = intOf(b.get("term"), "Choose the term ticked on the receipt");
        if (term < 1 || term > 3) throw new IllegalArgumentException("Term must be 1, 2 or 3");
        requireOpen(year, term);

        boolean cancelled = Boolean.TRUE.equals(b.get("cancelled"));
        r.setReceiptNo(no);
        r.setAcademicYear(year);
        r.setTerm(term);
        r.setCancelled(cancelled);
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Nairobi"));
        if (cancelled) {
            String why = str(b.get("cancelReason"));
            if (why == null) throw new IllegalArgumentException("Say why the receipt was cancelled");
            r.setCancelReason(why);
            r.setAmount(0L);
            r.setStudentId(null);
            r.setMethod(null);
            r.setReference(null);
            LocalDate d = b.get("date") == null || str(b.get("date")) == null ? today : LocalDate.parse(str(b.get("date")));
            r.setReceiptDate(d);
        } else {
            Long sid = b.get("studentId") == null ? null : Long.valueOf(b.get("studentId").toString());
            if (sid == null || !studentRepository.existsById(sid)) throw new IllegalArgumentException("Choose the learner");
            String ds = str(b.get("date"));
            if (ds == null) throw new IllegalArgumentException("Enter the date on the receipt");
            LocalDate d;
            try { d = LocalDate.parse(ds); } catch (Exception e) { throw new IllegalArgumentException("Enter the date as a date"); }
            if (d.isAfter(today)) throw new IllegalArgumentException("The receipt date is in the future");
            if (d.getYear() < Integer.parseInt(year) - 1 || d.getYear() > Integer.parseInt(year) + 1)
                throw new IllegalArgumentException("The date " + d + " doesn't fit school year " + year);
            long amount;
            try { amount = Math.round(Double.parseDouble(str(b.get("amount")).replace(",", ""))); }
            catch (Exception e) { throw new IllegalArgumentException("Enter the amount in shillings"); }
            if (amount <= 0) throw new IllegalArgumentException("The amount must be more than 0");
            if (amount > 1_000_000) throw new IllegalArgumentException("Check the amount — over 1,000,000");
            String m = str(b.get("method"));
            r.setMethod(m == null ? null : FeeReceipt.Method.valueOf(m));
            r.setReference(str(b.get("reference")));
            r.setStudentId(sid);
            r.setReceiptDate(d);
            r.setAmount(amount);
            r.setCancelReason(null);
        }
        if (isNew) r.setEnteredBy(currentUser());
    }

    /** Duplicates can't happen (unique); this lists cancelled receipts and gaps in the numbering. */
    @Transactional(readOnly = true)
    public Map<String, Object> receiptNumberCheck(String year, int term) {
        List<Long> nums = new ArrayList<>();
        List<String> cancelled = new ArrayList<>();
        jdbc.query("SELECT receipt_no, cancelled FROM fee_receipts WHERE academic_year = ? AND term = ?", rs -> {
            String no = rs.getString(1);
            if (rs.getBoolean(2)) cancelled.add(no);
            if (no.matches("\\d{1,12}")) nums.add(Long.parseLong(no));
        }, year, term);
        Collections.sort(nums);
        List<String> gaps = new ArrayList<>();
        for (int i = 1; i < nums.size() && gaps.size() < 200; i++) {
            long a = nums.get(i - 1), b = nums.get(i);
            if (b - a > 1 && b - a <= 50) gaps.add(b - a == 2 ? String.valueOf(a + 1) : (a + 1) + "–" + (b - 1));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", nums.size());
        m.put("lowest", nums.isEmpty() ? null : nums.get(0));
        m.put("highest", nums.isEmpty() ? null : nums.get(nums.size() - 1));
        m.put("gaps", gaps);
        m.put("cancelled", cancelled);
        return m;
    }

    private static String describe(FeeReceipt r) {
        return "No. " + r.getReceiptNo() + ", " + r.getReceiptDate() + ", " + String.format("%,d", r.getAmount())
                + ", T" + r.getTerm() + " " + r.getAcademicYear() + (r.getMethod() == null ? "" : ", " + r.getMethod());
    }

    private void requireOpen(String year, int term) {
        if (termStatusRepository.existsByAcademicYearAndTerm(year, term))
            throw new IllegalArgumentException("Term " + term + " " + year + " is closed — receipts can't change");
    }

    private String studentLabel(Long id) {
        return studentRepository.findById(id).map(s -> s.getFullName() + " (" + s.getAdmissionNumber() + ")").orElse("another learner");
    }

    // ════════════════════════ printed invoices ════════════════════════

    /** The lines printed on a learner's invoice, in the order of the school's invoice. */
    public static final List<String> PRINTED_ITEMS = List.of("REGISTRATION", "TUITION", "TRANSPORT", "LUNCH", "UNIFORM");

    /**
     * One row per learner for the Print invoices tab: balance brought forward, this term's printed
     * lines, the invoice total and its number and date if it has been printed before.
     * classId null = whole school.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> printRows(String year, int term, Long classId) {
        List<Map<String, Object>> rows = invoiceRows(year, term, classId);
        Map<Long, Object[]> issued = new HashMap<>();
        jdbc.query("SELECT student_id, invoice_no, invoice_date FROM fee_invoices WHERE academic_year = ? AND term = ?",
                rs -> { issued.put(rs.getLong(1), new Object[]{rs.getInt(2), rs.getDate(3).toLocalDate()}); }, year, term);
        for (Map<String, Object> r : rows) {
            @SuppressWarnings("unchecked") Map<String, Long> items = (Map<String, Long>) r.get("items");
            Map<String, Long> lines = new LinkedHashMap<>();
            long thisTerm = 0;
            for (String k : PRINTED_ITEMS) {
                long v = items.getOrDefault(k, 0L);
                lines.put(k, v);
                thisTerm += v;
            }
            // Extras print as their own lines; the total is everything invoiced this term
            thisTerm += (long) r.get("extrasTotal");
            long total = (long) r.get("bd") + thisTerm;
            r.put("lines", lines);
            r.put("thisTerm", thisTerm);
            r.put("total", total);
            r.put("className", r.get("gradeLevel") == null ? "" : className(((Number) r.get("gradeLevel")).intValue()));
            Object[] inv = issued.get((Long) r.get("studentId"));
            r.put("invoiceNo", inv == null ? null : inv[0]);
            r.put("invoiceDate", inv == null ? null : inv[1].toString());
            // Class and school prints take active learners with something on the invoice
            r.put("inBulk", "ACTIVE".equals(r.get("status")) && (total != 0 || thisTerm != 0));
        }
        return rows;
    }

    /**
     * Gives invoice numbers to the chosen learners who don't have one yet for this term (next number,
     * in the order given), and returns their rows ready to print. With a date, every invoice printed now
     * carries that date (an older invoice's saved date is changed to it; its number never changes).
     * Without a date, new invoices are dated today and older ones keep their saved date.
     * studentIds empty = every learner of the class (or school) that class prints take.
     */
    @Transactional
    public List<Map<String, Object>> issueInvoices(String year, int term, Long classId, List<Long> studentIds, LocalDate date) {
        LocalDate chosenDate = date;
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Nairobi"));
        List<Map<String, Object>> all = printRows(year, term, classId);
        List<Map<String, Object>> chosen = new ArrayList<>();
        if (studentIds == null || studentIds.isEmpty()) {
            for (Map<String, Object> r : all) if (Boolean.TRUE.equals(r.get("inBulk"))) chosen.add(r);
        } else {
            Map<Long, Map<String, Object>> byId = new HashMap<>();
            for (Map<String, Object> r : all) byId.put((Long) r.get("studentId"), r);
            for (Long id : new LinkedHashSet<>(studentIds)) {
                Map<String, Object> r = byId.get(id);
                if (r == null) throw new IllegalArgumentException("A chosen learner is not on this term's fees list");
                chosen.add(r);
            }
        }
        if (chosen.isEmpty()) throw new IllegalArgumentException("Nobody to invoice: no learner has anything to pay this term");

        // One printer at a time gets numbers, so two people printing never get the same number
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> null, 7_300_000L + key(year, term));
        Integer max = jdbc.queryForObject("SELECT max(invoice_no) FROM fee_invoices WHERE academic_year = ? AND term = ?",
                Integer.class, year, term);
        int next = max == null ? 1 : max + 1;
        String user = currentUser();
        for (Map<String, Object> r : chosen) {
            if (r.get("invoiceNo") != null) {
                if (chosenDate != null && !chosenDate.toString().equals(r.get("invoiceDate"))) {
                    jdbc.update("UPDATE fee_invoices SET invoice_date = ? WHERE student_id = ? AND academic_year = ? AND term = ?",
                            chosenDate, r.get("studentId"), year, term);
                    r.put("invoiceDate", chosenDate.toString());
                }
                continue;
            }
            LocalDate d = chosenDate != null ? chosenDate : today;
            jdbc.update("INSERT INTO fee_invoices (student_id, academic_year, term, invoice_no, invoice_date, issued_by, issued_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, now())", r.get("studentId"), year, term, next, d, user);
            r.put("invoiceNo", next);
            r.put("invoiceDate", d.toString());
            next++;
        }
        return chosen;
    }

    static String className(int g) {
        return switch (g) { case -2 -> "Playgroup"; case -1 -> "PP1"; case 0 -> "PP2"; default -> "Grade " + g; };
    }

    private static String str(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static int intOf(Object o, String msg) {
        try { return Integer.parseInt(o.toString().trim()); } catch (Exception e) { throw new IllegalArgumentException(msg); }
    }

    private static String currentUser() {
        var a = SecurityContextHolder.getContext().getAuthentication();
        return a == null ? null : a.getName();
    }
}
