#!/usr/bin/env bash
# Race test for the device limit (review finding B5). Needs two database sessions at the same time, so it cannot be
# a normal SQL suite. Called by run.sh after the SQL suites, against the same disposable database. Prints PASS/FAIL lines.
# Two phones request a seat in a family that has exactly one left. Session A holds its transaction open for 4 seconds
# after redeeming, so session B arrives while A has not committed: the case the old count-then-insert check missed.
set -uo pipefail
: "${PGDATABASE:?run through run.sh}"
A=66666666-0000-0000-0000-00000000000a; E1=66666666-0000-0000-0000-0000000000e1; E2=66666666-0000-0000-0000-0000000000e2
psql -q -v ON_ERROR_STOP=1 <<SQL >/dev/null
insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values ('$A', 'race@example.com', now(), '{"display_name":"Race"}');
insert into auth.users (id, is_anonymous) values ('$E1', true), ('$E2', true);
update public.subscriptions set plan_id = 'family' where family_id = (select family_id from public.family_members where user_id = '$A');
update public.subscription_plans set max_devices = 1 where id = 'family';       -- disposable database; restored below
select t.login('$A');
SQL
CODES=$(psql -At -v ON_ERROR_STOP=1 <<SQL
begin;
select t.login('$A') \gset
insert into public.children (family_id, name) select family_id, 'K1' from public.family_members where user_id = '$A';
insert into public.children (family_id, name) select family_id, 'K2' from public.family_members where user_id = '$A';
select pairing_code from public.create_pairing_code((select c.id from public.children c join public.family_members m on m.family_id = c.family_id where m.user_id = '$A' and c.name = 'K1'));
select pairing_code from public.create_pairing_code((select c.id from public.children c join public.family_members m on m.family_id = c.family_id where m.user_id = '$A' and c.name = 'K2'));
commit;
SQL
)
C1=$(echo "$CODES" | grep -E '^[A-Z0-9]{10}$' | sed -n 1p); C2=$(echo "$CODES" | grep -E '^[A-Z0-9]{10}$' | sed -n 2p)
[ -n "$C1" ] && [ -n "$C2" ] || { echo "FAIL: race fixture: could not create two pairing codes"; exit 1; }
OUT=$(mktemp -d)
( psql -At -v ON_ERROR_STOP=1 > "$OUT/a" 2>&1 <<SQL
begin;
select t.login('$E1') \gset
select public.redeem_pairing_code('$C1', 'PhoneA', 'android', 'P', '15', '1.0', 'race-install-aaaaaaaaaaaa') ->> 'ok';
select pg_sleep(4);
commit;
SQL
) &
sleep 1
psql -At -v ON_ERROR_STOP=1 > "$OUT/b" 2>&1 <<SQL
begin;
select t.login('$E2') \gset
select public.redeem_pairing_code('$C2', 'PhoneB', 'android', 'P', '15', '1.0', 'race-install-bbbbbbbbbbbb') ->> 'ok';
commit;
SQL
wait
OKS=$(cat "$OUT/a" "$OUT/b" | grep -c '^true$')
LIMIT_ERRS=$(cat "$OUT/a" "$OUT/b" | grep -c 'device_limit_reached')
ROWS=$(psql -At -c "select count(*) from public.devices d join public.family_members m on m.family_id = d.family_id where m.user_id = '$A' and d.status in ('pending','active')")
psql -q -c "update public.subscription_plans set max_devices = 8 where id = 'family'" >/dev/null
rm -rf "$OUT"
FAILED=0
check() { if [ "$1" = ok ]; then echo "PASS: $2"; else echo "FAIL: $2"; FAILED=1; fi; }
[ "$OKS" = "1" ] && R=ok || R=bad; check $R "race: exactly one of two simultaneous requests got the last seat (succeeded: $OKS)"
[ "$ROWS" = "1" ] && R=ok || R=bad; check $R "race: the family has at most its plan's one pending or active phone (has $ROWS)"
[ "$LIMIT_ERRS" -ge 1 ] && R=ok || R=bad; check $R "race: the loser was refused with device_limit_reached"
exit $FAILED
