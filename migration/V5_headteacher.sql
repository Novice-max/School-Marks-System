-- =====================================================================
--  Santa Ana — Migration V5: HEADTEACHER role + headteacher per year
--  Run AFTER V4 (it needs academic_years), BEFORE deploying the A1.5
--  backend. Run in Railway → PostgreSQL → Query. Idempotent.
--  The old backend keeps working after this: it only widens a check
--  constraint and adds one nullable column.
-- =====================================================================

-- ── STEP 0 (read-only): current role constraint ──────────────────────
-- Expect users_role_check  CHECK (role IN ('SUPERADMIN','ADMIN','TEACHER')).
-- If the name differs, replace it in STEP 1.
SELECT conname, pg_get_constraintdef(oid)
FROM pg_constraint
WHERE conrelid = 'users'::regclass AND contype = 'c';


-- ── STEP 1 ───────────────────────────────────────────────────────────
BEGIN;
ALTER TABLE users DROP CONSTRAINT IF EXISTS users_role_check;
ALTER TABLE users ADD CONSTRAINT users_role_check
    CHECK (role IN ('SUPERADMIN', 'ADMIN', 'HEADTEACHER', 'TEACHER'));

ALTER TABLE academic_years ADD COLUMN IF NOT EXISTS headteacher_id bigint REFERENCES teachers (teacher_id);
COMMIT;


-- ── STEP 2 (read-only): verify ───────────────────────────────────────
-- Expect the new constraint text with HEADTEACHER in it:
SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'users_role_check';
-- Expect a headteacher_id column (empty until you choose a headteacher):
SELECT academic_year, headteacher_id FROM academic_years ORDER BY academic_year;


-- ── ROLLBACK (only before any headteacher is chosen) ─────────────────
-- BEGIN;
-- ALTER TABLE academic_years DROP COLUMN IF EXISTS headteacher_id;
-- ALTER TABLE users DROP CONSTRAINT IF EXISTS users_role_check;
-- ALTER TABLE users ADD CONSTRAINT users_role_check CHECK (role IN ('SUPERADMIN', 'ADMIN', 'TEACHER'));
-- COMMIT;
