-- Regression tests for audit findings A1-A9. Runs after 01 and 02 (needs schema t and t.pair).
-- S1-S5 are the five required tests; S6-S8 cover A5, A8 and A9 so every fix has a proof.
set client_min_messages = notice;

create table t.fx (k text primary key, v uuid);

create function t.age_command(cmd uuid) returns void language plpgsql as $$
begin
  if exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'device_commands' and column_name = 'expires_at') then
    update public.device_commands set status = 'pending', created_at = now() - interval '3 hours', expires_at = now() - interval '170 minutes' where id = cmd;
  else
    update public.device_commands set status = 'pending', created_at = now() - interval '3 hours' where id = cmd;   -- baseline schema: nothing else can age
  end if;
end $$;

create function t.set_cmd_times(cmd uuid, created_ago interval, expired_ago interval, new_status text) returns void language plpgsql as $$
begin
  if exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'device_commands' and column_name = 'expires_at') then
    update public.device_commands set status = new_status, created_at = now() - created_ago, expires_at = now() - expired_ago where id = cmd;
  else
    update public.device_commands set status = new_status, created_at = now() - created_ago where id = cmd;
  end if;
end $$;

-- ---- fixture -------------------------------------------------------------------
do $$
declare
  pa uuid := '44444444-0000-0000-0000-00000000000a';  pb uuid := '44444444-0000-0000-0000-00000000000b';
  e1 uuid := '44444444-0000-0000-0000-0000000000e1';  e2 uuid := '44444444-0000-0000-0000-0000000000e2';
  fa uuid; fb uuid; kid uuid; kidb uuid; r jsonb; tz text;
begin
  insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values
    (pa, 'rs-pa@example.com', now(), '{"display_name":"Rae"}'), (pb, 'rs-pb@example.com', now(), '{"display_name":"Sam"}');
  insert into auth.users (id, is_anonymous) values (e1, true), (e2, true);
  select family_id into fa from public.family_members where user_id = pa;
  select family_id into fb from public.family_members where user_id = pb;
  -- A timezone in which local time is at least 12:00 right now, so "seconds since local midnight" never limits a test by accident.
  tz := case when extract(hour from now() at time zone 'UTC') < 12 then 'Etc/GMT-12' else 'UTC' end;
  update public.families set timezone = tz where id = fa;
  perform t.login(pa); insert into public.children (family_id, name) values (fa, 'Kid') returning id into kid; perform t.logout();
  perform t.login(pb); insert into public.children (family_id, name) values (fb, 'KidB') returning id into kidb; perform t.logout();
  r := t.pair(e1, pa, kid, 'Kid phone', null, 'install-rs-e1-0123456789abcdef');
  perform t.ok((r ->> 'ok')::boolean, 'fixture: device paired and confirmed');
  r := t.pair(e2, pb, kidb, 'KidB phone', null, 'install-rs-e2-0123456789abcdef');
  insert into t.fx values ('pa', pa), ('pb', pb), ('e1', e1), ('e2', e2), ('fa', fa), ('fb', fb), ('kid', kid), ('kidb', kidb),
    ('dev1', (select id from public.devices where auth_user_id = e1)), ('dev2', (select id from public.devices where auth_user_id = e2));
end $$;

-- ============================ S1  A1: commands expire =============================
do $$
declare pa uuid := (select v from t.fx where k='pa'); e1 uuid := (select v from t.fx where k='e1');
  fa uuid := (select v from t.fx where k='fa'); kid uuid := (select v from t.fx where k='kid'); dev uuid := (select v from t.fx where k='dev1');
  cmd uuid; cmd2 uuid; cmd3 uuid; cmd4 uuid;
begin
  perform t.login(pa);
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'unlock', pa) returning id into cmd;
  perform t.logout();
  perform t.ok((select expires_at - created_at from public.device_commands where id = cmd) between interval '9 minutes' and interval '11 minutes', 'S1 a fresh command expires in about ten minutes');
  perform t.login(e1);
  perform t.ok(t.n(format('select 1 from public.device_commands where id = %L', cmd)) = 1, 'S1 the device sees a fresh command');
  perform t.logout();
  perform t.age_command(cmd);                                   -- three hours pass; the phone was offline the whole time
  perform t.login(e1);
  perform t.ok(t.n(format('select 1 from public.device_commands where id = %L', cmd)) = 0, 'S1 an old Unlock is no longer visible to the device');
  perform t.ok(t.affected(format('update public.device_commands set status = ''completed'' where id = %L', cmd)) = 0, 'S1 the device cannot complete an old command');
  perform t.logout();
  perform t.ok(public.expire_stale_commands() >= 1, 'S1 the sweep finds old commands');
  perform t.ok((select status from public.device_commands where id = cmd) = 'expired', 'S1 the sweep marks old commands expired');
  perform t.login(e1);
  perform t.ok(t.affected(format('update public.device_commands set status = ''completed'' where id = %L', cmd)) = 0, 'S1 an expired command cannot be revived by the device');
  perform t.logout();
  perform t.login(pa);
  perform t.fails(format('insert into public.device_commands (family_id, child_id, device_id, command, created_by, expires_at) values (%L,%L,%L,''unlock'',%L, now() + interval ''2 days'')', fa, kid, dev, pa),
                  'S1 a parent cannot create a long-lived command', '%device_commands_expiry_check%');
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'lock', pa) returning id into cmd2;
  perform t.ok(t.affected(format('update public.device_commands set expires_at = expires_at + interval ''1 hour'' where id = %L', cmd2)) = 0, 'S1 a parent cannot change an existing command at all');
  perform t.logout();
  perform t.login(e1);
  perform t.fails(format('update public.device_commands set expires_at = expires_at + interval ''1 hour'' where id = %L', cmd2), 'S1 the device cannot extend an expiry either', '%forbidden_column_change%');
  perform t.logout();
  -- A command the phone had already taken (delivered) may still be reported on shortly after it expires, but not hours later.
  perform t.login(pa); insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'lock', pa) returning id into cmd3; perform t.logout();
  perform t.login(e1); perform t.ok(t.affected(format('update public.device_commands set status = ''delivered'' where id = %L', cmd3)) = 1, 'S1 the phone marks a fresh command delivered'); perform t.logout();
  perform t.set_cmd_times(cmd3, interval '40 minutes', interval '30 minutes', 'delivered');
  perform t.login(e1);
  perform t.ok(t.affected(format('update public.device_commands set status = ''completed'' where id = %L', cmd3)) = 1, 'S1 the phone can report the outcome of a delivered command shortly after it expired');
  perform t.logout();
  perform t.login(pa); insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'lock', pa) returning id into cmd4; perform t.logout();
  perform t.set_cmd_times(cmd4, interval '130 minutes', interval '120 minutes', 'delivered');
  perform t.login(e1);
  perform t.ok(t.affected(format('update public.device_commands set status = ''completed'' where id = %L', cmd4)) = 0, 'S1 a delivered command cannot be reported on hours after it expired');
  perform t.logout();
  perform t.ok(public.expire_stale_commands() >= 1 and true, 'S1 the sweep expires the hours-old delivered command');
  perform t.ok((select status from public.device_commands where id = cmd4) = 'expired', 'S1 and it is marked expired');
  perform t.ok((select status from public.device_commands where id = cmd3) = 'completed', 'S1 while the command reported in time stays completed');
