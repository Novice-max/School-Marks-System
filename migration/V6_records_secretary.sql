-- =====================================================================
--  Santa Ana — Migration V6: SECRETARY role + learner profile + guardians
--  Run BEFORE deploying the Records stage-1 backend.
--  Railway → PostgreSQL → Query (or psql). Safe to run twice.
--  The current backend keeps working after this: it only widens a check
--  constraint and adds nullable columns and two new tables.
-- =====================================================================

-- ── STEP 0 (read-only) ───────────────────────────────────────────────
-- Expect: role check with SUPERADMIN, ADMIN, HEADTEACHER, TEACHER
SELECT conname, pg_get_constraintdef(oid)
FROM pg_constraint WHERE conrelid = 'users'::regclass AND contype = 'c';
-- Expect 0 rows: no learners share an admission number
SELECT admission_number, count(*) FROM students GROUP BY 1 HAVING count(*) > 1;
-- Current highest numeric admission number (expect 1117 on 24 Dec 2026)
SELECT max(admission_number::bigint) FROM students WHERE admission_number ~ '^[0-9]{1,9}$';


-- ── STEP 1 ───────────────────────────────────────────────────────────
BEGIN;

ALTER TABLE users DROP CONSTRAINT IF EXISTS users_role_check;
ALTER TABLE users ADD CONSTRAINT users_role_check
    CHECK (role IN ('SUPERADMIN', 'ADMIN', 'HEADTEACHER', 'TEACHER', 'SECRETARY'));

ALTER TABLE students ADD COLUMN IF NOT EXISTS kemis_uli                varchar(30);
ALTER TABLE students ADD COLUMN IF NOT EXISTS assessment_number        varchar(30);
ALTER TABLE students ADD COLUMN IF NOT EXISTS birth_certificate_number varchar(30);
ALTER TABLE students ADD COLUMN IF NOT EXISTS admission_date           date;
ALTER TABLE students ADD COLUMN IF NOT EXISTS previous_school          varchar(120);

-- One learner per KEMIS / assessment / birth-certificate number (when filled in)
CREATE UNIQUE INDEX IF NOT EXISTS uq_students_kemis_uli        ON students (kemis_uli)                WHERE kemis_uli IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_students_assessment_no    ON students (assessment_number)        WHERE assessment_number IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_students_birth_cert_no    ON students (birth_certificate_number) WHERE birth_certificate_number IS NOT NULL;

CREATE TABLE IF NOT EXISTS guardians (
    guardian_id  bigserial     PRIMARY KEY,
    full_name    varchar(120)  NOT NULL,
    phone        varchar(20)   NOT NULL,
    alt_phone    varchar(20),
    email        varchar(120),
    residence    varchar(120),
    occupation   varchar(80),
    created_at   timestamp(6),
    CONSTRAINT uq_guardians_phone UNIQUE (phone)
);

CREATE TABLE IF NOT EXISTS student_guardians (
    id            bigserial    PRIMARY KEY,
    student_id    bigint       NOT NULL REFERENCES students (student_id),
    guardian_id   bigint       NOT NULL REFERENCES guardians (guardian_id),
    relationship  varchar(30)  NOT NULL,
    is_primary    boolean      NOT NULL DEFAULT false,
    CONSTRAINT uq_student_guardian UNIQUE (student_id, guardian_id)
);
CREATE INDEX IF NOT EXISTS ix_student_guardians_guardian ON student_guardians (guardian_id);
-- At most one primary contact per learner
CREATE UNIQUE INDEX IF NOT EXISTS uq_student_guardians_one_primary ON student_guardians (student_id) WHERE is_primary;

COMMIT;


-- ── STEP 2 (read-only checks) ────────────────────────────────────────
-- Expect SECRETARY in the role check
SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'users_role_check';
-- Expect 5 new columns
SELECT column_name FROM information_schema.columns
WHERE table_name = 'students'
  AND column_name IN ('kemis_uli','assessment_number','birth_certificate_number','admission_date','previous_school');
-- Expect both tables, 0 rows each
SELECT (SELECT count(*) FROM guardians) AS guardians, (SELECT count(*) FROM student_guardians) AS links;
-- Learner count unchanged (275 on 24 Dec 2026)
SELECT count(*) FROM students;


-- ── ROLLBACK (only if STEP 2 fails, and only BEFORE any secretary account,
--    guardian or new field has been used) ────────────────────────────
-- BEGIN;
-- DROP TABLE IF EXISTS student_guardians;
-- DROP TABLE IF EXISTS guardians;
-- DROP INDEX IF EXISTS uq_students_kemis_uli, uq_students_assessment_no, uq_students_birth_cert_no;
-- ALTER TABLE students DROP COLUMN IF EXISTS kemis_uli, DROP COLUMN IF EXISTS assessment_number,
--   DROP COLUMN IF EXISTS birth_certificate_number, DROP COLUMN IF EXISTS admission_date,
--   DROP COLUMN IF EXISTS previous_school;
-- ALTER TABLE users DROP CONSTRAINT IF EXISTS users_role_check;
-- ALTER TABLE users ADD CONSTRAINT users_role_check
--     CHECK (role IN ('SUPERADMIN', 'ADMIN', 'HEADTEACHER', 'TEACHER'));
-- COMMIT;
