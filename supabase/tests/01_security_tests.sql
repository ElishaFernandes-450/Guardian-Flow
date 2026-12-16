-- =============================================================================
-- Guardian Flow — security & RBAC test suite (plain SQL, run with psql).
-- Requires 00_supabase_stub.sql (local harness) or a Supabase local stack
-- (`supabase start`) and all migrations applied. Any failed assertion aborts
-- with "FAIL: ...". Each passing assertion prints "PASS: ...".
-- =============================================================================
\set ON_ERROR_STOP on
set client_min_messages = notice;

create schema t;
grant usage on schema t to anon, authenticated;

create function t.login(uid uuid) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', jsonb_build_object('sub', uid, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;
create function t.login_session(uid uuid, sid uuid) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', jsonb_build_object('sub', uid, 'role', 'authenticated', 'session_id', sid)::text, true);
  execute 'set local role authenticated';
end $$;
create function t.login_anon_role() returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', '', true);
  execute 'set local role anon';
end $$;
create function t.logout() returns void language plpgsql as $$
begin execute 'reset role'; perform set_config('request.jwt.claims', '', true); end $$;
create function t.ok(c boolean, label text) returns void language plpgsql as $$
begin
  if c is not true then raise exception 'FAIL: %', label; end if;
  raise notice 'PASS: %', label;
end $$;
create function t.fails(p_sql text, label text, p_like text default '%') returns void language plpgsql as $$
begin
  begin
    execute p_sql;
  exception when others then
    if sqlerrm like p_like then raise notice 'PASS: %', label; return; end if;
    raise exception 'FAIL: % — wrong error: %', label, sqlerrm;
  end;
  raise exception 'FAIL: % — statement succeeded but must be refused', label;
end $$;
create function t.n(p_sql text) returns bigint language plpgsql as $$
declare r bigint; begin execute 'select count(*) from (' || p_sql || ') q' into r; return r; end $$;
create function t.affected(p_sql text) returns bigint language plpgsql as $$
declare r bigint; begin execute p_sql; get diagnostics r = row_count; return r; end $$;
-- Test-only: approve every pending phone as if a parent had typed the PIN (guardian approval is tested for real in 06).
create function t.force_approve() returns void language sql security definer set search_path = '' as $f$
  update public.devices d set approved_at = now(),
    approved_by = (select fm.user_id from public.family_members fm where fm.family_id = d.family_id and fm.role in ('admin','parent') order by fm.created_at limit 1)
   where d.status = 'pending' and d.approved_at is null;
$f$;
grant execute on all functions in schema t to anon, authenticated;

do $$
declare
  ua uuid := '00000000-0000-0000-0000-00000000000a';   -- family A administrator
  ub uuid := '00000000-0000-0000-0000-00000000000b';   -- family B administrator
  uc uuid := '00000000-0000-0000-0000-00000000000c';   -- UNVERIFIED adult with their own family
  up uuid := '00000000-0000-0000-0000-00000000000d';   -- invited co-parent
  ux uuid := '00000000-0000-0000-0000-00000000000e';   -- verified stranger
  d1 uuid := '00000000-0000-0000-0000-0000000000d1';   -- anonymous child-device accounts
  d2 uuid := '00000000-0000-0000-0000-0000000000d2';   --   d1 = Mia's phone, d2 = brute-forcer, d6 = Leo's tablet
  d3 uuid := '00000000-0000-0000-0000-0000000000d3';   --   d3/d4/d5 = family B devices
  d4 uuid := '00000000-0000-0000-0000-0000000000d4';
  d5 uuid := '00000000-0000-0000-0000-0000000000d5';
  d6 uuid := '00000000-0000-0000-0000-0000000000d6';
  fa uuid; fb uuid; fc uuid; mia uuid; leo uuid; zed uuid; hid uuid;
  r jsonb; code text; dev1 uuid; dev6 uuid; inv_token text; inv_id uuid; n bigint; third uuid;
  sid_cur uuid := gen_random_uuid(); sid_other uuid := gen_random_uuid(); sid_b uuid := gen_random_uuid();
  ctx jsonb;