end $$;

-- ============================ S2  A2: usage never goes backwards ==================
do $$
declare e1 uuid := (select v from t.fx where k='e1'); fa uuid := (select v from t.fx where k='fa');
  kid uuid := (select v from t.fx where k='kid'); dev uuid := (select v from t.fx where k='dev1'); today date; s int;
begin
  select (now() at time zone timezone)::date into today from public.families where id = fa;
  perform t.login(e1);
  insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (fa, kid, dev, today, 'com.example.s2', 'S2 app', 60);
  update public.app_usage_daily set seconds = 30 where package_id = 'com.example.s2';
  select seconds into s from public.app_usage_daily where package_id = 'com.example.s2';
  perform t.ok(s = 60, 'S2 a lower total from an out-of-order sync is ignored (still 60)');
  insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (fa, kid, dev, today, 'com.example.s2', 'S2 app', 5)
    on conflict (device_id, usage_date, package_id) do update set seconds = excluded.seconds;
  select seconds into s from public.app_usage_daily where package_id = 'com.example.s2';
  perform t.ok(s = 60, 'S2 an upsert with a lower total is also ignored');
  update public.app_usage_daily set seconds = 86400 where package_id = 'com.example.s2';
  select seconds into s from public.app_usage_daily where package_id = 'com.example.s2';
  perform t.ok(s between 60 and 125, 'S2 a jump to 24 hours a moment later is capped by elapsed time (got ' || s || ')');
  perform t.logout();
  set local session_replication_role = replica;      -- let the test, as superuser, move the clock without the update trigger resetting it
  update public.app_usage_daily set updated_at = now() - interval '2 hours' where package_id = 'com.example.s2';   -- two hours of real time pass
  set local session_replication_role = origin;
  perform t.login(e1);
  update public.app_usage_daily set seconds = 60 + 3600 where package_id = 'com.example.s2';
  select seconds into s from public.app_usage_daily where package_id = 'com.example.s2';
  perform t.ok(s = 3660, 'S2 genuine growth that fits the elapsed time is accepted (got ' || s || ')');
  perform t.logout();
end $$;

-- ============================ S3  A3: timezone change reaches the phone ===========
do $$
declare pb uuid := (select v from t.fx where k='pb'); e2 uuid := (select v from t.fx where k='e2'); e1 uuid := (select v from t.fx where k='e1');
  pa uuid := (select v from t.fx where k='pa'); fb uuid := (select v from t.fx where k='fb'); kidb uuid := (select v from t.fx where k='kidb');
  kid uuid := (select v from t.fx where k='kid'); v0 bigint; v1 bigint; v2 bigint; vother bigint; ctx jsonb;
begin
  select settings_version into v0 from public.children where id = kidb;
  select settings_version into vother from public.children where id = kid;
  perform t.login(pb); update public.families set timezone = 'Asia/Kolkata' where id = fb; perform t.logout();
  select settings_version into v1 from public.children where id = kidb;
  perform t.ok(v1 = v0 + 1, 'S3 changing the family timezone raises the child''s settings version');
  perform t.login(pb); update public.families set timezone = 'Asia/Kolkata' where id = fb; perform t.logout();
  select settings_version into v2 from public.children where id = kidb;
  perform t.ok(v2 = v1, 'S3 saving the same timezone again does not raise it');
  perform t.ok((select settings_version from public.children where id = kid) = vother, 'S3 another family''s children are untouched');
  perform t.login(e2);
  ctx := public.get_device_context();
  perform t.ok(ctx ->> 'timezone' = 'Asia/Kolkata' and (ctx ->> 'settings_version')::bigint = v1, 'S3 the device can read its family timezone and the current version');
  perform t.ok(abs(extract(epoch from ((ctx ->> 'server_now')::timestamptz - now()))) < 5, 'S3 the device receives server time to detect a changed clock');
  perform t.logout();
  perform t.login(e1);
  perform t.ok(public.get_device_context() ->> 'timezone' <> 'Asia/Kolkata', 'S3 a device of another family sees only its own family''s timezone');
  perform t.logout();
  perform t.login(pb);
  perform t.fails('select public.get_device_context()', 'S3 a parent session cannot use the device context', '%device_not_active%');
  perform t.logout();
end $$;

