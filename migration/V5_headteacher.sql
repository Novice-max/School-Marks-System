-- =====================================================================
--  Santa Ana — Migration V5: HEADTEACHER role + staff recorded per term
--  Run AFTER V4, BEFORE deploying the A1.5 backend.
--  Run in Railway → PostgreSQL → Query (or psql on a copy). Idempotent.
--
--  Class teachers and headteachers are kept PER TERM, so a report card
--  for Term 1 keeps Term 1's names even if someone is replaced in Term 2.
--  The old backend keeps working after this: it only widens a check
--  constraint and adds two tables.
-- =====================================================================

-- ── STEP 0 (read-only) ───────────────────────────────────────────────
-- Expect users_role_check with ('SUPERADMIN','ADMIN','TEACHER').
SELECT conname, pg_get_constraintdef(oid)
FROM pg_constraint
WHERE conrelid = 'users'::regclass AND contype = 'c';

-- Class teachers already assigned under A1 (these get copied to every term):
SELECT c.academic_year, c.grade_level, t.first_name, t.last_name
FROM classes c JOIN teachers t ON t.teacher_id = c.class_teacher_id
ORDER BY c.academic_year, c.grade_level;


-- ── STEP 1 ───────────────────────────────────────────────────────────
BEGIN;

ALTER TABLE users DROP CONSTRAINT IF EXISTS users_role_check;
ALTER TABLE users ADD CONSTRAINT users_role_check
    CHECK (role IN ('SUPERADMIN', 'ADMIN', 'HEADTEACHER', 'TEACHER'));

CREATE TABLE IF NOT EXISTS class_teacher_terms (
    id          bigserial  PRIMARY KEY,
    class_id    bigint     NOT NULL REFERENCES classes (class_id),
    term        integer    NOT NULL CHECK (term BETWEEN 1 AND 3),
    teacher_id  bigint     NOT NULL REFERENCES teachers (teacher_id),
    CONSTRAINT uq_class_teacher_term UNIQUE (class_id, term)
);

CREATE TABLE IF NOT EXISTS headteacher_terms (
    id             bigserial   PRIMARY KEY,
    academic_year  varchar(9)  NOT NULL REFERENCES academic_years (academic_year),
    term           integer     NOT NULL CHECK (term BETWEEN 1 AND 3),
    teacher_id     bigint      NOT NULL REFERENCES teachers (teacher_id),
    CONSTRAINT uq_headteacher_term UNIQUE (academic_year, term)
);

-- A1 class teachers → all three terms of their class's year
INSERT INTO class_teacher_terms (class_id, term, teacher_id)
SELECT c.class_id, t.term, c.class_teacher_id
FROM classes c CROSS JOIN generate_series(1, 3) AS t(term)
WHERE c.class_teacher_id IS NOT NULL
ON CONFLICT ON CONSTRAINT uq_class_teacher_term DO NOTHING;

-- An earlier draft of V5 (dry-run copies only) stored one headteacher per
-- year in academic_years.headteacher_id: move it to all three terms, then drop it.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_name = 'academic_years' AND column_name = 'headteacher_id') THEN
        INSERT INTO headteacher_terms (academic_year, term, teacher_id)
        SELECT y.academic_year, t.term, y.headteacher_id
        FROM academic_years y CROSS JOIN generate_series(1, 3) AS t(term)
        WHERE y.headteacher_id IS NOT NULL
        ON CONFLICT ON CONSTRAINT uq_headteacher_term DO NOTHING;
        ALTER TABLE academic_years DROP COLUMN headteacher_id;
    END IF;
END $$;

COMMIT;


-- ── STEP 2 (read-only): verify ───────────────────────────────────────
-- Constraint now includes HEADTEACHER:
SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'users_role_check';
-- Class teacher rows = 3 × the classes listed in STEP 0:
SELECT COUNT(*) AS class_teacher_rows FROM class_teacher_terms;
-- Headteacher rows (0 on production until you choose one):
SELECT academic_year, term, teacher_id FROM headteacher_terms ORDER BY academic_year, term;


-- ── ROLLBACK (only before any headteacher is chosen) ─────────────────
-- BEGIN;
-- DROP TABLE IF EXISTS headteacher_terms;
-- DROP TABLE IF EXISTS class_teacher_terms;
-- ALTER TABLE users DROP CONSTRAINT IF EXISTS users_role_check;
-- ALTER TABLE users ADD CONSTRAINT users_role_check CHECK (role IN ('SUPERADMIN', 'ADMIN', 'TEACHER'));
-- COMMIT;
