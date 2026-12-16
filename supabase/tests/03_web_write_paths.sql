-- Replays, as SQL, the exact write statements the web dashboard's server actions issue
-- (PostgREST maps upsert -> INSERT .. ON CONFLICT). Catches wrong columns, missing unique
-- indexes for onConflict, and RLS policies that would block a legitimate parent action.
\set ON_ERROR_STOP on
set client_min_messages = notice;
do $$
declare
  p uuid := '22222222-0000-0000-0000-00000000000a'; o uuid := '22222222-0000-0000-0000-00000000000b';
  dv uuid := '22222222-0000-0000-0000-0000000000e1';
  fa uuid; fo uuid; kid uuid; kido uuid; cmd uuid; gid uuid; sid uuid; nid uuid; code text; n bigint;
begin
  insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values
    (p, 'wp@example.com', now(), '{"display_name":"WP"}'), (o, 'wo@example.com', now(), '{"display_name":"WO"}');
  insert into auth.users (id, is_anonymous) values (dv, true);
  select family_id into fa from public.family_members where user_id = p;
  select family_id into fo from public.family_members where user_id = o;

  perform t.login(p);
  -- children (addChildAction / updateChildAction / setLocationSharingAction)
  insert into public.children (name, birth_date, color, daily_limit_minutes, family_id, created_by) values ('Wren', null, '#14b8a6', null, fa, p) returning id into kid;
  perform t.ok(true, 'web: add child');
  perform t.ok(t.affected(format($q$update public.children set name='Wren B', birth_date='2015-03-01', color='#3b82f6', daily_limit_minutes=120 where id=%L$q$, kid)) = 1, 'web: update child');
  perform t.ok(t.affected(format('update public.children set location_sharing_enabled = true where id=%L', kid)) = 1, 'web: location sharing toggle');
  perform t.logout();
  perform t.login(o); insert into public.children (name, color, family_id, created_by) values ('Other', '#14b8a6', fo, o) returning id into kido; perform t.logout();

  perform t.login(p);
  -- app rules (setAppRuleAction: upsert onConflict child_id,package_id)
  insert into public.app_rules (family_id, child_id, package_id, app_name, category, rule, daily_limit_minutes, created_by)
    values (fa, kid, 'com.game', 'Game', 'games', 'limit', 30, p) on conflict (child_id, package_id) do update set app_name = excluded.app_name, category = excluded.category, rule = excluded.rule, daily_limit_minutes = excluded.daily_limit_minutes;
  insert into public.app_rules (family_id, child_id, package_id, app_name, category, rule, daily_limit_minutes, created_by)
    values (fa, kid, 'com.game', 'Game', 'games', 'block', null, p) on conflict (child_id, package_id) do update set app_name = excluded.app_name, category = excluded.category, rule = excluded.rule, daily_limit_minutes = excluded.daily_limit_minutes;
  perform t.ok((select count(*) from public.app_rules where child_id = kid) = 1 and (select rule from public.app_rules where child_id = kid) = 'block', 'web: app rule upsert updates in place');
  perform t.fails(format($q$insert into public.app_rules (family_id, child_id, package_id, app_name, rule, daily_limit_minutes) values (%L, %L, 'x', 'X', 'block', 30)$q$, fa, kid), 'DB rejects a block rule that carries a limit', '%check constraint%');
  perform t.fails(format($q$insert into public.app_rules (family_id, child_id, package_id, app_name, rule) values (%L, %L, 'x', 'X', 'block')$q$, fa, kido), 'cannot attach a rule to another family''s child', '%violates%');
  perform t.ok(t.affected($q$delete from public.app_rules where package_id = 'com.game'$q$) = 1, 'web: remove app rule');

  -- website filter (saveWebSettingsAction upsert onConflict child_id; add/removeWebRuleAction)
  insert into public.web_filter_settings (child_id, family_id, mode, safe_search, blocked_categories) values (kid, fa, 'blocklist', true, '{adult,gambling}')
    on conflict (child_id) do update set mode = excluded.mode, safe_search = excluded.safe_search, blocked_categories = excluded.blocked_categories;
  insert into public.web_filter_settings (child_id, family_id, mode, safe_search, blocked_categories) values (kid, fa, 'allowlist', false, '{}')
    on conflict (child_id) do update set mode = excluded.mode, safe_search = excluded.safe_search, blocked_categories = excluded.blocked_categories;
  perform t.ok((select mode from public.web_filter_settings where child_id = kid) = 'allowlist', 'web: website filter settings upsert');
  insert into public.web_filter_rules (family_id, child_id, domain, action, created_by) values (fa, kid, 'example.com', 'block', p), (fa, null, 'family-wide.example', 'block', p);
  perform t.fails(format($q$insert into public.web_filter_rules (family_id, child_id, domain, action) values (%L, %L, 'example.com', 'allow')$q$, fa, kid), 'duplicate domain rule is refused (23505)', '%duplicate key%');
  perform t.fails(format($q$insert into public.web_filter_rules (family_id, child_id, domain, action) values (%L, null, 'family-wide.example', 'allow')$q$, fa), 'duplicate family-wide rule is refused too', '%duplicate key%');
  perform t.ok(t.affected($q$delete from public.web_filter_rules where domain = 'example.com'$q$) = 1, 'web: remove website rule');

  -- schedules
  insert into public.schedules (name, kind, days, start_time, end_time, enabled, family_id, child_id, created_by) values ('Bedtime', 'bedtime', '{0,1,2,3,4,5,6}', '21:00', '07:00', true, fa, kid, p) returning id into sid;
  perform t.ok(t.affected(format($q$update public.schedules set name='Bed', kind='bedtime', days='{1,2}', start_time='22:00', end_time='06:30', enabled=true where id=%L$q$, sid)) = 1, 'web: schedule create + edit (overnight window)');
  perform t.ok(t.affected(format('update public.schedules set enabled = false where id=%L', sid)) = 1, 'web: schedule toggle');

  -- geofences
  insert into public.geofences (family_id, child_id, name, lat, lng, radius_m, notify_on, created_by) values (fa, kid, 'School', 12.9, 77.6, 200, 'both', p) returning id into gid;
  insert into public.geofences (family_id, child_id, name, lat, lng, radius_m, notify_on, created_by) values (fa, null, 'Home', 12.9, 77.6, 150, 'exit', p);
  perform t.ok(t.affected(format('update public.geofences set enabled = false where id=%L', gid)) = 1, 'web: geofence create + toggle');

  -- notification preferences / profile / family
  perform t.ok(t.affected($q$update public.notification_preferences set limit_reached=false, blocked_attempt=true, geofence=true, device_offline=true, device_events=false where user_id = '22222222-0000-0000-0000-00000000000a'$q$) = 1, 'web: notification preferences');
  perform t.ok(t.affected($q$update public.profiles set display_name='New', timezone='Asia/Kolkata' where id = '22222222-0000-0000-0000-00000000000a'$q$) = 1, 'web: profile update');
  perform t.ok(t.affected(format($q$update public.families set name='Fam', timezone='Asia/Kolkata' where id=%L$q$, fa)) = 1, 'web: family settings update (admin)');
  perform t.logout();

  -- device command + notification handling (needs an active device)
  perform t.login(p); select pairing_code into code from public.create_pairing_code(kid); perform t.logout();
  perform t.login(dv); perform public.redeem_pairing_code(code, 'Phone', 'android'); perform t.force_approve(); perform public.confirm_device_pairing(); perform t.logout();
  perform t.login(p);
  insert into public.device_commands (family_id, child_id, device_id, command, created_by) values (fa, kid, (select id from public.devices where auth_user_id = dv), 'lock', p) returning id into cmd;
  perform t.ok(cmd is not null, 'web: lock command is queued');
  perform t.logout();
  perform t.login(dv);
  perform t.ok(t.affected(format($q$update public.device_commands set status='completed' where id=%L$q$, cmd)) = 1, 'device can acknowledge a command for itself');
  perform t.ok(t.n('select 1 from public.app_rules') = 0 and t.n('select 1 from public.schedules') = 1, 'device reads its child''s schedules (rules were removed above)');
  perform t.fails(format($q$insert into public.schedules (family_id, child_id, name, days, start_time, end_time) values (%L, %L, 'x', '{1}', '08:00', '09:00')$q$, fa, kid), 'device cannot create schedules', '%row-level security%');
  perform t.fails(format($q$insert into public.web_filter_rules (family_id, child_id, domain, action) values (%L, %L, 'allow-everything.example', 'allow')$q$, fa, kid), 'device cannot edit website rules', '%row-level security%');
  perform t.ok(t.affected(format($q$update public.children set daily_limit_minutes = 1440 where id=%L$q$, kid)) = 0, 'device cannot raise its own daily limit');
  perform t.ok(t.affected(format($q$update public.schedules set enabled = false where id=%L$q$, sid)) = 0, 'device cannot disable its own schedule');
  perform t.logout();

  insert into public.notifications (family_id, child_id, type, title) values (fa, kid, 'device_offline', 'x') returning id into nid;
  perform t.login(p);
  perform t.fails(format($q$insert into public.notifications (family_id, child_id, type, title) values (%L, %L, 'fake', 'forged')$q$, fa, kid), 'a parent cannot forge notifications', '%row-level security%');
  insert into public.notification_reads (notification_id, user_id) values (nid, p) on conflict do nothing;
  insert into public.notification_reads (notification_id, user_id) values (nid, p) on conflict do nothing;
  perform t.ok((select count(*) from public.notification_reads where notification_id = nid) = 1, 'web: mark-as-read upsert is idempotent');
  perform public.mark_all_notifications_read();
  perform t.ok(t.affected(format('delete from public.notifications where id = %L', nid)) = 1, 'web: delete a notification');
  perform t.logout();
  perform t.login(o);
  perform t.ok(t.affected(format($q$update public.children set name = 'x' where id = %L$q$, kid)) = 0 and t.n(format('select 1 from public.schedules where child_id = %L', kid)) = 0, 'another family can neither read nor change any of it');
  perform t.logout();
  raise notice '=== WEB WRITE-PATH TESTS PASSED ===';
end $$;