-- ============================ S4  A4: server decides the usage date ===============
do $$
declare e1 uuid := (select v from t.fx where k='e1'); fa uuid := (select v from t.fx where k='fa');
  kid uuid := (select v from t.fx where k='kid'); dev uuid := (select v from t.fx where k='dev1'); today date; tz text; s int; cap numeric;
begin
  select timezone, (now() at time zone timezone)::date into tz, today from public.families where id = fa;
  perform t.login(e1);
  perform t.fails(format('insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (%L,%L,%L,%L,''com.example.s4a'',''x'',10)', fa, kid, dev, today + 1),
                  'S4 usage dated tomorrow is refused', '%usage_date_out_of_range%');
  perform t.fails(format('insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (%L,%L,%L,%L,''com.example.s4b'',''x'',10)', fa, kid, dev, today - 15),
                  'S4 usage dated 15 days ago is refused', '%usage_date_out_of_range%');
  insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (fa, kid, dev, today - 14, 'com.example.s4c', 'x', 10);
  insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (fa, kid, dev, today - 1, 'com.example.s4d', 'x', 10);
  perform t.ok(true, 'S4 usage dated today minus 14 days and yesterday is accepted');
  insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds) values (fa, kid, dev, today, 'com.example.s4e', 'x', 86400);
  select seconds into s from public.app_usage_daily where package_id = 'com.example.s4e';
  cap := extract(epoch from (now() - (today::timestamp at time zone tz))) + 61;
  perform t.ok(s <= cap and s < 86400, 'S4 a claim of 24 hours today is capped to time since local midnight (got ' || s || ')');
  perform t.fails('update public.app_usage_daily set usage_date = usage_date - 1 where package_id = ''com.example.s4e''', 'S4 the date of an existing row cannot be changed', '%forbidden_column_change%');
  perform t.fails('update public.app_usage_daily set package_id = ''com.example.other'' where package_id = ''com.example.s4e''', 'S4 the package of an existing row cannot be changed', '%forbidden_column_change%');
  perform t.logout();
  update public.families set timezone = 'Not/AZone' where id = fa;
  perform t.login(e1);
  insert into public.app_usage_daily (family_id, child_id, device_id, usage_date, package_id, app_name, seconds)
    values (fa, kid, dev, (now() at time zone 'UTC')::date, 'com.example.s4f', 'x', 1);
  perform t.ok(true, 'S4 an unrecognised family timezone falls back to UTC instead of failing');
  perform t.logout();
  update public.families set timezone = tz where id = fa;
end $$;

-- ============================ S5  A6 + A7: reserved apps, no device deletes ========
do $$
declare pa uuid := (select v from t.fx where k='pa'); e1 uuid := (select v from t.fx where k='e1'); fa uuid := (select v from t.fx where k='fa');
  kid uuid := (select v from t.fx where k='kid'); dev uuid := (select v from t.fx where k='dev1');
begin
  perform t.login(pa);
  perform t.fails(format('insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (%L,%L,''com.android.phone'',''Phone'',''block'')', fa, kid),
                  'S5 blocking the phone service is refused', '%package_protected%');
  perform t.fails(format('insert into public.app_rules (family_id, child_id, package_id, app_name, rule, daily_limit_minutes) values (%L,%L,''com.android.emergency'',''Emergency'',''limit'',5)', fa, kid),
                  'S5 limiting emergency information is refused', '%package_protected%');
  perform t.fails(format('insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (%L,%L,''com.guardianflow.child'',''Guardian Flow'',''block'')', fa, kid),
                  'S5 blocking the Guardian Flow child app is refused', '%package_protected%');
  insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (fa, kid, 'com.android.dialer', 'Dialer', 'allow');
  perform t.fails('update public.app_rules set rule = ''block'' where package_id = ''com.android.dialer''', 'S5 changing an allowed protected app to Block is refused', '%package_protected%');
  insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (fa, kid, 'com.example.game', 'Game', 'block');
  perform t.ok(true, 'S5 an ordinary app can still be blocked');
  perform t.logout();
  perform t.login(e1);
  insert into public.installed_apps (family_id, child_id, device_id, package_id, name) values (fa, kid, dev, 'com.example.s5', 'S5 app');
  perform t.fails('delete from public.installed_apps where package_id = ''com.example.s5''', 'S5 a device cannot delete an app from the parent''s list', '%permission denied%');
  perform t.ok(t.affected('update public.installed_apps set uninstalled_at = now() where package_id = ''com.example.s5''') = 1, 'S5 a device can mark an app uninstalled, leaving the record');
  perform t.fails('update public.installed_apps set first_seen_at = now() - interval ''30 days'' where package_id = ''com.example.s5''', 'S5 a device cannot rewrite when an app was first seen', '%forbidden_column_change%');
  perform t.fails('update public.installed_apps set baseline = true where package_id = ''com.example.s5''', 'S5 a device cannot mark an app as pre-existing', '%forbidden_column_change%');
  perform t.logout();
  perform t.ok(not (select baseline from public.installed_apps where package_id = 'com.example.s5'), 'S5 an app reported directly is never recorded as pre-existing');
end $$;

-- ============================ S6  A5: new apps need approval ======================
do $$
declare pa uuid := (select v from t.fx where k='pa'); pb uuid := (select v from t.fx where k='pb'); e1 uuid := (select v from t.fx where k='e1');
  fa uuid := (select v from t.fx where k='fa'); kid uuid := (select v from t.fx where k='kid'); dev uuid := (select v from t.fx where k='dev1');
  h text; r jsonb;
