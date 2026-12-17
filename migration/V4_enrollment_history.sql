-- =====================================================================
--  Santa Ana — Migration V4: academic years + enrollment history
--  Groundwork for year-end promotion (A1).
--
--  WHERE:  staging first (local Postgres restored from the backup).
--          Production only on promotion day, BEFORE deploying the V4
--          backend, right after a fresh pg_dump.
--  HOW:    run STEP 0 alone and read the results. Then STEP 1 (one
--          transaction). Then STEP 2 (read-only checks).
--  SAFE:   the old backend keeps working after STEP 1 — it only ADDS
--          tables and one column. Every statement is idempotent.
-- =====================================================================


-- ── STEP 0 (read-only): what the data looks like today ───────────────

-- 0a. Which academic years exist on classes? Expect one row: 2026.
--     If you see more than one year, STOP and send the result to Claude.
SELECT academic_year, COUNT(*) AS classes
FROM classes
GROUP BY academic_year
ORDER BY academic_year;

-- 0b. Deactivated students. STEP 1 records every one of these as LEFT.
--     Check the list: anyone here who was deactivated by mistake (a
--     duplicate, a typo) should be fixed BEFORE STEP 1, not after.
SELECT s.student_id, s.admission_number, s.first_name, s.last_name,
       c.grade_level, c.academic_year
FROM students s
JOIN classes c ON c.class_id = s.class_id
WHERE s.is_active = false
ORDER BY c.grade_level, s.last_name;

-- 0c. Students with no active flag at all. Expect 0. If not 0, STOP
--     and send the rows to Claude — STEP 1 can't tell if they left.
SELECT student_id, admission_number FROM students WHERE is_active IS NULL;

-- 0d. Baseline counts. Write these down — STEP 2 must match them.
SELECT (SELECT COUNT(*) FROM students)                       AS students_total,
       (SELECT COUNT(*) FROM students WHERE is_active = true) AS students_active,
       (SELECT COUNT(*) FROM marks)                          AS marks,
       (SELECT COUNT(*) FROM exams)                          AS exams,
       (SELECT COUNT(*) FROM classes)                        AS classes;


-- ── STEP 1: the migration (one transaction — all or nothing) ─────────
BEGIN;

-- 1a. Academic years. Exactly one is "current" (enforced by the
--     partial unique index). A CLOSED year's marks are read-only.
CREATE TABLE IF NOT EXISTS academic_years (
    academic_year  varchar(9)   PRIMARY KEY,               -- '2026', same format as classes.academic_year
    status         varchar(10)  NOT NULL DEFAULT 'OPEN'
                   CHECK (status IN ('OPEN', 'CLOSED')),
    is_current     boolean      NOT NULL DEFAULT false,
    closed_at      timestamptz,
    closed_by      varchar(100)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_academic_years_one_current
    ON academic_years (is_current) WHERE is_current;

-- Every year already used by a class or an exam. The newest is current.
INSERT INTO academic_years (academic_year)
SELECT academic_year FROM classes
UNION
SELECT academic_year FROM exams
ON CONFLICT (academic_year) DO NOTHING;

UPDATE academic_years
SET    is_current = (academic_year = (SELECT MAX(academic_year) FROM academic_years))
WHERE  NOT EXISTS (SELECT 1 FROM academic_years WHERE is_current);


-- 1b. Student lifecycle status. is_active stays (the old code reads it)
--     and is kept equal to (status = 'ACTIVE') by the new backend.
ALTER TABLE students ADD COLUMN IF NOT EXISTS status varchar(10) NOT NULL DEFAULT 'ACTIVE';
ALTER TABLE students DROP CONSTRAINT IF EXISTS students_status_check;
ALTER TABLE students ADD CONSTRAINT students_status_check
    CHECK (status IN ('ACTIVE', 'LEFT', 'GRADUATED'));

UPDATE students SET status = 'LEFT'
WHERE  is_active = false AND status = 'ACTIVE';


-- 1c. Enrollment history: "this student was in this class in this year,
--     and this is how the year ended". One row per student per year.
CREATE TABLE IF NOT EXISTS student_enrollments (
    enrollment_id  bigserial    PRIMARY KEY,
    student_id     bigint       NOT NULL REFERENCES students (student_id),
    class_id       bigint       NOT NULL REFERENCES classes (class_id),
    academic_year  varchar(9)   NOT NULL REFERENCES academic_years (academic_year),
    start_date     date         NOT NULL,
    end_date       date,        -- NULL while in progress; also NULL for
                                -- leavers recorded before V4 (date unknown)
    outcome        varchar(12)  NOT NULL DEFAULT 'IN_PROGRESS'
                   CHECK (outcome IN ('IN_PROGRESS', 'PROMOTED', 'REPEATED', 'GRADUATED', 'LEFT')),
    created_at     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_enrollment_student_year UNIQUE (student_id, academic_year)
);

-- A student can be IN_PROGRESS in at most one class at a time.
CREATE UNIQUE INDEX IF NOT EXISTS uq_enrollment_one_open
    ON student_enrollments (student_id) WHERE outcome = 'IN_PROGRESS';
-- Report cards and marklists look up "who was in class X".
CREATE INDEX IF NOT EXISTS idx_enrollment_class ON student_enrollments (class_id);


-- 1d. Backfill: every existing student gets one enrollment in the class
--     they are in now. Start date = when they were added, but never
--     before 1 January of that year.
INSERT INTO student_enrollments (student_id, class_id, academic_year, start_date, outcome)
SELECT s.student_id,
       s.class_id,
       c.academic_year,
       GREATEST(make_date(c.academic_year::int, 1, 1), COALESCE(s.created_at::date, make_date(c.academic_year::int, 1, 1))),
       CASE WHEN s.status = 'LEFT' THEN 'LEFT' ELSE 'IN_PROGRESS' END
FROM students s
JOIN classes c ON c.class_id = s.class_id
ON CONFLICT ON CONSTRAINT uq_enrollment_student_year DO NOTHING;

COMMIT;


-- ── STEP 2 (read-only): verify. Every check must pass. ───────────────

-- 2a. One enrollment per student — the two numbers must be equal,
--     and equal to students_total from 0d.
SELECT (SELECT COUNT(*) FROM students)            AS students,
       (SELECT COUNT(*) FROM student_enrollments) AS enrollments;

-- 2b. Enrollment class always matches the student's current class.
--     Expect 0.
SELECT COUNT(*) AS class_mismatches
FROM students s
JOIN student_enrollments e ON e.student_id = s.student_id
WHERE e.class_id <> s.class_id;

-- 2c. Status agrees with is_active. Expect 0.
SELECT COUNT(*) AS status_mismatches
FROM students
WHERE (status = 'ACTIVE') <> is_active;

-- 2d. Exactly one current year. Expect 1 row: 2026 | OPEN | true.
SELECT * FROM academic_years ORDER BY academic_year;

-- 2e. Marks, exams and classes untouched — must equal 0d.
SELECT (SELECT COUNT(*) FROM marks)   AS marks,
       (SELECT COUNT(*) FROM exams)   AS exams,
       (SELECT COUNT(*) FROM classes) AS classes;


-- ── ROLLBACK (only if STEP 2 fails, and only before the V4 backend
--    is deployed). Returns the database to exactly its pre-V4 shape. ──
-- BEGIN;
-- DROP TABLE IF EXISTS student_enrollments;
-- ALTER TABLE students DROP CONSTRAINT IF EXISTS students_status_check;
-- ALTER TABLE students DROP COLUMN IF EXISTS status;
-- DROP TABLE IF EXISTS academic_years;
-- COMMIT;
