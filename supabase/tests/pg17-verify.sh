#!/usr/bin/env bash
# Guardian Flow - PostgreSQL version compatibility check for migrations 0001-0007.
# FOR A DISPOSABLE LOCAL/CI SERVER ONLY. It creates and drops scratch databases whose names are unique to this run and
# are validated against a strict pattern before any DROP. It refuses any host other than 127.0.0.1, localhost or a local unix-socket directory.
# It uses no credentials other than the ones the caller puts in PGUSER / PGPASSWORD for the throwaway server.
# Usage: PGHOST=127.0.0.1 PGPORT=5432 PGUSER=postgres PGPASSWORD=... bash supabase/tests/pg17-verify.sh [repo-root]
# Exit 0 only if the server is exactly the expected version AND every step passed.
set -uo pipefail
EXPECT="${GF_EXPECT_VERSION:-17.12}"
REPO="$(cd "${1:-.}" && pwd)"; cd "$REPO" || exit 2
OUT="${GF_OUT:-$REPO/pg-verify-out}"
# the output directory is emptied below, so it must be a dedicated pg-verify* folder inside the repo or under /tmp
case "$OUT" in "$REPO"/pg-verify*|/tmp/pg-verify*|/tmp/*/pg-verify*) ;; *) echo "REFUSING: output directory '$OUT' must be named pg-verify* inside the repo or /tmp"; exit 2;; esac
rm -rf "$OUT"; mkdir -p "$OUT"; R="$OUT/RESULT.txt"; : > "$R"
say(){ echo "$*" | tee -a "$R"; }

# --- connection guard: only a local, disposable server -------------------------------------------------------------
case "${PGHOST:-}" in 127.0.0.1|localhost|/*) ;; *) echo "REFUSING: PGHOST must be 127.0.0.1, localhost or a local socket directory (got '${PGHOST:-unset}')"; exit 2;; esac
for v in DATABASE_URL SUPABASE_URL SUPABASE_SERVICE_ROLE_KEY SUPABASE_DB_URL PGSERVICE PGSERVICEFILE; do
  [ -z "${!v:-}" ] || { echo "REFUSING: $v is set; this script never uses hosted credentials"; exit 2; }; done

# --- scratch database names: unique per run, validated before every DROP -------------------------------------------
TAG="$(printf '%s_%s' "${GITHUB_RUN_ID:-local$$}" "${GITHUB_RUN_ATTEMPT:-1}" | tr -cd 'A-Za-z0-9_')"
DB_MAIN="gf_pg17_${TAG}_main"; DB_APPLY="gf_pg17_${TAG}_apply"
guard_name(){ [[ "$1" =~ ^gf_pg17_[A-Za-z0-9_]{1,40}_(main|apply)$ ]] || { echo "REFUSING: unsafe database name '$1'"; exit 2; }; }
guard_name "$DB_MAIN"; guard_name "$DB_APPLY"
db_exists(){ [ "$(psql -d postgres -Atc "select 1 from pg_database where datname = '$1'")" = 1 ]; }
drop_scratch(){ for d in "$DB_MAIN" "$DB_APPLY"; do guard_name "$d"; psql -q -d postgres -c "drop database if exists \"$d\"" >/dev/null 2>&1; done; }
OWN=0   # set to 1 only after we have confirmed the scratch names were free; the trap never drops a database we did not create
cleanup(){ [ "$OWN" = 1 ] && drop_scratch; (cd "$OUT" && find . -type f ! -name SHA256SUMS.txt -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS.txt); }
trap cleanup EXIT

VER="$(psql -d postgres -Atc 'show server_version')" || { say "FAIL: cannot connect"; exit 2; }
say "date_utc:       $(date -u +%FT%TZ)"
say "server:         $(psql -d postgres -Atc 'select version()')"
say "server_version: $VER (num $(psql -d postgres -Atc 'show server_version_num'))"
say "psql client:    $(psql --version)"
say "repo HEAD:      $(git rev-parse HEAD 2>/dev/null || echo n/a)"
say "scratch dbs:    $DB_MAIN, $DB_APPLY"
say "sha256 of inputs:"; sha256sum supabase/migrations/*.sql supabase/rollback/0007_rollback.sql supabase/apply_all.sql supabase/verify.sql supabase/tests/*.sql supabase/tests/*.sh | tee -a "$R"
if [[ "$VER" != "$EXPECT" && "$VER" != "$EXPECT "* ]]; then
  say "ABORT: server is $VER, expected exactly $EXPECT. RESULT: UNVERIFIED (nothing was run)."; exit 3; fi
for d in "$DB_MAIN" "$DB_APPLY"; do db_exists "$d" && { say "ABORT: scratch database $d already exists; refusing to drop it."; exit 4; }; done

OWN=1
FAILS=0
step(){ local name="$1"; shift; say ""; say "=== $name"; "$@"; local rc=$?; say "exit code: $rc"; [ $rc -eq 0 ] || FAILS=$((FAILS+1)); return 0; }

# 1+2. test stub, migrations 0001-0007 in order, SQL suites 01-04, race test 05 (all inside run.sh)
step "run.sh (stub, migrations 0001-0007, suites 01-05)" bash -c "GF_TEST_DB='$DB_MAIN' bash supabase/tests/run.sh > '$OUT/run-sh-output.txt' 2>&1"
P=$(grep -c '^PASS' "$OUT/run-sh-output.txt"); F=$(grep -c '^FAIL' "$OUT/run-sh-output.txt")
say "PASS lines: $P   FAIL lines: $F   (expected 484 / 0)"
{ [ "$F" -eq 0 ] && [ "$P" -eq 484 ]; } || { say "MISMATCH: counts differ from expected 484/0"; FAILS=$((FAILS+1)); }
for b in "ALL SECURITY TESTS PASSED" "DEVICE CONNECTION TESTS PASSED" "WEB WRITE-PATH TESTS PASSED"; do
  grep -q "$b" "$OUT/run-sh-output.txt" && say "banner ok: $b" || { say "MISSING banner: $b"; FAILS=$((FAILS+1)); }; done
grep -E "PASS: race:|FAIL: race:" "$OUT/run-sh-output.txt" | tee -a "$R"
grep -nE '^(FAIL|ERROR)|psql:.*ERROR' "$OUT/run-sh-output.txt" | head -50 | tee -a "$R"

# 3. verify.sql
verify(){ guard_name "$1"; psql -d "$1" -At -F'|' -f supabase/verify.sql > "$OUT/$2" 2>&1; local rc=$?
  local rows t; rows=$(grep -cE '^[0-9]+\|' "$OUT/$2"); t=$(grep -cE '^[0-9]+\|.*\|t\|' "$OUT/$2")
  say "verify.sql on $1: rows=$rows true=$t (expected 16/16)"; [ $rc -eq 0 ] && [ "$rows" -eq 16 ] && [ "$t" -eq 16 ]; }
step "verify.sql on the run.sh database" verify "$DB_MAIN" verify-runsh.txt

# 4. fresh install: stub + apply_all.sql on a new database
fresh(){ guard_name "$DB_APPLY"; psql -q -d postgres -v ON_ERROR_STOP=1 -c "create database \"$DB_APPLY\"" &&
  psql -q -d "$DB_APPLY" -v ON_ERROR_STOP=1 -f supabase/tests/00_supabase_stub.sql > "$OUT/apply-all-output.txt" 2>&1 &&
  psql -q -d "$DB_APPLY" -v ON_ERROR_STOP=1 -f supabase/apply_all.sql >> "$OUT/apply-all-output.txt" 2>&1; }
step "fresh install: apply_all.sql on a new database" fresh
step "verify.sql after fresh install" verify "$DB_APPLY" verify-freshinstall.txt

# 5. rollback of 0007, check the 0007 objects are gone, re-apply 0007, verify again
rb(){ guard_name "$DB_APPLY"; psql -q -d "$DB_APPLY" -v ON_ERROR_STOP=1 -f supabase/rollback/0007_rollback.sql > "$OUT/rollback-output.txt" 2>&1 &&
  [ "$(psql -d "$DB_APPLY" -Atc "select count(*) from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname='public' and p.proname in ('purge_expired_pairings','guard_device_limit')")" = 0 ] &&
  psql -q -d "$DB_APPLY" -v ON_ERROR_STOP=1 -f supabase/migrations/0007_restriction_fixes.sql >> "$OUT/rollback-output.txt" 2>&1; }
step "rollback 0007, confirm removal, re-apply 0007" rb
step "verify.sql after re-apply" verify "$DB_APPLY" verify-reapply.txt

say ""; say "FAILED STEPS: $FAILS"
[ $FAILS -eq 0 ] && say "RESULT: PASS on PostgreSQL $VER" || say "RESULT: FAIL on PostgreSQL $VER (see logs in $OUT)"
[ $FAILS -eq 0 ]