begin
  perform t.ok((select new_app_policy from public.children where id = kid) = 'require_approval', 'S6 the default new-app policy is require approval');
  perform t.login(e1);
  insert into public.installed_apps (family_id, child_id, device_id, package_id, name) values (fa, kid, dev, 'com.example.early', 'Early app');
  h := md5('com.example.early,com.example.old');
  r := public.submit_initial_inventory('[{"package_id":"com.example.old","name":"Old app","source":"play_store"},{"package_id":"com.example.early","name":"Early app"}]'::jsonb, h);
  perform t.logout();
  perform t.ok((r ->> 'ok')::boolean and (r ->> 'count')::int = 2, 'S6 the initial inventory is accepted');
  perform t.ok((select baseline from public.installed_apps where package_id = 'com.example.old') and (select baseline from public.installed_apps where package_id = 'com.example.early'),
               'S6 every app in the handshake is recorded as present at pairing, including one reported a moment earlier');
  perform t.login(e1);
  insert into public.installed_apps (family_id, child_id, device_id, package_id, name, baseline, first_seen_at) values (fa, kid, dev, 'com.example.new', 'New app', true, now() - interval '5 years');
  perform t.logout();
  perform t.ok(not (select baseline from public.installed_apps where package_id = 'com.example.new'), 'S6 an app reported after the handshake is new even if the device claims otherwise');
  perform t.ok((select first_seen_at from public.installed_apps where package_id = 'com.example.new') > now() - interval '1 minute', 'S6 the first-seen time is set by the server');
  perform t.login(pa);
  perform t.ok(public.app_effective_policy(kid, 'com.example.old') = 'allow_unreviewed', 'S6 an app present at pairing is allowed but flagged for review');
  perform t.ok(public.app_effective_policy(kid, 'com.example.new') = 'pending_approval', 'S6 a new app is pending approval until the parent decides');
  perform t.ok(public.app_effective_policy(kid, 'com.android.phone') = 'allow', 'S6 a protected app is always allowed');
  insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (fa, kid, 'com.example.new', 'New app', 'allow');
  perform t.ok(public.app_effective_policy(kid, 'com.example.new') = 'allow', 'S6 approving it makes it allowed');
  update public.children set new_app_policy = 'block_installs' where id = kid;
  perform t.ok(public.app_effective_policy(kid, 'com.example.unseen') = 'blocked_install', 'S6 under block-installs an unknown app is refused');
  update public.children set new_app_policy = 'allow' where id = kid;
  perform t.ok(public.app_effective_policy(kid, 'com.example.unseen') = 'allow_unreviewed', 'S6 under allow-new-apps an unknown app is allowed and flagged');
  update public.children set new_app_policy = 'require_approval' where id = kid;
  perform t.logout();
  perform t.login(pb);
  perform t.ok(public.app_effective_policy(kid, 'com.example.new') is null, 'S6 another family cannot ask about this child');
  perform t.logout();
end $$;

-- ============================ S7  A8 + A10: every restricting input raises the version ==
do $$
declare pa uuid := (select v from t.fx where k='pa'); fa uuid := (select v from t.fx where k='fa'); kid uuid := (select v from t.fx where k='kid');
  kidb uuid := (select v from t.fx where k='kidb'); v bigint; w bigint; vb bigint; rid uuid; wid uuid;
begin
  select settings_version into v from public.children where id = kid;
  perform t.login(pa);
  insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (fa, kid, 'com.example.s7', 'S7', 'block') returning id into rid;
  perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 adding an app rule raises the version'); v := w;
  perform t.login(pa); update public.app_rules set rule = 'allow' where id = rid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 changing an app rule raises the version'); v := w;
  perform t.login(pa); delete from public.app_rules where id = rid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 removing an app rule raises the version'); v := w;
  perform t.login(pa); insert into public.schedules (family_id, child_id, name, kind, days, start_time, end_time) values (fa, kid, 'Bed', 'bedtime', array[1,2,3]::smallint[], '21:00', '07:00'); perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 adding a schedule raises the version'); v := w;
  perform t.login(pa); update public.children set daily_limit_minutes = 90 where id = kid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 changing the daily limit raises the version (existing 0006 behaviour kept)'); v := w;
  perform t.login(pa); update public.children set location_sharing_enabled = not location_sharing_enabled where id = kid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 changing location sharing raises the version (existing 0006 behaviour kept)'); v := w;
  perform t.login(pa); update public.children set name = 'Kid renamed' where id = kid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w = v, 'S7 renaming a child does not raise the version (existing behaviour kept)');
  perform t.login(pa); update public.children set new_app_policy = 'block_installs' where id = kid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 changing the new-app policy raises the version'); v := w;
  perform t.login(pa); update public.children set new_app_policy = 'block_installs' where id = kid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w = v, 'S7 saving the same policy again does not raise it');
  -- A10: a rule for every child in the family (child_id null)
  select settings_version into vb from public.children where id = kidb;
  perform t.login(pa); insert into public.web_filter_rules (family_id, child_id, domain, action) values (fa, null, 'example.org', 'block') returning id into wid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 a family-wide web rule raises the version of the family''s children'); v := w;
  perform t.ok((select settings_version from public.children where id = kidb) = vb, 'S7 and not another family''s');
  perform t.login(pa); delete from public.web_filter_rules where id = wid; perform t.logout();
  select settings_version into w from public.children where id = kid; perform t.ok(w > v, 'S7 removing a family-wide web rule raises it too');
  update public.children set new_app_policy = 'require_approval', settings_changed_at = now() - interval '1 hour' where id = kid;
  perform t.login(pa); update public.children set daily_limit_minutes = 91 where id = kid; perform t.logout();
  perform t.ok((select settings_changed_at from public.children where id = kid) > now() - interval '1 minute', 'S7 the time of the latest change is recorded');
end $$;

