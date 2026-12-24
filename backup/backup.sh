#!/usr/bin/env bash
# Santa Ana nightly backup: pg_dump -> checks -> age encryption -> R2 -> verify -> alert
set -Eeuo pipefail

# ---- required settings (Railway variables) ----
: "${DATABASE_URL:?DATABASE_URL not set}"
: "${R2_ENDPOINT:?R2_ENDPOINT not set}"
: "${R2_ACCESS_KEY_ID:?R2_ACCESS_KEY_ID not set}"
: "${R2_SECRET_ACCESS_KEY:?R2_SECRET_ACCESS_KEY not set}"
: "${AGE_RECIPIENT:?AGE_RECIPIENT not set}"
R2_BUCKET="${R2_BUCKET:-santa-ana-backups}"
MIN_STUDENTS="${MIN_STUDENTS:-100}"      # fewer rows than this = wrong or damaged database
HC_PING_URL="${HC_PING_URL:-}"           # optional healthchecks.io URL for alerts
PUSH_URL="${PUSH_URL:-}"                 # optional heartbeat URL (e.g. StatusCake Push), called on success only

export AWS_ACCESS_KEY_ID="$R2_ACCESS_KEY_ID"
export AWS_SECRET_ACCESS_KEY="$R2_SECRET_ACCESS_KEY"
export AWS_DEFAULT_REGION=auto
# Newer AWS CLI versions add checksums R2 may reject; only send them when required.
export AWS_REQUEST_CHECKSUM_CALCULATION=when_required
export AWS_RESPONSE_CHECKSUM_VALIDATION=when_required

ping_hc() {  # $1 = "" | "/start" | "/fail", $2 = message
  [ -z "$HC_PING_URL" ] && return 0
  curl -fsS -m 10 --retry 3 --data-raw "${2:-}" "${HC_PING_URL}${1}" >/dev/null || true
}
fail() { echo "BACKUP FAILED: $1" >&2; ping_hc /fail "$1"; exit 1; }
trap 'fail "error on line $LINENO (exit $?)"' ERR

echo "backup: starting ($(date -u +%FT%TZ))"
ping_hc /start "starting"

STAMP=$(TZ=Africa/Nairobi date +%Y-%m-%d_%H%M)
DAY=$(TZ=Africa/Nairobi date +%d)
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
DUMP="$WORK/santa_ana_${STAMP}.dump"
ENC="${DUMP}.age"
NAME=$(basename "$ENC")

# 1. Wait for the database (Railway's private network can take a few seconds at start)
DB_HOST=$(sed -E 's#^[a-z]+://[^@]*@([^:/?]+).*#\1#' <<<"$DATABASE_URL")
echo "backup: waiting for database at $DB_HOST"
for i in $(seq 1 20); do
  if READY=$(pg_isready -d "$DATABASE_URL" -t 3 2>&1); then echo "backup: database ready"; break; fi
  [ "$i" -eq 20 ] && fail "database not reachable after 60s: $READY"
  sleep 3
done

# 2. Sanity check the live data before dumping
STUDENTS=$(psql "$DATABASE_URL" -tAX -c "SELECT count(*) FROM students")
[ "$STUDENTS" -ge "$MIN_STUDENTS" ] || fail "only $STUDENTS students in database (expected >= $MIN_STUDENTS)"

echo "backup: $STUDENTS students, dumping"
# 3. Dump (custom format, compressed). Time limit so a hang can't block future runs.
timeout 900 pg_dump --format=custom --dbname="$DATABASE_URL" --file="$DUMP"

# 4. Check the dump is readable and contains the key tables
TOC=$(pg_restore --list "$DUMP")
for t in students student_enrollments marks exams classes users; do
  grep -q "TABLE DATA public $t " <<<"$TOC" || fail "dump missing table data for $t"
done
DUMP_BYTES=$(stat -c %s "$DUMP")

echo "backup: dump ok (${DUMP_BYTES} bytes), encrypting"
# 5. Encrypt with the public key (the private key never touches Railway)
age -r "$AGE_RECIPIENT" -o "$ENC" "$DUMP"
rm -f "$DUMP"
ENC_BYTES=$(stat -c %s "$ENC")

echo "backup: uploading $NAME"
# 6. Upload: daily/ always, monthly/ on the 1st (Nairobi date)
s3() { timeout 600 aws s3 "$@" --endpoint-url "$R2_ENDPOINT" --only-show-errors; }
s3 cp "$ENC" "s3://$R2_BUCKET/daily/$NAME"
if [ "$DAY" = "01" ]; then s3 cp "$ENC" "s3://$R2_BUCKET/monthly/$NAME"; fi

# 7. Confirm R2 has the full file
REMOTE_BYTES=$(timeout 120 aws s3api head-object --bucket "$R2_BUCKET" --key "daily/$NAME" \
  --endpoint-url "$R2_ENDPOINT" --query ContentLength --output text)
[ "$REMOTE_BYTES" = "$ENC_BYTES" ] || fail "uploaded size $REMOTE_BYTES != local $ENC_BYTES"

MSG="OK $NAME students=$STUDENTS dump=${DUMP_BYTES}B encrypted=${ENC_BYTES}B"
echo "$MSG"
ping_hc "" "$MSG"
if [ -n "$PUSH_URL" ]; then curl -fsS -m 10 --retry 3 "$PUSH_URL" >/dev/null || echo "backup: warning, heartbeat ping failed" >&2; fi
