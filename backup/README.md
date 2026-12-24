# Nightly backup (Railway cron -> Cloudflare R2)

Runs every night at 02:17 Nairobi time (`17 23 * * *` UTC). What the script does:

1. Waits for Postgres and checks that the `students` table has at least `MIN_STUDENTS` rows.
2. Runs `pg_dump -Fc` and confirms the dump holds the main tables.
3. Encrypts the dump with **age**, using the public key only.
4. Uploads it to `daily/`. On the 1st of each month it also uploads a copy to `monthly/`.
5. Checks that the uploaded size matches the local file.
6. Reports success or failure to healthchecks.io, if `HC_PING_URL` is set.

No secrets live in this folder. Everything comes from Railway variables:

| Variable | Value |
|---|---|
| `DATABASE_URL` | `${{Postgres.DATABASE_URL}}` (private network) |
| `R2_ENDPOINT` | `https://<account-id>.r2.cloudflarestorage.com` |
| `R2_ACCESS_KEY_ID` / `R2_SECRET_ACCESS_KEY` | from the R2 token `railway-nightly-backup` |
| `R2_BUCKET` | `santa-ana-backups` |
| `AGE_RECIPIENT` | the `age1...` public key |
| `HC_PING_URL` | optional, e.g. `https://hc-ping.com/<uuid>` |
| `MIN_STUDENTS` | optional, default 100 |

Retention is set by the R2 lifecycle rule: objects under `daily/` are deleted after 30 days. Nothing under `monthly/` is deleted.

## Restore (Windows PowerShell)
```powershell
# 1. Download the .age file from the R2 dashboard, then decrypt it with the private key
.\age.exe -d -i "C:\path\santa-ana-backup-key.txt" -o restore.dump santa_ana_YYYY-MM-DD_HHMM.dump.age
# 2. Check it
& "$PG\pg_restore.exe" --list restore.dump | Select-String "TABLE DATA"
# 3. Restore into a SCRATCH database first, never straight over production
& "$PG\createdb.exe" -h localhost -U postgres restore_test
& "$PG\pg_restore.exe" --no-owner -h localhost -U postgres -d restore_test restore.dump
```
Do a restore test once a term.