-- ============================ S8  A9: heartbeat permissions are cleaned ============
do $$
declare e1 uuid := (select v from t.fx where k='e1'); dev uuid := (select v from t.fx where k='dev1'); p jsonb;
begin
  perform t.login(e1);
  perform public.device_heartbeat(80::smallint, '1.0', '15', 'Pixel', '{"usage_access": true, "accessibility": "yes", "device_owner": false, "evil_key": true, "overlay": 1}'::jsonb, null, false);
  perform t.logout();
  select permissions into p from public.devices where id = dev;
  perform t.ok(p = '{"usage_access": true, "device_owner": false}'::jsonb, 'S8 unknown keys and non-boolean values are dropped (stored ' || p::text || ')');
  perform t.ok(not (p ? 'accessibility'), 'S8 a missing key means not granted, so an unverifiable claim is never counted');
  perform t.login(e1);
  perform t.fails('select public.device_heartbeat(80::smallint, ''1.0'', ''15'', ''Pixel'', ''[1,2]''::jsonb, null, false)', 'S8 a non-object is still refused', '%invalid_permissions%');
  perform t.logout();
end $$;

-- ============================ S9  A5: exact initial inventory handshake =============
do $$
declare pb uuid := (select v from t.fx where k='pb'); e2 uuid := (select v from t.fx where k='e2'); fb uuid := (select v from t.fx where k='fb');
  kidb uuid := (select v from t.fx where k='kidb'); dev2 uuid := (select v from t.fx where k='dev2'); e3 uuid := '44444444-0000-0000-0000-0000000000e3';
  big jsonb; r jsonb; h text; r2 jsonb;
  apps jsonb := '[{"package_id":"com.example.b1","name":"B one","source":"play_store"},{"package_id":"com.example.b2","name":"B two","source":"sideload"},{"package_id":"com.example.b3","source":"nonsense"}]';
begin
  perform t.login(e2);
  perform t.ok(public.get_device_context() ->> 'inventory_state' = 'pending', 'S9 right after pairing the inventory is pending');
  perform t.fails('select public.submit_initial_inventory(''{"a":1}''::jsonb)', 'S9 a payload that is not a list is refused', '%invalid_inventory%');
  perform t.fails('select public.submit_initial_inventory(''[{"name":"x"}]''::jsonb)', 'S9 an entry without a package id is refused', '%invalid_inventory%');
  perform t.fails('select public.submit_initial_inventory(''[{"package_id":"bad id!"}]''::jsonb)', 'S9 an invalid package id is refused', '%invalid_inventory%');
  select jsonb_agg(jsonb_build_object('package_id', 'com.example.p' || g)) into big from generate_series(1, 3001) g;
  perform t.fails(format('select public.submit_initial_inventory(%L::jsonb)', big::text), 'S9 more than 3000 apps is refused', '%inventory_too_large%');
  perform t.fails(format('select public.submit_initial_inventory(%L::jsonb, ''deadbeef'')', apps::text), 'S9 a fingerprint that does not match the list is refused', '%inventory_hash_mismatch%');
  perform t.logout();
  perform t.login(pb);
  perform t.fails(format('select public.submit_initial_inventory(%L::jsonb)', apps::text), 'S9 a parent session cannot submit an inventory', '%device_not_active%');
  perform t.logout();
  h := md5('com.example.b1,com.example.b2,com.example.b3');
  perform t.login(e2);
  r := public.submit_initial_inventory(apps, h);
  perform t.logout();
  perform t.ok((r ->> 'ok')::boolean and not (r ->> 'already')::boolean and (r ->> 'count')::int = 3 and r ->> 'hash' = h, 'S9 the server returns the same fingerprint the phone computed');
  perform t.ok((select count(*) from public.installed_apps where device_id = dev2 and baseline) = 3, 'S9 exactly the submitted apps are recorded as present at pairing');
  perform t.ok((select source from public.installed_apps where package_id = 'com.example.b3') = 'unknown' and (select source from public.installed_apps where package_id = 'com.example.b2') = 'sideload', 'S9 install sources are kept, unknown values become unknown');
  perform t.ok((select inventory_finalized_at is not null and inventory_hash = h and inventory_count = 3 from public.devices where id = dev2), 'S9 the device record shows the inventory as finalised');
  perform t.login(e2);
  perform t.ok(public.get_device_context() ->> 'inventory_state' = 'complete', 'S9 the phone sees the inventory as complete');
  r2 := public.submit_initial_inventory(apps, h);
  perform t.ok((r2 ->> 'already')::boolean and r2 ->> 'hash' = h, 'S9 repeating the same list after a lost reply is accepted without change');
  perform t.fails('select public.submit_initial_inventory(''[{"package_id":"com.example.other"}]''::jsonb)', 'S9 a different list after finalising is refused', '%inventory_already_submitted%');
  perform t.fails('update public.devices set inventory_finalized_at = null where id = (select id from public.devices where auth_user_id = auth.uid())', 'S9 the phone cannot reopen its own inventory', '%forbidden_column_change%');
  perform t.logout();
  -- a second phone for the same family whose ten minutes pass without a handshake
  insert into auth.users (id, is_anonymous) values (e3, true);
  update public.subscriptions set plan_id = 'family' where family_id = fb;
  perform t.ok((t.pair(e3, pb, kidb, 'Late phone', null, 'install-rs-e3-0123456789abcdef') ->> 'ok')::boolean, 'S9 fixture: second phone paired');
  update public.devices set confirmed_at = now() - interval '11 minutes' where auth_user_id = e3;
  perform t.login(e3);
  perform t.ok(public.get_device_context() ->> 'inventory_state' = 'overdue', 'S9 ten minutes without a handshake shows as overdue');
  perform t.fails(format('select public.submit_initial_inventory(%L::jsonb)', apps::text), 'S9 a handshake after the ten minutes is refused', '%inventory_window_closed%');
  perform t.logout();
end $$;

