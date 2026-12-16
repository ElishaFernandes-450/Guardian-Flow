#!/usr/bin/env bash
# Rebuilds a scratch database, applies the stub + migrations, runs all four SQL suites (01-04) and the two-session race test (05).
# Usage: PGHOST=... PGPORT=... PGUSER=postgres supabase/tests/run.sh
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
cd "$HERE/../.."
DB=${GF_TEST_DB:-gf_test}
psql -q -d postgres -c "drop database if exists $DB" -c "create database $DB"
export PGDATABASE=$DB
psql -q -v ON_ERROR_STOP=1 -f supabase/tests/00_supabase_stub.sql 2>/dev/null
for f in supabase/migrations/*.sql; do psql -q -v ON_ERROR_STOP=1 -f "$f"; done
psql -q -v ON_ERROR_STOP=1 -f supabase/tests/01_security_tests.sql 2>&1 | sed -e 's/^psql:[^ ]* //' -e 's/^NOTICE:  //'
psql -q -v ON_ERROR_STOP=1 -f supabase/tests/02_device_connection_tests.sql 2>&1 | sed -e 's/^psql:[^ ]* //' -e 's/^NOTICE:  //'
psql -q -v ON_ERROR_STOP=1 -f supabase/tests/03_web_write_paths.sql 2>&1 | sed -e 's/^psql:[^ ]* //' -e 's/^NOTICE:  //'
psql -q -v ON_ERROR_STOP=1 -f supabase/tests/04_restriction_tests.sql 2>&1 | sed -e 's/^psql:[^ ]* //' -e 's/^NOTICE:  //'
psql -q -v ON_ERROR_STOP=1 -f supabase/tests/06_guardian_approval_tests.sql 2>&1 | sed -e 's/^psql:[^ ]* //' -e 's/^NOTICE:  //'
psql -q -v ON_ERROR_STOP=1 -f supabase/tests/07_device_self_update_tests.sql 2>&1 | sed -e 's/^psql:[^ ]* //' -e 's/^NOTICE:  //'
bash "$HERE/05_concurrency_race.sh" 2>&1 | sed -e 's/^psql:[^ ]* //' -e 's/^NOTICE:  //'
