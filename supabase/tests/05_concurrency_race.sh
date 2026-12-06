#!/usr/bin/env bash
# Race test for the device limit (review finding B5). Needs several database sessions at the same time, so it cannot be a
# normal SQL suite. Called by run.sh after the SQL suites, against the same disposable database. Prints PASS/FAIL lines.
#
# Two phones each hold a pairing code for a family that has exactly one seat left.
#   Session A redeems first and is then parked, transaction still open, until the test releases it.
#   Session B starts only after A is provably parked, so B can only attempt its redemption while A's transaction is open.
#   The test waits until B is provably blocked behind A (or has finished), then releases A.
# No sleeps decide the order: the ordering is read from pg_locks / pg_stat_activity, with a timeout on every wait.
# Expected: A succeeds (exit 0, prints true); B fails with exactly one error, device_limit_reached, and leaves nothing behind.
#
# Safety: runs only against a local database whose name starts with gf_ (the disposable test databases) that already holds
# the test harness (schema t). It changes subscription_plans.max_devices for the 'family' plan and always restores the
# value it found, also when the test fails or is interrupted.
set -uo pipefail
: "${PGDATABASE:?run through run.sh}"

# ---- guards: disposable local database only -------------------------------------------------------------------------
[[ "$PGDATABASE" =~ ^gf_[A-Za-z0-9_]+$ ]] || { echo "FAIL: race: refusing to run against database '$PGDATABASE' (must be a gf_* test database)"; exit 1; }
case "${PGHOST:-}" in ""|127.0.0.1|localhost|/*) ;; *) echo "FAIL: race: refusing to run against host '$PGHOST'"; exit 1;; esac

q() { psql -X -q -At -v ON_ERROR_STOP=1 "$@"; }
FAILED=0; TMP=""; ORIG=""; CHANGED=0; A_PID=""; B_PID=""; C_PID=""
LATCH='7316, 6401'          # two-integer advisory key, a different key space from the device-limit lock (one bigint)

cleanup() {
  local rc=$?
  trap - EXIT
  q -c "select pg_terminate_backend(pid) from pg_stat_activity where application_name in ('gf_race_A','gf_race_B','gf_race_C') and pid <> pg_backend_pid()" >/dev/null 2>&1
  wait 2>/dev/null
  if [ "$CHANGED" = 1 ]; then
    if q -c "update public.subscription_plans set max_devices = $ORIG where id = 'family'" >/dev/null 2>&1; then CHANGED=0
    else echo "FAIL: race: could not restore subscription_plans.max_devices to $ORIG"; rc=1; fi
  fi
  [ -n "$TMP" ] && rm -rf "$TMP"
  exit $rc
}
trap cleanup EXIT
trap 'exit 130' INT TERM

die() { echo "FAIL: race: $1"; FAILED=1; exit 1; }
check() { if [ "$1" = ok ]; then echo "PASS: race: $2"; else echo "FAIL: race: $2"; FAILED=1; fi; }

# wait_for '<sql boolean expression>' <seconds> '<what>'  : polls the database, fails the test on timeout
wait_for() {
  local i r
  for ((i = 0; i < $2 * 10; i++)); do
    r=$(q -c "select $1" 2>&1) || die "SQL error while waiting for $3: $r"
    [ "$r" = t ] && return 0
    sleep 0.1
  done
  die "timed out after $2 s waiting for: $3"
}
lock_of() {    # lock_of <application_name> <granted t|f> <1|2> : is there such an advisory lock (1 = device limit, 2 = latch)
  local g=true; [ "$2" = f ] && g=false
  echo "exists (select 1 from pg_locks l join pg_stat_activity a on a.pid = l.pid where a.application_name = '$1' and l.locktype = 'advisory' and l.granted = $g and l.objsubid = $3)"
}

command -v timeout >/dev/null || die "the 'timeout' command is required"
[ "$(q -c "select to_regprocedure('t.login(uuid)') is not null")" = t ] || die "test harness (schema t) not found; run through run.sh"
TMP=$(mktemp -d) || die "cannot create a temporary directory"

A=66666666-0000-0000-0000-00000000000a; E1=66666666-0000-0000-0000-0000000000e1; E2=66666666-0000-0000-0000-0000000000e2
[ "$(q -c "select count(*) from auth.users where id in ('$A', '$E1', '$E2')")" = 0 ] || die "fixture ids already exist: run this test once per database"

# ---- fixture ----------------------------------------------------------------------------------------------------------
ORIG=$(q -c "select coalesce(max_devices::text, 'NULL') from public.subscription_plans where id = 'family'") || die "cannot read max_devices"
[[ "$ORIG" =~ ^([0-9]+|NULL)$ ]] || die "unexpected max_devices value '$ORIG'"
CHANGED=1
q <<SQL >/dev/null || die "fixture: could not create the family"
insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values ('$A', 'race@example.com', now(), '{"display_name":"Race"}');
insert into auth.users (id, is_anonymous) values ('$E1', true), ('$E2', true);
update public.subscriptions set plan_id = 'family' where family_id = (select family_id from public.family_members where user_id = '$A');
update public.subscription_plans set max_devices = 1 where id = 'family';       -- disposable database; restored by cleanup
SQL
CODES=$(q <<SQL
begin;
select t.login('$A') \gset
insert into public.children (family_id, name) select family_id, 'K1' from public.family_members where user_id = '$A';
insert into public.children (family_id, name) select family_id, 'K2' from public.family_members where user_id = '$A';
select pairing_code from public.create_pairing_code((select c.id from public.children c join public.family_members m on m.family_id = c.family_id where m.user_id = '$A' and c.name = 'K1'));
select pairing_code from public.create_pairing_code((select c.id from public.children c join public.family_members m on m.family_id = c.family_id where m.user_id = '$A' and c.name = 'K2'));
commit;
SQL
) || die "fixture: could not create the pairing codes"
C1=$(echo "$CODES" | grep -E '^[A-Z0-9]{10}$' | sed -n 1p); C2=$(echo "$CODES" | grep -E '^[A-Z0-9]{10}$' | sed -n 2p)
[ -n "$C1" ] && [ -n "$C2" ] || die "fixture: could not read two pairing codes"

# ---- the sessions -----------------------------------------------------------------------------------------------------
session_c() {   # holds the latch until the test terminates this session
  PGAPPNAME=gf_race_C timeout 120 psql -X -q -At -v ON_ERROR_STOP=1 -c "select pg_advisory_lock($LATCH)" -c "select pg_sleep(110)" >"$TMP/c.out" 2>&1
}
session_a() {   # redeems, then waits for the latch with its transaction open, then commits
  PGAPPNAME=gf_race_A timeout 60 psql -X -q -At -v ON_ERROR_STOP=1 >"$TMP/a.out" 2>&1 <<SQL
begin;
select t.login('$E1') \gset
select public.redeem_pairing_code('$C1', 'PhoneA', 'android', 'P', '15', '1.0', 'race-install-aaaaaaaaaaaa') ->> 'ok';
select pg_advisory_lock($LATCH);
commit;
SQL
}
session_b() {   # the competing redemption; it must lose
  PGAPPNAME=gf_race_B timeout 60 psql -X -q -At -v ON_ERROR_STOP=1 >"$TMP/b.out" 2>&1 <<SQL
begin;
select t.login('$E2') \gset
select public.redeem_pairing_code('$C2', 'PhoneB', 'android', 'P', '15', '1.0', 'race-install-bbbbbbbbbbbb') ->> 'ok';
commit;
SQL
}

session_c & C_PID=$!
wait_for "$(lock_of gf_race_C t 2)" 20 "the release latch to be taken"

session_a & A_PID=$!
wait_for "$(lock_of gf_race_A t 1) and $(lock_of gf_race_A f 2)" 30 "session A to redeem and park with its transaction open"
check ok "session A redeemed and is parked with its transaction open and the device-limit lock held"

session_b & B_PID=$!
B_BLOCKED=no
for ((i = 0; i < 300; i++)); do
  if [ "$(q -c "select $(lock_of gf_race_B f 1)")" = t ]; then B_BLOCKED=yes; break; fi
  kill -0 "$B_PID" 2>/dev/null || break                      # B already finished without waiting: handled by the result checks
  sleep 0.1
done
kill -0 "$B_PID" 2>/dev/null && [ "$B_BLOCKED" = no ] && die "session B neither waited nor finished within 30 s"
A_OPEN=$(q -c "select exists (select 1 from pg_stat_activity where application_name = 'gf_race_A' and xact_start is not null)")
[ "$B_BLOCKED" = yes ] && [ "$A_OPEN" = t ] && R=ok || R=bad
check $R "session B attempted its redemption while A's transaction was still open and was held back by the limit lock (blocked: $B_BLOCKED, A open: $A_OPEN)"

# release A: ending the latch holder lets A take the latch and commit
q -c "select pg_terminate_backend(pid) from pg_stat_activity where application_name = 'gf_race_C'" >/dev/null || die "could not release the latch"
wait "$C_PID" 2>/dev/null
wait "$A_PID"; A_RC=$?
wait "$B_PID"; B_RC=$?

# ---- results ----------------------------------------------------------------------------------------------------------
A_ERR=$(grep -c '^ERROR:' "$TMP/a.out"); B_ERR=$(grep -c '^ERROR:' "$TMP/b.out")
B_LIMIT=$(grep '^ERROR:' "$TMP/b.out" | grep -c 'device_limit_reached')
[ "$A_RC" = 0 ] && [ "$A_ERR" = 0 ] && grep -qx 'true' "$TMP/a.out" && R=ok || R=bad
check $R "session A (first) succeeded: exit $A_RC, errors $A_ERR"
[ "$B_RC" != 0 ] && [ "$B_ERR" = 1 ] && [ "$B_LIMIT" = 1 ] && R=ok || R=bad
check $R "session B (second) failed with exactly one error, device_limit_reached (exit $B_RC, errors $B_ERR, limit errors $B_LIMIT)"
OKS=$(cat "$TMP/a.out" "$TMP/b.out" | grep -c '^true$')
[ "$OKS" = 1 ] && R=ok || R=bad
check $R "exactly one of two simultaneous requests got the last seat (succeeded: $OKS)"

STATE=$(q -F '|' <<SQL
select
  (select count(*) from public.devices d join public.family_members m on m.family_id = d.family_id where m.user_id = '$A' and d.status in ('pending', 'active')),
  (select count(*) from public.devices where auth_user_id = '$E2'),
  (select count(*) from public.family_members where user_id = '$E2'),
  (select count(*) from public.pairing_attempts where user_id = '$E2'),
  (select count(*) from public.device_pairing_codes pc join public.children c on c.id = pc.child_id
     where c.name = 'K2' and c.family_id = (select family_id from public.family_members where user_id = '$A')
       and (pc.redeemed_at is not null or pc.redeemed_device_id is not null)),
  (select count(*) from public.devices d join public.children c on c.id = d.child_id
     where d.auth_user_id = '$E1' and d.status = 'pending' and c.name = 'K1'),
  (select count(*) from public.device_pairing_codes pc join public.children c on c.id = pc.child_id join public.devices d on d.id = pc.redeemed_device_id
     where c.name = 'K1' and pc.redeemed_at is not null and d.auth_user_id = '$E1');
SQL
) || die "could not read the final state"
IFS='|' read -r N_SEATS N_E2_DEV N_E2_MEM N_E2_ATT N_K2_CODE N_A_DEV N_K1_CODE <<<"$STATE"
[ "$N_SEATS" = 1 ] && R=ok || R=bad;                     check $R "the family has at most its plan's one pending or active phone (has $N_SEATS)"
[ "$N_E2_DEV" = 0 ] && [ "$N_E2_MEM" = 0 ] && [ "$N_E2_ATT" = 0 ] && R=ok || R=bad
check $R "the losing phone's anonymous user has no device record, no membership and no logged attempt (devices $N_E2_DEV, memberships $N_E2_MEM, attempts $N_E2_ATT)"
[ "$N_K2_CODE" = 0 ] && R=ok || R=bad;                   check $R "the losing phone's pairing code was not redeemed (redeemed rows: $N_K2_CODE)"
[ "$N_A_DEV" = 1 ] && [ "$N_K1_CODE" = 1 ] && R=ok || R=bad
check $R "the winning phone has one pending device for its child and its pairing code is redeemed to that device (devices $N_A_DEV, codes $N_K1_CODE)"

# ---- restore the plan limit and prove it -------------------------------------------------------------------------------
q -c "update public.subscription_plans set max_devices = $ORIG where id = 'family'" >/dev/null && CHANGED=0
NOW_VAL=$(q -c "select coalesce(max_devices::text, 'NULL') from public.subscription_plans where id = 'family'")
[ "$CHANGED" = 0 ] && [ "$NOW_VAL" = "$ORIG" ] && R=ok || R=bad
check $R "the family plan's max_devices is back to the value found at the start ($ORIG)"
exit $FAILED