-- ============================ S10  B1: the permissions sanitizer works for signed-in users =====
-- Review finding: guard_device_permissions() ran as the caller but the helper it calls is not executable by
-- signed-in users, so any direct UPDATE on devices (a parent renaming a phone) failed with "permission denied".
do $$
declare pa uuid := (select v from t.fx where k='pa'); pb uuid := (select v from t.fx where k='pb'); e1 uuid := (select v from t.fx where k='e1');
  dev uuid := (select v from t.fx where k='dev1'); p jsonb;
begin
  perform t.login(pa);
  perform t.ok(t.affected(format('update public.devices set name = %L where id = %L', 'Renamed phone', dev)) = 1, 'S10 a parent can rename a phone (this failed with permission denied before the fix)');
  perform t.logout();
  perform t.ok((select name from public.devices where id = dev) = 'Renamed phone', 'S10 the new name is stored');
  perform t.login(pb);
  perform t.ok(t.affected(format('update public.devices set name = %L where id = %L', 'Hijacked', dev)) = 0, 'S10 another family cannot rename the phone');
  perform t.logout();
  perform t.login(e1);
  perform t.ok(t.affected(format('update public.devices set permissions = %L::jsonb where id = %L', '{"usage_access": true, "evil_key": true, "overlay": 1, "device_owner": "yes"}', dev)) = 1, 'S10 a phone can report its own permissions directly');
  perform t.logout();
  select permissions into p from public.devices where id = dev;
  perform t.ok(p = '{"usage_access": true}'::jsonb, 'S10 direct updates are sanitized too (stored ' || p::text || ')');
  perform t.login(e1);
  perform public.device_heartbeat(70::smallint, '1.0', '15', 'Pixel', '{"accessibility": true, "bogus": true}'::jsonb, null, false);
  perform t.logout();
  select permissions into p from public.devices where id = dev;
  perform t.ok(p = '{"accessibility": true}'::jsonb, 'S10 the heartbeat still stores sanitized permissions (stored ' || p::text || ')');
  perform t.login(pa);
  perform t.fails('select public.clean_device_permissions(''{}''::jsonb)', 'S10 the helper itself is still not callable by signed-in users', '%permission denied%');
  perform t.logout();
end $$;

-- ============================ S11  B2: another family's timezone stays private ==================
do $$
declare pa uuid := (select v from t.fx where k='pa'); pb uuid := (select v from t.fx where k='pb');
  e1 uuid := (select v from t.fx where k='e1'); e2 uuid := (select v from t.fx where k='e2');
  fa uuid := (select v from t.fx where k='fa'); fb uuid := (select v from t.fx where k='fb');
  kid uuid := (select v from t.fx where k='kid'); dev uuid := (select v from t.fx where k='dev1');
