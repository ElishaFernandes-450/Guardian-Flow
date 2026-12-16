-- Device connection tests: on-device confirmation, status, heartbeat, reconnection, isolation.
-- Runs after 01_security_tests.sql in the same database (re-uses schema t).
\set ON_ERROR_STOP on
set client_min_messages = notice;

create function t.pair(dev uuid, parent uuid, child uuid, nm text, replaces uuid default null, install text default null)
returns jsonb language plpgsql as $$
declare code text; r jsonb;
begin
  perform t.login(parent); select pairing_code into code from public.create_pairing_code(child, replaces); perform t.logout();
  perform t.login(dev);
  r := public.redeem_pairing_code(code, nm, 'android', 'Pixel', '15', '1.0', install);
  if (r ->> 'ok')::boolean then perform t.force_approve(); r := public.confirm_device_pairing(); end if;
  perform t.logout();
  return r;
end $$;
grant execute on function t.pair(uuid, uuid, uuid, text, uuid, text) to anon, authenticated;

do $$
declare
  pa uuid := '11111111-0000-0000-0000-00000000000a';  pb uuid := '11111111-0000-0000-0000-00000000000b';
  e1 uuid := '11111111-0000-0000-0000-0000000000e1';  e2 uuid := '11111111-0000-0000-0000-0000000000e2';
  e3 uuid := '11111111-0000-0000-0000-0000000000e3';  e4 uuid := '11111111-0000-0000-0000-0000000000e4';
  e5 uuid := '11111111-0000-0000-0000-0000000000e5';  e6 uuid := '11111111-0000-0000-0000-0000000000e6';
  e7 uuid := '11111111-0000-0000-0000-0000000000e7';  e8 uuid := '11111111-0000-0000-0000-0000000000e8';
  fa uuid; fb uuid; kid uuid; kidb uuid; code text; r jsonb; dev uuid; devb uuid; pin text; v int; ver bigint; old_dev uuid;
