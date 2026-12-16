-- What a child's phone and a parent may change on a device row (guard_device_update, 0006), including the 0010 approval columns.
-- Runs after 01-06 in the same database (re-uses schema t). Synthetic data only.
\set ON_ERROR_STOP on
set client_min_messages = notice;

do $$
declare
  pa uuid := 'cdcdcdcd-0000-0000-0000-00000000000a';
  e1 uuid := 'cdcdcdcd-0000-0000-0000-0000000000e1';   -- the active phone
  e2 uuid := 'cdcdcdcd-0000-0000-0000-0000000000e2';   -- a phone still waiting for approval
  fa uuid; kid uuid; kid2 uuid; code text; r jsonb; dev uuid; dev2 uuid; pin text; n bigint;
begin
  insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values (pa, 'g-self@example.com', now(), '{"display_name":"Ines"}');
  insert into auth.users (id, is_anonymous) select x, true from unnest(array[e1, e2]) x;
  select family_id into fa from public.family_members where user_id = pa;
  update public.subscriptions set plan_id = 'family' where family_id = fa;
  perform t.login(pa);
  insert into public.children (family_id, name) values (fa, 'SelfKid') returning id into kid;
  insert into public.children (family_id, name) values (fa, 'OtherKid') returning id into kid2;
  select pairing_code into code from public.create_pairing_code(kid);
  perform t.logout();

  -- bring phone 1 to "active" through the real approval path
  perform t.login(e1);
  r := public.redeem_pairing_code(code, 'Phone One', 'android', 'Pixel', '15', '1.0', 'install-id-for-phone-one-0001');
  pin := r ->> 'pin'; dev := (r ->> 'device_id')::uuid;
  perform t.logout();
  perform t.login(pa); r := public.approve_device_pairing(dev, pin); perform t.logout();
  perform t.login(e1); r := public.confirm_device_pairing(); perform t.logout();
  perform t.ok((select status from public.devices where id = dev) = 'active', 'J0 setup: phone one is active');

  -- ===== J. an ACTIVE phone may report telemetry and nothing else
  perform t.login(e1);
  perform t.ok(t.affected(format('update public.devices set battery_level = 55, app_version = ''1.1'' where id = %L', dev)) = 1, 'J1 the phone can report battery and app version');
  perform t.fails(format('update public.devices set approved_by = %L where id = %L', e1, dev), 'J2 the phone cannot write approved_by', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set approved_at = null where id = %L', dev), 'J3 the phone cannot clear approved_at', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set status = ''revoked'' where id = %L', dev), 'J4 the phone cannot change its own status', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set child_id = %L where id = %L', kid2, dev), 'J5 the phone cannot move itself to another child', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set install_id = ''something-else-entirely-1234'' where id = %L', dev), 'J6 the phone cannot change its install_id after joining', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set family_id = gen_random_uuid() where id = %L', dev), 'J7 the phone cannot change its family', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set auth_user_id = %L where id = %L', pa, dev), 'J8 the phone cannot hand its row to another account', '%forbidden_column_change%');
  perform t.fails(format('delete from public.devices where id = %L', dev), 'J9 the phone cannot delete its own row', '%permission denied%');
  perform t.logout();

  -- ===== K. a parent may only rename
  perform t.login(pa);
  perform t.ok(t.affected(format('update public.devices set name = ''Renamed phone'' where id = %L', dev)) = 1, 'K1 a parent can rename a device');
  perform t.fails(format('update public.devices set status = ''revoked'' where id = %L', dev), 'K2 a parent cannot set status directly', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set approved_at = now() - interval ''1 day'', approved_by = %L where id = %L', e1, dev), 'K3 a parent cannot write approval columns directly', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set child_id = %L where id = %L', kid2, dev), 'K4 a parent cannot move a device to another child directly', '%forbidden_column_change%');
  perform t.fails(format('delete from public.devices where id = %L', dev), 'K5 a parent cannot delete a device row directly (only through the app functions)', '%permission denied%');
  perform t.logout();

  -- ===== L. a phone that is still waiting cannot change anything at all
  perform t.login(pa); select pairing_code into code from public.create_pairing_code(kid); perform t.logout();
  perform t.login(e2); r := public.redeem_pairing_code(code, 'Phone Two', 'android'); dev2 := (r ->> 'device_id')::uuid; perform t.logout();
  perform t.login(e2);
  n := t.affected(format('update public.devices set battery_level = 10 where id = %L', dev2));
  perform t.logout();
  perform t.ok(n = 0, 'L1 a pending phone cannot update its row (the row is invisible to updates until it is active)');
  perform t.login(e2);
  n := t.affected(format('update public.devices set approved_at = now(), approved_by = %L where id = %L', pa, dev2));
  perform t.logout();
  perform t.ok(n = 0, 'L2 a pending phone cannot approve itself (no row is changed)');
  perform t.ok((select approved_at from public.devices where id = dev2) is null, 'L3 phone two is still unapproved after the attempt');

  raise notice 'PASS: device self-update suite complete';
end $$;