begin
  update public.families set timezone = 'Etc/GMT-12' where id = fa;
  update public.families set timezone = 'Asia/Kolkata' where id = fb;
  perform t.login(pa);  perform t.ok(public._family_tz(fa) = 'Etc/GMT-12', 'S11 a parent reads their own family zone'); perform t.logout();
  perform t.login(e1);  perform t.ok(public._family_tz(fa) = 'Etc/GMT-12', 'S11 a phone reads its own family zone');
                        perform t.ok(public.get_device_context() ->> 'timezone' = 'Etc/GMT-12', 'S11 the phone still receives its zone in its settings'); perform t.logout();
  perform t.login(pb);  perform t.ok(public._family_tz(fa) = 'UTC', 'S11 a parent of another family gets nothing real (got UTC, not the zone)');
                        perform t.ok(public._family_tz(fb) = 'Asia/Kolkata', 'S11 and still reads their own'); perform t.logout();
  perform t.login(e2);  perform t.ok(public._family_tz(fa) = 'UTC', 'S11 a phone of another family gets nothing real'); perform t.logout();
  perform t.login_anon_role();
  perform t.fails('select public._family_tz(''' || fa || ''')', 'S11 a signed-out visitor cannot call it', '%permission denied%');
  perform t.logout();
  perform t.ok(public._family_tz(gen_random_uuid()) = 'UTC', 'S11 an unknown family id looks the same as a family you may not see');
  -- the usage guard (a trigger that uses the helper as the phone) still works for the phone's own family
  perform t.login(e1);
  perform t.ok(t.affected(format($q$insert into public.app_usage_daily (family_id, child_id, device_id, package_id, app_name, usage_date, seconds)
                                    select %L, %L, %L, 'com.example.tz', 'TZ app', (now() at time zone 'Etc/GMT-12')::date, 5$q$, fa, kid, dev)) = 1,
               'S11 a phone can still record usage (the date check uses the family zone)');
  perform t.logout();
end $$;

-- ============================ S12  B3: command states only move forward ========================
do $$
declare pa uuid := (select v from t.fx where k='pa'); e1 uuid := (select v from t.fx where k='e1'); e2 uuid := (select v from t.fx where k='e2');
  fa uuid := (select v from t.fx where k='fa'); kid uuid := (select v from t.fx where k='kid'); dev uuid := (select v from t.fx where k='dev1');
  c1 uuid; c2 uuid; c3 uuid; c4 uuid; c5 uuid;
begin
  perform t.login(pa);
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'unlock', pa) returning id into c1;
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'unlock', pa) returning id into c2;
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'unlock', pa) returning id into c3;
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'unlock', pa) returning id into c4;
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, dev, 'unlock', pa) returning id into c5;
  perform t.logout();
  perform t.login(e1);
  perform t.ok(t.affected(format('update public.device_commands set status = ''delivered'' where id = %L', c1)) = 1, 'S12 pending -> delivered is allowed');
  perform t.ok(t.affected(format('update public.device_commands set status = ''delivered'' where id = %L', c1)) = 1, 'S12 delivered -> delivered (the same word again) is allowed');
  perform t.ok(t.affected(format('update public.device_commands set status = ''completed'' where id = %L', c1)) = 1, 'S12 delivered -> completed is allowed');
  perform t.ok(t.affected(format('update public.device_commands set status = ''completed'' where id = %L', c1)) = 1, 'S12 completed -> completed (a repeated acknowledgement) is allowed');
  perform t.fails(format('update public.device_commands set status = ''delivered'' where id = %L', c1), 'S12 a completed command cannot be reopened as delivered', '%invalid_command_transition%');
  perform t.fails(format('update public.device_commands set status = ''failed'' where id = %L', c1), 'S12 a completed command cannot become failed', '%invalid_command_transition%');
  perform t.fails(format('update public.device_commands set status = ''pending'' where id = %L', c1), 'S12 a completed command cannot go back to pending', '%invalid_command_transition%');
  perform t.ok(t.affected(format('update public.device_commands set status = ''completed'' where id = %L', c2)) = 1, 'S12 pending -> completed is allowed');
  perform t.ok(t.affected(format('update public.device_commands set status = ''failed'' where id = %L', c3)) = 1, 'S12 pending -> failed is allowed');
  perform t.fails(format('update public.device_commands set status = ''completed'' where id = %L', c3), 'S12 a failed command cannot become completed', '%invalid_command_transition%');
  perform t.fails(format('update public.device_commands set status = ''delivered'' where id = %L', c3), 'S12 a failed command cannot be reopened', '%invalid_command_transition%');
  perform t.ok(t.affected(format('update public.device_commands set status = ''delivered'' where id = %L', c4)) = 1, 'S12 fixture: delivered');
  perform t.fails(format('update public.device_commands set status = ''pending'' where id = %L', c4), 'S12 a delivered command cannot go back to pending', '%invalid_command_transition%');
  perform t.logout();
  perform t.ok((select status from public.device_commands where id = c1) = 'completed' and (select status from public.device_commands where id = c3) = 'failed', 'S12 the finished commands kept their final state');
  -- expired stays frozen; the system itself can still expire and nobody else can write
  perform t.set_cmd_times(c5, interval '3 hours', interval '170 minutes', 'delivered');
  perform public.expire_stale_commands();
  perform t.ok((select status from public.device_commands where id = c5) = 'expired', 'S12 the expiry job still expires an old delivered command');
  perform t.login(e1);
  perform t.ok(t.affected(format('update public.device_commands set status = ''completed'' where id = %L', c5)) = 0, 'S12 an expired command cannot be reopened');
  perform t.logout();
  perform t.login(e2);
  perform t.ok(t.affected(format('update public.device_commands set status = ''failed'' where id = %L', c4)) = 0, 'S12 a phone of another family cannot touch the command');
  perform t.logout();
  perform t.login(pa);
  perform t.ok(t.affected(format('update public.device_commands set status = ''failed'' where id = %L', c4)) = 0, 'S12 a parent cannot change a command state either');
  perform t.logout();
end $$;

-- ============================ S13  B4: location-sharing flag is private to the family ==========
do $$
declare pa uuid := (select v from t.fx where k='pa'); pb uuid := (select v from t.fx where k='pb');
  e1 uuid := (select v from t.fx where k='e1'); e2 uuid := (select v from t.fx where k='e2');
  fa uuid := (select v from t.fx where k='fa'); kid uuid := (select v from t.fx where k='kid'); dev uuid := (select v from t.fx where k='dev1');
begin
  update public.children set location_sharing_enabled = true where id = kid;
  perform t.login(pa); perform t.ok(public.child_location_enabled(kid) is true, 'S13 a parent sees their own child''s location setting'); perform t.logout();
  perform t.login(e1); perform t.ok(public.child_location_enabled(kid) is true, 'S13 the child''s phone sees it'); perform t.logout();
  perform t.login(pb); perform t.ok(public.child_location_enabled(kid) is false, 'S13 a parent of another family learns nothing (false)'); perform t.logout();
  perform t.login(e2); perform t.ok(public.child_location_enabled(kid) is false, 'S13 a phone of another family learns nothing (false)'); perform t.logout();
  perform t.login_anon_role();
  perform t.fails('select public.child_location_enabled(''' || kid || ''')', 'S13 a signed-out visitor cannot call it', '%permission denied%');
  perform t.logout();
  perform t.login(e1);
  perform t.ok(t.affected(format('insert into public.locations (family_id, child_id, device_id, lat, lng) values (%L, %L, %L, 12.9, 77.6)', fa, kid, dev)) = 1, 'S13 the phone can still write a location while sharing is on');
  perform t.logout();
  update public.children set location_sharing_enabled = false where id = kid;
  perform t.login(e1);
  perform t.fails(format('insert into public.locations (family_id, child_id, device_id, lat, lng) values (%L, %L, %L, 12.9, 77.6)', fa, kid, dev), 'S13 and cannot once sharing is off', '%row-level security%');
  perform t.logout();
end $$;

-- ============================ S14  B5: the device limit holds at the database level ============
do $$
declare pc uuid := '44444444-0000-0000-0000-00000000000c';
  e5 uuid := '44444444-0000-0000-0000-0000000000e5'; e6 uuid := '44444444-0000-0000-0000-0000000000e6'; e7 uuid := '44444444-0000-0000-0000-0000000000e7';
  fc uuid; kc uuid; d5 uuid; r jsonb; code text;
begin
  insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values (pc, 'rs-pc@example.com', now(), '{"display_name":"Cy"}');
  insert into auth.users (id, is_anonymous) values (e5, true), (e6, true), (e7, true);
  select family_id into fc from public.family_members where user_id = pc;
  perform t.login(pc); insert into public.children (family_id, name) values (fc, 'KidC') returning id into kc; perform t.logout();
  perform t.ok((select max_devices from public.subscription_plans p join public.subscriptions s on s.plan_id = p.id where s.family_id = fc) = 2, 'S14 fixture: the free plan allows two phones');
  perform t.ok((t.pair(e5, pc, kc, 'C1', null, 'install-rs-e5-0123456789abcdef') ->> 'ok')::boolean, 'S14 first phone links');
  perform t.ok((t.pair(e6, pc, kc, 'C2', null, 'install-rs-e6-0123456789abcdef') ->> 'ok')::boolean, 'S14 second phone links');
  r := t.pair(e7, pc, kc, 'C3', null, 'install-rs-e7-0123456789abcdef');
  perform t.ok(r ->> 'error' = 'device_limit_reached', 'S14 a third phone is refused by the normal request');
  perform t.fails(format($q$insert into public.devices (family_id, child_id, auth_user_id, name, platform, status, pending_expires_at)
                            values (%L, %L, %L, 'sneaky', 'android', 'pending', now() + interval '10 minutes')$q$, fc, kc, e7),
                  'S14 a row inserted past the limit (as a racing request would) is refused by the trigger', '%device_limit_reached%');
  select id into d5 from public.devices where auth_user_id = e5;
  r := t.pair(e7, pc, kc, 'C3 replaces C1', d5, 'install-rs-e7-0123456789abcdef');
  perform t.ok((r ->> 'ok')::boolean, 'S14 a phone that replaces an existing one is not counted twice');
  perform t.ok((select count(*) from public.devices where family_id = fc and status = 'active') = 2 and (select count(*) from public.devices where family_id = fc and status = 'revoked') = 1, 'S14 after the replacement there are still two active phones and one removed');
end $$;

-- ============================ S15  B6: unconfirmed pairing requests are cleaned up ==============
do $$
declare pb uuid := (select v from t.fx where k='pb'); kidb uuid := (select v from t.fx where k='kidb'); fb uuid := (select v from t.fx where k='fb');
  e8 uuid := '44444444-0000-0000-0000-0000000000e8'; e9 uuid := '44444444-0000-0000-0000-0000000000e9'; e10 uuid := '44444444-0000-0000-0000-0000000000f0';
  code text; r jsonb; n integer;
begin
  insert into auth.users (id, is_anonymous) values (e8, true), (e9, true), (e10, true);
  update public.subscriptions set plan_id = 'premium' where family_id = fb;
  perform t.login(pb); select pairing_code into code from public.create_pairing_code(kidb); perform t.logout();
  perform t.login(e8); r := public.redeem_pairing_code(code, 'Old request', 'android', 'P', '15', '1.0', 'install-rs-e8-0123456789abcdef'); perform t.logout();
  perform t.ok((r ->> 'ok')::boolean, 'S15 fixture: an unconfirmed request exists');
  perform t.login(pb); select pairing_code into code from public.create_pairing_code(kidb); perform t.logout();
  perform t.login(e9); r := public.redeem_pairing_code(code, 'Fresh request', 'android', 'P', '15', '1.0', 'install-rs-e9-0123456789abcdef'); perform t.logout();
  perform t.login(pb); select pairing_code into code from public.create_pairing_code(kidb); perform t.logout();
  perform t.login(e10); r := public.redeem_pairing_code(code, 'Recently expired', 'android', 'P', '15', '1.0', 'install-rs-e10-0123456789abcdef'); perform t.logout();
  update public.devices set pending_expires_at = now() - interval '2 days' where auth_user_id = e8;
  update public.devices set pending_expires_at = now() - interval '1 hour' where auth_user_id = e10;
  perform t.login(pb);
  perform t.fails('select public.purge_expired_pairings()', 'S15 a signed-in user cannot run the cleanup', '%permission denied%');
  perform t.logout();
  n := public.purge_expired_pairings();
  perform t.ok(n = 1, 'S15 exactly one old request was removed (' || n || ')');
  perform t.ok(not exists (select 1 from public.devices where name = 'Old request') and not exists (select 1 from auth.users where id = e8), 'S15 the old request and its anonymous account are gone');
  perform t.ok(exists (select 1 from public.devices where name = 'Fresh request') and exists (select 1 from auth.users where id = e9), 'S15 a fresh request is kept');
  perform t.ok(exists (select 1 from public.devices where name = 'Recently expired') and exists (select 1 from auth.users where id = e10), 'S15 a request that expired less than a day ago is kept');
  perform t.ok(exists (select 1 from public.devices where status = 'active') and exists (select 1 from auth.users where id = (select v from t.fx where k='e1')), 'S15 confirmed phones and their accounts are never touched');
  perform t.ok(public.purge_expired_pairings() = 0, 'S15 running it again removes nothing');
end $$;

-- ============================ S16  install_id is a hint, never a way to touch another family ====
do $$
declare pb uuid := (select v from t.fx where k='pb'); kidb uuid := (select v from t.fx where k='kidb'); dev1 uuid := (select v from t.fx where k='dev1');
  e11 uuid := '44444444-0000-0000-0000-0000000000f1'; e12 uuid := '44444444-0000-0000-0000-0000000000f2'; r jsonb; first_dev uuid;
begin
  insert into auth.users (id, is_anonymous) values (e11, true), (e12, true);
  r := t.pair(e11, pb, kidb, 'Copycat', null, 'install-rs-e1-0123456789abcdef');   -- the same install id family A's phone uses
  perform t.ok((r ->> 'ok')::boolean, 'S16 fixture: a phone of another family reports an install id already used elsewhere');
  perform t.ok((select status from public.devices where id = dev1) = 'active' and exists (select 1 from auth.users where id = (select v from t.fx where k='e1')), 'S16 family A''s phone stays active: install ids are only compared inside one family and child');
  select id into first_dev from public.devices where auth_user_id = e11;
  r := t.pair(e12, pb, kidb, 'Reinstall', null, 'install-rs-e1-0123456789abcdef');   -- same family, same child, same install id = a reinstall
  perform t.ok((r ->> 'ok')::boolean and (select status from public.devices where id = first_dev) = 'revoked', 'S16 inside one family and child the same install id replaces the older record (a reinstall)');
end $$;