begin
  -- ========================================================= 1. sign-up provisioning
  insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values
    (ua, 'a@example.com', now(), '{"display_name":"Alice","family_name":"The As"}'),
    (ub, 'b@example.com', now(), '{"display_name":"Bob"}'),
    (uc, 'c@example.com', null,  '{"display_name":"Carol"}'),
    (ux, 'x@example.com', now(), '{"display_name":"Xavier"}');
  insert into auth.users (id, is_anonymous) values (d1,true),(d2,true),(d3,true),(d4,true),(d5,true),(d6,true);

  select family_id into fa from public.family_members where user_id = ua;
  select family_id into fb from public.family_members where user_id = ub;
  select family_id into fc from public.family_members where user_id = uc;
  perform t.ok(fa is not null and fb is not null and fa <> fb, 'sign-up creates a separate family per adult');
  perform t.ok((select role from public.family_members where user_id = ua) = 'admin', 'first adult becomes family administrator');
  perform t.ok((select name from public.families where id = fa) = 'The As', 'family name comes from sign-up metadata');
  perform t.ok((select plan_id from public.subscriptions where family_id = fa) = 'free', 'new family starts on the free plan');
  perform t.ok(exists (select 1 from public.notification_preferences where user_id = ua), 'notification preferences created at sign-up');
  perform t.ok(not exists (select 1 from public.profiles where id in (d1,d2,d3,d4,d5,d6)), 'anonymous child-device accounts get no profile');
  perform t.ok(not exists (select 1 from public.family_members where user_id in (d1,d2)), 'anonymous accounts have no family until paired');

  perform t.login(ua);
  ctx := public.get_my_context();
  perform t.ok(ctx ->> 'role' = 'admin' and (ctx ->> 'family_id')::uuid = fa and (ctx ->> 'email_verified')::boolean, 'get_my_context reports role, family and verification');
  perform t.logout();

  -- ============================================== 2. plan limits + cross-family isolation
  perform t.login(ua);
  insert into public.children (family_id, name) values (fa, 'Mia') returning id into mia;
  perform t.fails(format('insert into public.children (family_id, name) values (%L, ''Leo'')', fa), 'free plan caps the number of children', '%child_limit_reached%');
  perform t.logout();
  update public.subscriptions set plan_id = 'family' where family_id = fa;      -- stand-in for a payment webhook
  perform t.login(ua);
  insert into public.children (family_id, name) values (fa, 'Leo') returning id into leo;
  perform t.ok(t.n('select 1 from public.children') = 2, 'admin A sees both of family A''s children');
  perform t.fails(format('insert into public.children (family_id, name) values (%L, ''Intruder'')', fb), 'admin A cannot create a child inside family B', '%row-level security%');
  perform t.fails(format('insert into public.children (family_id, name, birth_date) values (%L, ''Future'', current_date + 1)', fa), 'birth date in the future is rejected', '%birth_date_in_future%');
  perform t.logout();

  perform t.login(ub);
  insert into public.children (family_id, name) values (fb, 'Zed') returning id into zed;
  perform t.ok(t.n('select 1 from public.children') = 1, 'admin B sees only family B''s child');
  perform t.ok(t.n('select 1 from public.families') = 1, 'admin B sees only their own family');
  perform t.logout();

  perform t.login(ua);
  perform t.ok(t.n($q$select 1 from public.children where name = 'Zed'$q$) = 0, 'admin A cannot read family B''s child');
  perform t.ok(t.affected($q$update public.children set name = 'Hacked' where name = 'Zed'$q$) = 0, 'admin A cannot update family B''s child');
  perform t.ok(t.affected($q$delete from public.children where name = 'Zed'$q$) = 0, 'admin A cannot delete family B''s child');
  perform t.fails(format('update public.children set family_id = %L where id = %L', fb, mia), 're-pointing a row to another family is refused', '%immutable%');
  perform t.ok(t.n('select 1 from public.family_members') = 1, 'admin A sees only own family''s members');
  perform t.ok(t.n('select 1 from public.subscriptions') = 1, 'admin A sees only own subscription');
  perform t.ok(t.n('select 1 from public.audit_log') > 0, 'admin can read the family audit log');
  perform t.logout();

  -- ================================================== 3. e-mail verification gating
  insert into public.children (family_id, name) values (fc, 'Hidden') returning id into hid;
  perform t.login(uc);
  perform t.ok(t.n('select 1 from public.children') = 0, 'UNVERIFIED adult cannot read even their own family''s children');
  perform t.ok(t.n('select 1 from public.families') = 0, 'UNVERIFIED adult cannot read their family');
  perform t.fails(format('insert into public.children (family_id, name) values (%L, ''X'')', fc), 'UNVERIFIED adult cannot create children', '%row-level security%');
  perform t.fails(format('select public.create_pairing_code(%L)', hid), 'UNVERIFIED adult cannot issue pairing codes', '%forbidden%');
  perform t.logout();

  -- ============================================================ 4. secure device pairing
  perform t.login(ua);
  select pairing_code into code from public.create_pairing_code(mia);
  perform t.ok(char_length(code) = 10, 'pairing code is 10 characters');
  perform t.ok(t.n('select 1 from public.device_pairing_codes') = 1, 'admin sees pairing-code metadata');
  perform t.fails('select code_hash from public.device_pairing_codes', 'code hash column is not readable by clients', '%permission denied%');
  perform t.fails(format('select public.redeem_pairing_code(%L, ''x'', ''android'')', code), 'an adult account cannot redeem a pairing code', '%device_session_required%');
  perform t.logout();
  perform t.ok(not exists (select 1 from public.device_pairing_codes where code_hash = code), 'plaintext code is not stored');

  perform t.login(ub);
  perform t.fails(format('select public.create_pairing_code(%L)', mia), 'admin B cannot issue a code for family A''s child', '%forbidden%');
  perform t.logout();
  perform t.login(ux);
  perform t.fails(format('select public.create_pairing_code(%L)', mia), 'verified stranger cannot issue a code for family A''s child', '%forbidden%');
  perform t.logout();

  perform t.login(d1);
  r := public.redeem_pairing_code('WRONGCODE1', 'Mia phone', 'android');
  perform t.ok((r ->> 'ok')::boolean is false and r ->> 'error' = 'invalid_or_expired_code', 'wrong code is rejected');
  r := public.redeem_pairing_code(lower(substr(code,1,5) || '-' || substr(code,6)), 'Mia phone', 'android', 'Pixel 8', '15', '1.0.0'); perform t.force_approve(); r := public.confirm_device_pairing();
  perform t.ok((r ->> 'ok')::boolean is true and (r ->> 'child_id')::uuid = mia, 'valid code (lower-case, dashed) links the device to Mia');
  perform t.fails(format('select public.redeem_pairing_code(%L, ''again'', ''android'')', code), 'an already-linked device session cannot pair again', '%already_linked%');
  perform t.logout();
  select id into dev1 from public.devices where auth_user_id = d1;

  perform t.login(d2);
  r := public.redeem_pairing_code(code, 'Other phone', 'android');
  perform t.ok((r ->> 'ok')::boolean is false, 'a pairing code is single-use');
  perform t.logout();

  perform t.login(ua);
  select pairing_code into code from public.create_pairing_code(leo);
  perform t.logout();
  perform t.login(d2);
  for i in 1..7 loop perform public.redeem_pairing_code('BADCODE' || i || 'XX', 'x', 'android'); end loop;
  r := public.redeem_pairing_code(code, 'Brute forcer', 'android');
  perform t.ok(r ->> 'error' = 'too_many_attempts', 'repeated wrong guesses lock the session out, even for a valid code');
  perform t.logout();

  update public.device_pairing_codes set expires_at = now() - interval '1 minute' where child_id = leo;
  perform t.login(d6);
  r := public.redeem_pairing_code(code, 'Leo tablet', 'ios'); perform t.force_approve(); r := public.confirm_device_pairing();
  perform t.ok((r ->> 'ok')::boolean is false, 'an expired pairing code is rejected');
  perform t.logout();
  perform t.login(ua);
  select pairing_code into code from public.create_pairing_code(leo);
  perform t.logout();
  perform t.login(d6);
  r := public.redeem_pairing_code(code, 'Leo tablet', 'ios');
  perform t.ok((r ->> 'ok')::boolean is true, 'fresh code links a second device (to a second child)');
  perform t.logout();
  select id into dev6 from public.devices where auth_user_id = d6;

  -- add a second device for Mia (multiple devices per child)
  perform t.login(ua);
  select pairing_code into code from public.create_pairing_code(mia);
  perform t.logout();
  insert into auth.users (id, is_anonymous) values ('00000000-0000-0000-0000-0000000000d7', true);
  perform t.login('00000000-0000-0000-0000-0000000000d7');
  r := public.redeem_pairing_code(code, 'Mia tablet', 'android'); perform t.force_approve(); r := public.confirm_device_pairing();
  perform t.ok((r ->> 'ok')::boolean is true, 'a child can have several devices');
  perform t.logout();
  perform t.ok((select count(*) from public.devices where child_id = mia and status = 'active') = 2, 'Mia now has two active devices');

  -- ============================================ 5. a child sees only its own permitted data
  perform t.login(ua);
  insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (fa, mia, 'com.game', 'Game', 'block'), (fa, leo, 'com.other', 'Other', 'block');
  insert into public.web_filter_rules (family_id, child_id, domain, action) values (fa, null, 'bad.example.com', 'block'), (fa, leo, 'leo-only.example.com', 'block');
  insert into public.schedules (family_id, child_id, name, days, start_time, end_time) values (fa, mia, 'Bedtime', '{0,1,2,3,4,5,6}', '21:00', '07:00'), (fa, leo, 'Leo bedtime', '{1}', '20:00', '07:00');
  insert into public.geofences (family_id, child_id, name, lat, lng, radius_m) values (fa, leo, 'Leo school', 19.2, 72.9, 200);
  perform t.logout();

  perform t.login(d1);
  ctx := public.get_my_context();
  perform t.ok(ctx ->> 'role' = 'child' and (ctx ->> 'child_id')::uuid = mia, 'child device context shows role=child bound to Mia');
  perform t.ok(t.n('select 1 from public.children') = 1 and (select name from public.children) = 'Mia', 'child sees only its own profile (not Leo)');
  perform t.ok(t.n('select 1 from public.families') = 0, 'child cannot read the family row');
  perform t.ok(t.n('select 1 from public.family_members') = 1, 'child sees only its own membership row');
  perform t.ok(t.n('select 1 from public.profiles') = 0, 'child cannot read adult profiles');
  perform t.ok(t.n('select 1 from public.subscriptions') = 0, 'child cannot read the subscription');
  perform t.ok(t.n('select 1 from public.notifications') = 0, 'child cannot read parent notifications');
  perform t.ok(t.n('select 1 from public.audit_log') = 0, 'child cannot read the audit log');
  perform t.ok(t.n('select 1 from public.device_pairing_codes') = 0, 'child cannot see pairing codes');
  perform t.ok(t.n('select 1 from public.family_invites') = 0, 'child cannot see invitations');
  perform t.ok(t.n('select 1 from public.devices') = 1, 'child sees only its own device (not sibling devices)');
  perform t.ok(t.n('select 1 from public.app_rules') = 1, 'child sees only its own app rules');
  perform t.ok(t.n('select 1 from public.web_filter_rules') = 1, 'child sees family-wide web rules but not a sibling''s');
  perform t.ok(t.n('select 1 from public.schedules') = 1, 'child sees only its own schedule');
  perform t.ok(t.n('select 1 from public.geofences') = 0, 'child does not see a sibling''s geofence');
  perform t.fails(format('insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (%L, %L, ''a.b'', ''A'', ''allow'')', fa, mia), 'child cannot write app rules', '%row-level security%');
  perform t.ok(t.affected('update public.children set daily_limit_minutes = 999') = 0, 'child cannot edit its profile / limits');
  perform t.ok(t.affected('delete from public.children') = 0, 'child cannot delete profiles');
  perform t.ok(t.affected('update public.schedules set enabled = false') = 0, 'child cannot disable schedules');
  perform t.fails(format('select public.create_pairing_code(%L)', mia), 'child cannot mint pairing codes', '%forbidden%');
  perform t.fails(format('select public.revoke_device(%L)', dev1), 'child cannot revoke devices', '%forbidden%');
  perform t.fails(format('select public.create_family_invite(%L, %L)', 'z@example.com', 'parent'), 'child cannot invite adults', '%forbidden%');
  perform t.fails($q$select public.delete_my_account('x')$q$, 'child device account cannot self-delete via account deletion', '%not_allowed%');
  perform t.fails('select public.switch_to_free_plan()', 'child cannot touch the subscription', '%forbidden%');

  -- own telemetry
  insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, category, seconds)
    values (fa, mia, dev1, current_date, 'com.game', 'Game', 'games', 1200);
  perform t.ok(t.affected('update public.app_usage_daily set seconds = 1500') = 1, 'device can update its own usage rows');
  insert into public.installed_apps (family_id, child_id, device_id, package_id, name, category) values (fa, mia, dev1, 'com.game', 'Game', 'games');
  perform t.fails(format('insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (%L, %L, %L, current_date, ''x.y'', ''X'', 10)', fa, leo, dev6),
                  'device cannot write usage for a sibling''s device', '%row-level security%');
  perform t.fails(format('insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (%L, %L, %L, current_date, ''x.y'', ''X'', 10)', fa, mia, dev6),
                  'device cannot write usage attributed to another device', '%row-level security%');
  perform t.fails(format('insert into public.locations (family_id, child_id, device_id, lat, lng) values (%L, %L, %L, 19.1, 72.8)', fa, mia, dev1),
                  'location upload refused while sharing is disabled for the child', '%row-level security%');
  perform t.logout();

  perform t.login(ua);
  update public.children set location_sharing_enabled = true where id = mia;
  perform t.logout();
  perform t.login(d1);
  insert into public.locations (family_id, child_id, device_id, lat, lng, accuracy_m) values (fa, mia, dev1, 19.1, 72.8, 12);
  perform t.ok(t.n('select 1 from public.locations') = 1, 'location upload accepted once the parent enables sharing');
  perform t.fails(format('insert into public.locations (family_id, child_id, device_id, lat, lng) values (%L, %L, %L, 19.1, 72.8)', fa, leo, dev6),
                  'device cannot upload a location for a sibling''s device', '%row-level security%');
  perform t.fails(format('update public.devices set name = ''renamed'' where id = %L', dev1), 'child device cannot rename itself', '%forbidden_column_change%');
  perform t.fails(format('update public.devices set status = ''active'', child_id = %L where id = %L', leo, dev1), 'child device cannot re-assign itself to a sibling', '%forbidden_column_change%');
  perform t.ok(t.affected(format('update public.devices set battery_level = 55, last_seen_at = now() where id = %L', dev1)) = 1, 'device can report battery / heartbeat');
  perform t.ok(t.affected(format('update public.devices set battery_level = 10 where id = %L', dev6)) = 0, 'device cannot update a sibling''s device row');
  perform t.ok(t.affected(format($q$insert into public.notifications (family_id, child_id, device_id, type, title) values (%L, %L, %L, 'device_event', 'Battery low')$q$, fa, mia, dev1)) = 1, 'device can raise a notification');
  perform t.fails(format($q$insert into public.notifications (family_id, child_id, device_id, type, title) values (%L, %L, %L, 'device_linked', 'Spoof')$q$, fa, mia, dev1), 'device cannot forge system notification types', '%row-level security%');
  perform t.fails(format($q$insert into public.notifications (family_id, child_id, device_id, type, title) values (%L, %L, %L, 'device_event', 'Spoof')$q$, fa, leo, dev6), 'device cannot raise notifications as a sibling', '%row-level security%');
  perform t.logout();

  -- ============================================================ 6. device commands
  perform t.login(ua);
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, mia, dev1, 'lock', ua), (fa, leo, dev6, 'lock', ua);
  perform t.fails(format('insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (%L, %L, %L, ''lock'', %L)', fa, mia, dev1, ub), 'commands cannot be attributed to another user', '%row-level security%');
  perform t.logout();
  perform t.login(d1);
  perform t.ok(t.n('select 1 from public.device_commands') = 1, 'device sees only commands addressed to it');
  perform t.ok(t.affected($q$update public.device_commands set status = 'completed'$q$) = 1, 'device can acknowledge its command');
  perform t.fails($q$update public.device_commands set command = 'unlock'$q$, 'device cannot alter the command itself', '%forbidden_column_change%');
  perform t.fails($q$insert into public.device_commands (family_id, child_id, device_id, command) values (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 'lock')$q$, 'device cannot issue commands', '%row-level security%');
  perform t.logout();

  -- ====================================== 7. invitations, parents, role-based access
  perform t.login(ua);
  select invite_id, invite_token into inv_id, inv_token from public.create_family_invite('  P@Example.com ', 'parent');
  perform t.ok(t.n('select 1 from public.family_invites') = 1, 'admin can see pending invitations');
  perform t.fails('select token_hash from public.family_invites', 'invite token hash is not readable by clients', '%permission denied%');
  perform t.fails($q$select public.create_family_invite('not-an-email', 'parent')$q$, 'invalid e-mail rejected', '%invalid_email%');
  perform t.fails($q$select public.create_family_invite('a@example.com', 'parent')$q$, 'cannot invite someone already in the family', '%already_member%');
  perform t.fails($q$select public.create_family_invite('q@example.com', 'child')$q$, 'children cannot be invited as adults', '%invalid_role%');
  perform t.logout();
  perform t.ok(not exists (select 1 from public.family_invites where token_hash = inv_token), 'plaintext invite token is not stored');

  -- invited person registers through the invite link: no personal family is created
  insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data)
    values (up, 'p@example.com', null, jsonb_build_object('display_name', 'Pat', 'invite_token', inv_token));
  perform t.ok(not exists (select 1 from public.family_members where user_id = up), 'invite sign-up does not create a separate family');
  perform t.login(up);
  perform t.fails(format('select public.accept_family_invite(%L)', inv_token), 'unverified e-mail cannot accept an invitation', '%email_not_verified%');
  perform t.logout();
  update auth.users set email_confirmed_at = now() where id = up;
  perform t.login(up);
  perform t.fails($q$select public.accept_family_invite('deadbeef')$q$, 'wrong invite token rejected', '%invalid_or_expired_invite%');
  perform t.logout();
  perform t.login(ux);
  perform t.fails(format('select public.accept_family_invite(%L)', inv_token), 'a leaked invite link is useless to a different e-mail', '%invite_email_mismatch%');
  perform t.logout();
  perform t.login(up);
  perform t.ok(public.accept_family_invite(inv_token) = fa, 'verified, matching invitee joins the family');
  perform t.fails(format('select public.accept_family_invite(%L)', inv_token), 'an invitation is single-use', '%invalid_or_expired_invite%');
  perform t.logout();
  perform t.ok((select role from public.family_members where user_id = up) = 'parent', 'invitee has the parent role');

  perform t.login(up);   -- ---- parent capabilities and limits
  perform t.ok(t.n('select 1 from public.children') = 2, 'parent sees the family''s children');
  perform t.ok(t.n('select 1 from public.devices') = 3, 'parent sees all family devices');
  perform t.ok(t.n('select 1 from public.locations') = 1, 'parent can read location history');
  perform t.ok(t.n('select 1 from public.notifications') >= 1, 'parent can read notifications');
  insert into public.children (family_id, name) values (fa, 'Third') returning id into third;
  perform t.ok(t.affected(format('update public.children set daily_limit_minutes = 120 where id = %L', third)) = 1, 'parent can edit a child profile');
  perform t.ok(t.affected(format('delete from public.children where id = %L', third)) = 0, 'parent cannot delete a child profile (admin only)');
  perform t.ok(t.n('select 1 from public.profiles where id = ' || quote_literal(ua)) = 1, 'parent can see the administrator''s profile');
  perform t.ok(t.n('select 1 from public.audit_log') = 0, 'parent cannot read the audit log');
  perform t.ok(t.n('select 1 from public.family_invites') = 0, 'parent cannot see invitations');
  perform t.ok(t.affected($q$update public.families set name = 'Renamed'$q$) = 0, 'parent cannot rename the family');
  perform t.ok(t.affected('delete from public.locations') = 0, 'parent cannot purge location history');
  perform t.fails($q$select public.create_family_invite('z@example.com', 'parent')$q$, 'parent cannot invite', '%forbidden%');
  perform t.fails(format('select public.set_member_role(%L, ''admin'')', up), 'parent cannot promote themselves', '%forbidden%');
  perform t.fails(format('select public.remove_member(%L)', ua), 'parent cannot remove members', '%forbidden%');
  perform t.fails($q$select public.delete_family('The As')$q$, 'parent cannot delete the family', '%forbidden%');
  perform t.fails('select public.switch_to_free_plan()', 'parent cannot change the subscription', '%forbidden%');
  perform t.logout();

  perform t.login(ub);
  perform t.ok(t.n('select 1 from public.profiles where id = ' || quote_literal(up)) = 0, 'another family cannot see Pat''s profile');
  perform t.logout();

  perform t.login(ua);   -- ---- administrator capabilities and the last-admin invariant
  perform t.ok(t.n('select 1 from public.family_members where role <> ''child''') = 2, 'administrator sees both adults');
  perform t.fails(format('select public.set_member_role(%L, ''parent'')', ua), 'the only administrator cannot demote themselves', '%last_admin%');
  perform t.fails('select public.leave_family()', 'the only administrator cannot leave the family', '%last_admin%');
  perform t.fails(format('select public.remove_member(%L)', ua), 'removing yourself goes through leave_family', '%use_leave_family%');
  perform t.fails(format('select public.remove_member(%L)', d1), 'child device accounts cannot be removed as members', '%member_not_found%');
  perform public.set_member_role(up, 'admin');
  perform public.set_member_role(ua, 'parent');
  perform t.logout();
  perform t.login(up);
  perform public.set_member_role(ua, 'admin');
  perform public.set_member_role(up, 'parent');
  perform t.logout();
  perform t.ok((select role from public.family_members where user_id = ua) = 'admin' and (select role from public.family_members where user_id = up) = 'parent', 'administrator role can be transferred and restored safely');
  perform t.login(ua);
  perform t.ok(t.affected('delete from public.locations') = 1, 'administrator can purge location history');
  select invite_id into inv_id from public.create_family_invite('later@example.com', 'parent');
  perform public.revoke_family_invite(inv_id);
  perform t.ok((select revoked_at is not null from public.family_invites where id = inv_id), 'administrator can revoke an invitation');
  perform t.logout();

  -- ======================================================== 8. privileges & direct DML
  perform t.login(ua);
  perform t.fails('select * from public.pairing_attempts', 'pairing_attempts is invisible to clients', '%permission denied%');
  perform t.fails(format('insert into public.devices (family_id, child_id, name, platform) values (%L, %L, ''Fake'', ''android'')', fa, mia), 'devices cannot be inserted directly (only via pairing)', '%permission denied%');
  perform t.fails(format('insert into public.family_members (family_id, user_id, role) values (%L, %L, ''admin'')', fa, ux), 'memberships cannot be inserted directly', '%permission denied%');
  perform t.fails(format('update public.family_members set role = ''admin'' where user_id = %L', up), 'memberships cannot be updated directly', '%permission denied%');
  perform t.fails($q$update public.subscriptions set plan_id = 'premium'$q$, 'clients cannot self-upgrade the subscription', '%permission denied%');
  perform t.fails($q$insert into public.audit_log (action) values ('forged')$q$, 'audit log cannot be forged', '%permission denied%');
  perform t.fails($q$update public.subscription_plans set price_monthly = 0$q$, 'plans cannot be edited by clients', '%permission denied%');
  perform t.fails(format('update public.profiles set id = %L where id = %L', ux, ua), 'profile id is not updatable', '%permission denied%');
  perform t.fails(format('select public._purge_family(%L)', fb), 'internal purge function is not callable', '%permission denied%');
  perform t.fails($q$select public.log_audit(null, 'x', 'y', 'z')$q$, 'internal audit writer is not callable', '%permission denied%');
  perform t.logout();
  perform t.login_anon_role();
  perform t.fails('select * from public.children', 'anon role has no table access', '%permission denied%');
  perform t.fails('select * from public.subscription_plans', 'anon role cannot read plans', '%permission denied%');
  perform t.fails('select public.get_my_context()', 'anon role cannot call RPCs', '%permission denied%');
  perform t.logout();

  -- =================================================== 9. cross-family data integrity
  perform t.fails(format('insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (%L, %L, %L, current_date, ''p'', ''P'', 1)', fb, mia, dev1),
                  'usage row cannot mix family B with family A''s device (composite FK)', '%violates foreign key%');
  perform t.fails(format('insert into public.devices (family_id, child_id, name, platform) values (%L, %L, ''Cross'', ''ios'')', fb, mia),
                  'a device cannot link family B to family A''s child (composite FK)', '%violates foreign key%');

  -- ===================================================== 10. session management
  insert into auth.sessions (id, user_id, user_agent, ip) values (sid_cur, ua, 'Chrome on Windows', '10.0.0.1'), (sid_other, ua, 'Safari on iPhone', '10.0.0.2'), (sid_b, ub, 'Firefox', '10.0.0.3');
  perform t.login_session(ua, sid_cur);
  perform t.ok(t.n('select 1 from public.list_my_sessions()') = 2, 'user lists only their own sessions');
  perform t.ok((select count(*) from public.list_my_sessions() where is_current) = 1 and (select id from public.list_my_sessions() where is_current) = sid_cur, 'the current session is flagged');
  perform t.ok(public.revoke_my_session(sid_b) is false, 'cannot revoke another user''s session');
  perform t.ok(public.revoke_my_session(sid_other) is true, 'can revoke one of your own sessions');
  perform t.logout();
  perform t.ok(exists (select 1 from auth.sessions where id = sid_b) and not exists (select 1 from auth.sessions where id = sid_other), 'revocation deleted only the targeted session');

  -- ===================================================== 11. device revocation
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, mia, dev1, 'lock', ua);   -- still pending
  perform t.login(up);
  perform public.revoke_device(dev1);
  perform t.logout();
  perform t.ok((select status from public.devices where id = dev1) = 'revoked', 'parent can revoke a device');
  perform t.ok(not exists (select 1 from auth.users where id = d1), 'revoking deletes the device''s auth account (sessions die)');
  perform t.ok((select count(*) from public.device_commands where device_id = dev1 and status = 'pending') = 0 and exists (select 1 from public.device_commands where device_id = dev1 and status = 'expired'), 'pending commands for a revoked device are expired');
  perform t.login(d1);
  perform t.ok(t.n('select 1 from public.children') = 0, 'a revoked device immediately loses all read access');
  perform t.fails(format('insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (%L, %L, %L, current_date, ''z'', ''Z'', 5)', fa, mia, dev1),
                  'a revoked device can no longer upload', '%row-level security%');
  perform t.logout();
  perform t.login(ub);
  perform t.fails(format('select public.revoke_device(%L)', dev6), 'another family cannot revoke our device', '%forbidden%');
  perform t.logout();

  -- ================================================== 12. plan device limit (free plan = 2)
  perform t.login(ub);
  select pairing_code into code from public.create_pairing_code(zed);
  perform t.logout();
  perform t.login(d3); r := public.redeem_pairing_code(code, 'B1', 'android'); perform t.force_approve(); r := public.confirm_device_pairing(); perform t.ok((r ->> 'ok')::boolean, 'family B device 1 paired'); perform t.logout();
  perform t.login(ub); select pairing_code into code from public.create_pairing_code(zed); perform t.logout();
  perform t.login(d4); r := public.redeem_pairing_code(code, 'B2', 'android'); perform t.force_approve(); r := public.confirm_device_pairing(); perform t.ok((r ->> 'ok')::boolean, 'family B device 2 paired'); perform t.logout();
  perform t.login(ub); select pairing_code into code from public.create_pairing_code(zed); perform t.logout();
  perform t.login(d5); r := public.redeem_pairing_code(code, 'B3', 'android');
  perform t.ok(r ->> 'error' = 'device_limit_reached', 'free plan device limit is enforced'); perform t.logout();

  -- ============================== 13. deleting a child profile removes its device accounts
  perform t.login(ua);
  perform t.ok(t.affected(format('delete from public.children where id = %L', leo)) = 1, 'administrator can delete a child profile');
  perform t.logout();
  perform t.ok(not exists (select 1 from auth.users where id = d6) and not exists (select 1 from public.devices where child_id = leo), 'deleting a child also deletes its device accounts');

  -- ============================================================= 14. account deletion
  perform t.login(ua);
  perform t.fails('select public.delete_my_account(''a@example.com'')', 'sole administrator with other adults must transfer first', '%transfer_admin_first%');
  perform t.logout();
  perform t.login(up);
  perform t.fails($q$select public.delete_my_account('wrong@example.com')$q$, 'account deletion needs the matching e-mail', '%confirmation_mismatch%');
  perform public.delete_my_account('P@example.com');
  perform t.logout();
  perform t.ok(not exists (select 1 from auth.users where id = up) and not exists (select 1 from public.profiles where id = up), 'parent account and profile are deleted');
  perform t.ok(exists (select 1 from public.families where id = fa) and exists (select 1 from public.children where id = mia), 'the family and children survive a parent leaving');

  perform t.login(ub);
  perform t.fails($q$select public.delete_family('nope')$q$, 'family deletion needs the family name', '%confirmation_mismatch%');
  perform public.delete_family('bob''s family');
  perform t.logout();
  perform t.ok(not exists (select 1 from public.families where id = fb) and not exists (select 1 from public.children where id = zed), 'family deletion removes the family and its children');
  perform t.ok(not exists (select 1 from auth.users where id in (d3, d4)), 'family deletion removes every child device account');
  perform t.ok(exists (select 1 from auth.users where id = ub), 'the administrator keeps their login after deleting the family');
  perform t.login(ub);
  perform t.ok(t.n('select 1 from public.children') = 0, 'former admin sees none of the deleted family''s data');
  perform t.ok(public.get_my_context() ->> 'role' is null, 'former admin is family-less');
  perform t.ok(public.create_my_family('Bob Reboot') is not null, 'a family-less adult can start a fresh family');
  perform t.logout();

  perform t.login(ua);
  perform public.delete_my_account('A@Example.com');
  perform t.logout();
  perform t.ok(not exists (select 1 from auth.users where id = ua) and not exists (select 1 from public.families where id = fa), 'sole adult deleting the account deletes the whole family');
  perform t.ok(not exists (select 1 from public.children where family_id = fa) and not exists (select 1 from public.app_usage_daily where family_id = fa), 'no family data remains after account deletion');
  perform t.ok(not exists (select 1 from auth.users where id = '00000000-0000-0000-0000-0000000000d7'), 'child device accounts were deleted with the family');

  raise notice '=== ALL SECURITY TESTS PASSED ===';
end $$;