begin
  insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values
    (pa, 'pa@example.com', now(), '{"display_name":"Pat"}'), (pb, 'pb@example.com', now(), '{"display_name":"Quinn"}');
  insert into auth.users (id, is_anonymous) select x, true from unnest(array[e1,e2,e3,e4,e5,e6,e7,e8]) x;
  select family_id into fa from public.family_members where user_id = pa;
  select family_id into fb from public.family_members where user_id = pb;
  update public.subscriptions set plan_id = 'family' where family_id = fa;   -- max 8 devices
  perform t.login(pa); insert into public.children (family_id, name) values (fa, 'Kid') returning id into kid; perform t.logout();
  perform t.login(pb); insert into public.children (family_id, name) values (fb, 'KidB') returning id into kidb; perform t.logout();

  -- ============ A. redeeming creates a PENDING device with no access
  perform t.login(pa); select pairing_code into code from public.create_pairing_code(kid); perform t.logout();
  perform t.login(e1);
  r := public.redeem_pairing_code(code, 'Kid phone', 'android', 'Pixel 8', '15', '1.0', 'install-e1-0123456789abcdef');
  perform t.ok((r ->> 'ok')::boolean and (r ->> 'pending')::boolean, 'redeem returns a pending request, not a link');
  perform t.ok(r ->> 'child_name' = 'Kid' and r ->> 'family_name' is not null and r ->> 'pin' ~ '^[0-9]{6}$', 'child device receives who is asking (child, family, PIN) to show its consent screen');
  pin := r ->> 'pin'; dev := (r ->> 'device_id')::uuid;
  perform t.ok(t.n('select 1 from public.children') = 0, 'pending device cannot read any child profile');
  perform t.ok(t.n('select 1 from public.app_rules') = 0 and t.n('select 1 from public.schedules') = 0, 'pending device cannot read rules or schedules');
  perform t.fails(format('insert into public.locations (family_id, child_id, device_id, lat, lng) values (%L, %L, %L, 1, 1)', fa, kid, dev), 'pending device cannot write telemetry', '%row-level security%');
  perform t.fails('select public.device_heartbeat()', 'pending device cannot send heartbeats', '%device_not_active%');
  perform t.ok(t.affected(format('update public.devices set battery_level = 50 where id = %L', dev)) = 0, 'pending device cannot update its own row');
  perform t.logout();
  perform t.ok(not exists (select 1 from public.family_members where user_id = e1), 'no family membership exists before confirmation');

  perform t.login(pa);
  perform t.ok((select status from public.devices where id = dev) = 'pending' and (select pairing_pin from public.devices where id = dev) is null, 'parent sees the pending device but no PIN is stored in the clear');
  perform t.ok(public.device_connection_state('pending', null) = 'pending', 'state: pending');
  perform t.logout();
  perform t.login(pb);
  perform t.ok(t.n(format('select 1 from public.devices where id = %L', dev)) = 0, 'another family cannot see the pending device');
  perform t.fails(format('select public.revoke_device(%L)', dev), 'another family cannot cancel the pending device', '%forbidden%');
  perform t.logout();
  perform t.login(e2);
  perform t.ok(public.confirm_device_pairing() ->> 'error' = 'no_pending_pairing', 'a different device cannot confirm someone else''s request');
  perform t.logout();
  perform t.login(pa);
  perform t.fails('select public.confirm_device_pairing()', 'an adult account cannot confirm a pairing', '%device_session_required%');
  perform t.logout();

  -- ============ B. expiry of the confirmation window
  update public.devices set pending_expires_at = now() - interval '1 minute' where id = dev;
  perform t.login(e1);
  perform t.ok(public.confirm_device_pairing() ->> 'error' = 'pairing_expired', 'an expired request cannot be confirmed');
  perform t.ok(t.n('select 1 from public.children') = 0, 'still no access after an expired confirmation attempt');
  perform t.logout();
  update public.devices set pending_expires_at = now() + interval '5 minutes' where id = dev;

  -- ============ C. confirmation on the device grants access
  perform t.login(e1);
  perform t.force_approve(); r := public.confirm_device_pairing();
  perform t.ok((r ->> 'ok')::boolean and (r ->> 'child_id')::uuid = kid, 'on-device confirmation links the device');
  perform t.ok(t.n('select 1 from public.children') = 1, 'confirmed device reads only its own child');
  perform t.logout();
  perform t.ok((select status from public.devices where id = dev) = 'active' and (select pairing_pin from public.devices where id = dev) is null, 'device is active and the PIN is cleared');
  perform t.ok(exists (select 1 from public.notifications where device_id = dev and type = 'device_linked'), 'parents are notified when a device is linked');
  perform t.ok(exists (select 1 from public.audit_log where family_id = fa and action = 'device.pairing_requested') and exists (select 1 from public.audit_log where family_id = fa and action = 'device.linked'), 'request and link are both audited');
  perform t.login(e1); perform t.ok(public.confirm_device_pairing() ->> 'error' = 'no_pending_pairing', 'confirming twice does nothing'); perform t.logout();

  -- ============ D. heartbeat, last sync, status
  select settings_version into ver from public.children where id = kid;
  perform t.login(e1);
  r := public.device_heartbeat(80::smallint, '1.1', '15', 'Pixel 8', '{"usage_access":true,"notifications":true}'::jsonb, ver, false);
  perform t.ok((r ->> 'ok')::boolean and (r ->> 'settings_version')::bigint = ver, 'heartbeat returns the current settings version');
  perform t.logout();
  perform t.ok((select last_sync_at from public.devices where id = dev) is null and (select battery_level from public.devices where id = dev) = 80, 'a heartbeat alone does not claim a data sync');
  perform t.login(e1); perform public.device_heartbeat(79::smallint, null, null, null, null, ver, true); perform t.logout();
  perform t.ok((select last_sync_at from public.devices where id = dev) > now() - interval '1 minute', 'a synced heartbeat records last_sync_at');
  perform t.ok((select permissions ->> 'usage_access' from public.devices where id = dev) = 'true' and (select applied_settings_version from public.devices where id = dev) = ver, 'device reports its permissions and applied settings version');
  perform t.login(e1);
  perform t.fails('select public.device_heartbeat(150::smallint)', 'invalid battery value is rejected', '%invalid_battery%');
  perform t.fails($q$select public.device_heartbeat(null, null, null, null, ('{"x":"' || repeat('a', 2000) || '"}')::jsonb)$q$, 'oversized permissions payload is rejected', '%invalid_permissions%');
  perform t.fails(format('update public.devices set status = %L where id = %L', 'revoked', dev), 'a device cannot change its own status', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set child_id = %L where id = %L', kidb, dev), 'a device cannot change its own child', '%forbidden_column_change%');
  perform t.logout();
  perform t.login(pa);
  perform t.fails(format('update public.devices set last_sync_at = now() + interval ''1 hour'' where id = %L', dev), 'a parent cannot forge the last-sync time', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set permissions = ''{"usage_access":true}'' where id = %L', dev), 'a parent cannot forge reported permissions', '%forbidden_column_change%');
  perform t.logout();
  perform t.login(pb);
  perform t.ok(t.n(format('select 1 from public.devices where id = %L', dev)) = 0, 'another family cannot see the device, its status or last sync');
  perform t.logout();
  update public.devices set last_seen_at = now() - interval '40 minutes' where id = dev;
  perform t.ok(public.device_connection_state('active', now() - interval '5 minutes') = 'online', 'state: online');
  perform t.ok(public.device_connection_state('active', now() - interval '40 minutes') = 'delayed', 'state: delayed');
  perform t.ok(public.device_connection_state('active', now() - interval '7 hours') = 'offline' and public.device_connection_state('revoked', now()) = 'removed', 'state: offline / removed');

  -- ============ E. settings version tracking
  select settings_version into ver from public.children where id = kid;
  perform t.login(pa); update public.children set daily_limit_minutes = 90 where id = kid; perform t.logout();
  perform t.ok((select settings_version from public.children where id = kid) = ver + 1, 'changing the daily limit bumps the settings version');
  perform t.login(pa); insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (fa, kid, 'com.x', 'X', 'block'); perform t.logout();
  perform t.ok((select settings_version from public.children where id = kid) = ver + 2, 'changing an app rule bumps the settings version');
  perform t.ok((select applied_settings_version from public.devices where id = dev) < (select settings_version from public.children where id = kid), 'device is visibly behind until it reports the new version');

  -- ============ F. offline detection and recovery
  update public.devices set last_seen_at = now() - interval '7 hours' where id = dev;
  perform t.ok(public.detect_offline_devices() = 1, 'offline detection flags a silent device once');
  perform t.ok(public.detect_offline_devices() = 0, 'and does not repeat the notification');
  perform t.ok(exists (select 1 from public.notifications where device_id = dev and type = 'device_offline'), 'parents get a device-offline notification');
  perform t.login(pa); perform t.fails('select public.detect_offline_devices()', 'clients cannot run offline detection', '%permission denied%'); perform t.logout();
  perform t.login(e1); perform public.device_heartbeat(70::smallint); perform t.logout();
  perform t.ok(exists (select 1 from public.notifications where device_id = dev and type = 'device_online') and (select offline_notified_at from public.devices where id = dev) is null, 'coming back online notifies and re-arms detection');

  -- ============ G. decline on the device
  perform t.login(pa); select pairing_code into code from public.create_pairing_code(kid); perform t.logout();
  perform t.login(e2);
  r := public.redeem_pairing_code(code, 'Unwanted', 'android');
  perform t.ok((r ->> 'pending')::boolean, 'second device requests a link');
  r := public.decline_device_pairing();
  perform t.ok((r ->> 'ok')::boolean, 'child can decline');
  perform t.logout();
  perform t.ok(not exists (select 1 from public.devices where name = 'Unwanted') and not exists (select 1 from auth.users where id = e2), 'declined request leaves no device and ends the anonymous session');
  perform t.ok(exists (select 1 from public.notifications where family_id = fa and type = 'device_pairing_declined'), 'parents are told the request was declined');
  insert into auth.users (id, is_anonymous) values (e2, true);
  perform t.login(e2); perform t.ok((public.redeem_pairing_code(code, 'Retry', 'android') ->> 'ok')::boolean is false, 'a declined request''s code cannot be reused'); perform t.logout();

  -- ============ H. parent cancels a pending request
  perform t.login(pa); select pairing_code into code from public.create_pairing_code(kid); perform t.logout();
  perform t.login(e3); r := public.redeem_pairing_code(code, 'Cancel me', 'android'); perform t.logout();
  devb := (r ->> 'device_id')::uuid;
  perform t.login(pa); perform public.revoke_device(devb); perform t.logout();
  perform t.ok(not exists (select 1 from public.devices where id = devb) and not exists (select 1 from auth.users where id = e3), 'parent can cancel a pending request');

  -- ============ I. multiple devices per child
  perform t.ok((t.pair(e4, pa, kid, 'Tablet') ->> 'ok')::boolean, 'second device confirmed');
  perform t.ok((t.pair(e5, pa, kid, 'Old laptop') ->> 'ok')::boolean, 'third device confirmed');
  perform t.ok((select count(*) from public.devices where child_id = kid and status = 'active') = 3, 'a child can have several active devices');

  -- ============ J. reconnection
  select id into old_dev from public.devices where auth_user_id = e5;
  perform t.login(pb); perform t.fails(format('select public.create_pairing_code(%L, %L)', kidb, old_dev), 'cannot reconnect another family''s device', '%forbidden%'); perform t.logout();
  perform t.login(pa); perform t.fails(format('select public.create_pairing_code(%L, %L)', kid, gen_random_uuid()), 'cannot name a nonexistent device as the one to replace', '%forbidden%'); perform t.logout();
  r := t.pair(e6, pa, kid, 'Laptop again', old_dev);
  perform t.ok((r ->> 'ok')::boolean, 'reconnection pairs a replacement');
  perform t.ok((select status from public.devices where id = old_dev) = 'revoked' and not exists (select 1 from auth.users where id = e5), 'the replaced device record is revoked and its login destroyed');
  perform t.ok((select count(*) from public.devices where child_id = kid and status = 'active') = 3, 'device count is unchanged after reconnection');

  -- reinstall: same install id replaces the earlier record without parent action
  perform t.ok((t.pair(e7, pa, kid, 'Reinstalled phone', null, 'install-e1-0123456789abcdef') ->> 'ok')::boolean, 'reinstalled app pairs again');
  perform t.ok((select status from public.devices where id = dev) = 'revoked' and not exists (select 1 from auth.users where id = e1), 'a reinstall supersedes the old record for the same install');

  -- ============ K. pending requests hold a seat; plan limit
  insert into auth.users (id, is_anonymous) values ('11111111-0000-0000-0000-0000000000f1', true), ('11111111-0000-0000-0000-0000000000f2', true);
  perform t.login(pb); select pairing_code into code from public.create_pairing_code(kidb); perform t.logout();
  perform t.login(e8); r := public.redeem_pairing_code(code, 'B1', 'android'); perform t.logout();
  perform t.ok((r ->> 'ok')::boolean, 'free plan: first request accepted (still pending)');
  perform t.ok((t.pair('11111111-0000-0000-0000-0000000000f1', pb, kidb, 'B2') ->> 'ok')::boolean, 'free plan: second device confirmed');
  perform t.login(pb); select pairing_code into code from public.create_pairing_code(kidb); perform t.logout();
  perform t.login('11111111-0000-0000-0000-0000000000f2'); r := public.redeem_pairing_code(code, 'B3', 'android'); perform t.logout();
  perform t.ok(r ->> 'error' = 'device_limit_reached', 'an unconfirmed request holds a seat against the plan limit');

  raise notice '=== DEVICE CONNECTION TESTS PASSED ===';
end $$;
