-- =============================================================================
-- 0007_restriction_fixes.sql  --  Reviewed; applied only by you in the Supabase SQL Editor (see docs/SETUP_SUPABASE.md).
-- Fixes audit findings A1-A10 for app restrictions and review findings B1-B6 (see the section
-- headings below). Additive: no earlier migration file is edited. Two policies and four
-- functions are replaced in place with CREATE OR REPLACE (cmd_select, cmd_update,
-- bump_settings_version, bump_child_settings_version, guard_command_update,
-- child_location_enabled) and one policy plus one privilege are removed (apps_delete,
-- DELETE on installed_apps).
-- The whole file is one transaction: it applies completely or not at all.
-- =============================================================================
begin;

-- ---------------------------------------------------------------------------
-- A1  Device commands expire.
--     pending   : valid until expires_at (default 10 minutes, never more than 1 hour).
--     delivered : the phone may still report the outcome for 1 hour after expires_at.
-- ---------------------------------------------------------------------------
alter table public.device_commands add column expires_at timestamptz;
update public.device_commands set expires_at = created_at + interval '10 minutes' where expires_at is null;
update public.device_commands set status = 'expired'
 where (status = 'pending' and expires_at <= now()) or (status = 'delivered' and expires_at + interval '1 hour' <= now());
alter table public.device_commands
  alter column expires_at set not null,
  alter column expires_at set default (now() + interval '10 minutes'),
  add constraint device_commands_expiry_check check (expires_at > created_at and expires_at <= created_at + interval '1 hour');
-- guard_command_update (0002) already refuses any column change except status/updated_at,
-- so nobody can extend an expiry after insert.

drop policy cmd_select on public.device_commands;
create policy cmd_select on public.device_commands for select to authenticated
  using (public.is_family_staff(family_id)
         or (public.is_active_device(device_id, family_id, child_id)
             and ((status = 'pending' and expires_at > now())
                  or (status = 'delivered' and expires_at + interval '1 hour' > now())
                  or status in ('completed', 'failed', 'expired'))));
drop policy cmd_update on public.device_commands;
create policy cmd_update on public.device_commands for update to authenticated
  using (public.is_active_device(device_id, family_id, child_id)
         and ((status = 'pending' and expires_at > now())
              or (status = 'delivered' and expires_at + interval '1 hour' > now())
              or status in ('completed', 'failed')))      -- finished rows stay as they were in 0002; 'expired' rows are frozen
  with check (public.is_active_device(device_id, family_id, child_id) and status in ('delivered', 'completed', 'failed'));

create function public.expire_stale_commands() returns integer
language plpgsql security definer set search_path = '' as $$
declare n integer;
begin
  update public.device_commands set status = 'expired', updated_at = now()
   where (status = 'pending' and expires_at <= now()) or (status = 'delivered' and expires_at + interval '1 hour' <= now());
  get diagnostics n = row_count;
  return n;
end $$;
do $$ begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.schedule('guardian-flow-expire-commands', '* * * * *', 'select public.expire_stale_commands()');
  end if;
end $$;

-- ---------------------------------------------------------------------------
-- Helper for the family clock (A2, A3, A4). Falls back to UTC for an unknown zone name.
-- ---------------------------------------------------------------------------
create function public._family_tz(fid uuid) returns text
language sql stable security definer set search_path = '' as $$
  -- B2: only a verified parent of the family, or the family's own active child phone, gets the real zone.
  -- Anyone else gets the same 'UTC' an unknown zone name gets, so the answer reveals nothing about another family.
  select coalesce((select f.timezone from public.families f
                    where f.id = fid
                      and exists (select 1 from pg_catalog.pg_timezone_names z where z.name = f.timezone)
                      and (public.is_family_staff(fid)
                           or exists (select 1 from public.devices d
                                       where d.family_id = fid and d.auth_user_id = (select auth.uid()) and d.status = 'active'))), 'UTC');
$$;

-- ---------------------------------------------------------------------------
-- A2 + A4  Usage rows: server-controlled date, never decreasing, bounded growth.
--          Rows are locked by the UPDATE itself, so concurrent syncs are applied one after the other.
-- ---------------------------------------------------------------------------
create function public.guard_usage_row() returns trigger
language plpgsql set search_path = '' as $$
declare tz text; today date; since_midnight numeric; cap numeric;
begin
  if current_user <> 'authenticated' then return new; end if;
  tz := public._family_tz(new.family_id);
  today := (now() at time zone tz)::date;
  since_midnight := extract(epoch from (now() - ((new.usage_date::timestamp) at time zone tz)));
  if tg_op = 'INSERT' then
    if new.usage_date > today or new.usage_date < today - 14 then
      raise exception 'usage_date_out_of_range' using errcode = '22008';
    end if;
    new.seconds := least(new.seconds, greatest(since_midnight + 60, 0)::integer);
  else
    if new.usage_date is distinct from old.usage_date or new.package_id is distinct from old.package_id
       or new.device_id is distinct from old.device_id or new.child_id is distinct from old.child_id
       or new.family_id is distinct from old.family_id then
      raise exception 'forbidden_column_change' using errcode = '42501';
    end if;
    new.seconds := greatest(new.seconds, old.seconds);                                     -- never decreases
    cap := old.seconds + extract(epoch from (now() - old.updated_at)) + 60;                  -- cannot outrun the clock
    new.seconds := least(new.seconds, cap::integer, greatest(since_midnight + 60, 0)::integer);
    new.seconds := greatest(new.seconds, old.seconds);
    new.updated_at := now();
  end if;
  return new;
end $$;
create trigger a_guard_usage_row before insert or update on public.app_usage_daily
  for each row execute function public.guard_usage_row();

-- ---------------------------------------------------------------------------
-- A3 + A8 + A10  Every restricting input raises settings_version, including
--                family-wide web rules (child_id null) and the family timezone.
-- ---------------------------------------------------------------------------
alter table public.children
  add column new_app_policy text not null default 'require_approval'
      check (new_app_policy in ('allow', 'require_approval', 'block_installs')),
  add column settings_changed_at timestamptz not null default now();

create or replace function public.bump_settings_version() returns trigger
language plpgsql security definer set search_path = '' as $$
declare nf uuid; nc uuid; of uuid; oc uuid;
begin
  -- A rule can be aimed at one child (child_id set) or at every child in the family (child_id null). On an UPDATE the
  -- target may change, so both the old target and the new target need the new version; each child is bumped once.
  if tg_op <> 'DELETE' then nf := new.family_id; nc := new.child_id; end if;
  if tg_op <> 'INSERT' then of := old.family_id; oc := old.child_id; end if;
  update public.children set settings_version = settings_version + 1, settings_changed_at = now()
   where (nf is not null and family_id = nf and (nc is null or id = nc))
      or (of is not null and family_id = of and (oc is null or id = oc));
  return null;
end $$;

-- children also accepts INSERTs from signed-in users, so the same server-controlled columns are fixed at creation.
create function public.pin_child_insert() returns trigger
language plpgsql set search_path = '' as $$
begin
  if current_user = 'authenticated' then
    new.settings_version := 1;
    new.settings_changed_at := now();
    new.created_at := now();
    new.created_by := (select auth.uid());
  end if;
  return new;
end $$;
create trigger a_pin_child_insert before insert on public.children
  for each row execute function public.pin_child_insert();

create or replace function public.bump_child_settings_version() returns trigger
language plpgsql set search_path = '' as $$
begin
  -- children has a table-level UPDATE grant, so signed-in users could write the server-controlled columns directly.
  -- For them, pin those columns to their stored values; the server (functions, migrations, the SQL editor) is not pinned.
  if current_user = 'authenticated' then
    new.id := old.id;
    new.settings_version := old.settings_version;
    new.settings_changed_at := old.settings_changed_at;
    new.created_at := old.created_at;
    new.created_by := old.created_by;
  end if;
  if (new.daily_limit_minutes is distinct from old.daily_limit_minutes
      or new.location_sharing_enabled is distinct from old.location_sharing_enabled
      or new.new_app_policy is distinct from old.new_app_policy) then
    new.settings_version := old.settings_version + 1;
    new.settings_changed_at := now();
  end if;
  return new;
end $$;

create function public.bump_on_family_timezone() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.timezone is distinct from old.timezone then
    update public.children set settings_version = settings_version + 1, settings_changed_at = now() where family_id = new.id;
  end if;
  return null;
end $$;
create trigger z_bump_family_tz after update on public.families
  for each row execute function public.bump_on_family_timezone();

-- ---------------------------------------------------------------------------
-- A5 + A6  New-app policy, exact initial inventory handshake, no device deletes.
-- ---------------------------------------------------------------------------
alter table public.devices
  add column inventory_finalized_at timestamptz,
  add column inventory_hash text,
  add column inventory_count integer;
-- Devices that existed before this migration were supervised before the handshake existed; treat them as complete.
update public.devices set inventory_finalized_at = coalesce(confirmed_at, linked_at) where status = 'active' and inventory_finalized_at is null;

alter table public.installed_apps
  add column baseline boolean not null default false,
  add column source text not null default 'unknown'
      check (source in ('play_store', 'other_store', 'sideload', 'system', 'unknown')),
  add column uninstalled_at timestamptz;
update public.installed_apps set baseline = true;      -- anything recorded before this migration predates the policy

-- pending (waiting for the handshake), complete, or overdue (10 minutes passed without it)
create function public.device_inventory_state(p_confirmed timestamptz, p_finalized timestamptz) returns text
language sql stable set search_path = '' as $$
  select case when p_finalized is not null then 'complete'
              when p_confirmed is null then 'pending'
              when now() <= p_confirmed + interval '10 minutes' then 'pending'
              else 'overdue' end;
$$;

create function public.guard_installed_app() returns trigger
language plpgsql set search_path = '' as $$
begin
  if current_user <> 'authenticated' then return new; end if;
  if tg_op = 'INSERT' then
    new.first_seen_at := now();
    new.last_seen_at := now();
    new.uninstalled_at := null;
    new.baseline := false;                 -- only the handshake below can create a pre-existing app
  else
    if (to_jsonb(new) - array['name', 'category', 'source', 'last_seen_at', 'uninstalled_at'])
       is distinct from (to_jsonb(old) - array['name', 'category', 'source', 'last_seen_at', 'uninstalled_at']) then
      raise exception 'forbidden_column_change' using errcode = '42501';
    end if;
    -- Once the phone reports an app removed, it is no longer "present when supervision began": if it comes back it is a
    -- new app and follows the child's new-app policy. Only this trigger can clear the flag; the phone cannot set it.
    if new.uninstalled_at is not null and old.uninstalled_at is null then new.baseline := false; end if;
  end if;
  return new;
end $$;
create trigger a_guard_installed_app before insert or update on public.installed_apps
  for each row execute function public.guard_installed_app();

drop policy apps_delete on public.installed_apps;
revoke delete on public.installed_apps from authenticated;

-- The one and only way an app becomes "present when supervision began".
-- The phone sends the full list it saw when the child confirmed pairing, plus its own fingerprint of that list:
-- md5 of the package ids, sorted in plain byte order, joined with commas. The server recomputes the fingerprint.
create function public.submit_initial_inventory(p_apps jsonb, p_hash text default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare uid uuid := (select auth.uid()); d public.devices; v_hash text; v_count integer;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into d from public.devices where auth_user_id = uid for update;
  if not found or d.status <> 'active' then raise exception 'device_not_active' using errcode = '42501'; end if;
  if jsonb_typeof(p_apps) is distinct from 'array' then raise exception 'invalid_inventory' using errcode = '22023'; end if;
  if jsonb_array_length(p_apps) > 3000 then raise exception 'inventory_too_large' using errcode = '22023'; end if;
  if exists (select 1 from jsonb_array_elements(p_apps) e
              where jsonb_typeof(e) <> 'object' or (e ->> 'package_id') is null or (e ->> 'package_id') !~ '^[A-Za-z0-9._:-]{1,200}$') then
    raise exception 'invalid_inventory' using errcode = '22023';
  end if;
  select coalesce(md5(string_agg(pid, ',' order by pid collate "C")), md5('')), count(*)::integer into v_hash, v_count
    from (select distinct e ->> 'package_id' as pid from jsonb_array_elements(p_apps) e) q;
  if p_hash is not null and p_hash <> v_hash then raise exception 'inventory_hash_mismatch' using errcode = '22023'; end if;
  if d.inventory_finalized_at is not null then
    if d.inventory_hash = v_hash then      -- a retry after a lost reply
      return jsonb_build_object('ok', true, 'already', true, 'count', d.inventory_count, 'hash', d.inventory_hash);
    end if;
    raise exception 'inventory_already_submitted' using errcode = '42501';
  end if;
  if d.confirmed_at is null or now() > d.confirmed_at + interval '10 minutes' then
    raise exception 'inventory_window_closed' using errcode = '42501';
  end if;
  insert into public.installed_apps (family_id, child_id, device_id, package_id, name, category, source, baseline)
  select d.family_id, d.child_id, d.id, e.pid,
         coalesce(nullif(left(btrim(e.nm), 120), ''), e.pid),
         coalesce(nullif(left(btrim(e.cat), 40), ''), 'other'),
         case when e.src in ('play_store', 'other_store', 'sideload', 'system') then e.src else 'unknown' end,
         true
    from (select distinct on (x ->> 'package_id') x ->> 'package_id' as pid, x ->> 'name' as nm, x ->> 'category' as cat, x ->> 'source' as src
            from jsonb_array_elements(p_apps) x order by x ->> 'package_id') e
  on conflict (device_id, package_id) do update set baseline = true, last_seen_at = now(), uninstalled_at = null;
  update public.devices set inventory_finalized_at = now(), inventory_hash = v_hash, inventory_count = v_count where id = d.id;
  perform public.log_audit(d.family_id, 'device.inventory_submitted', 'device', d.id::text, jsonb_build_object('count', v_count));
  return jsonb_build_object('ok', true, 'already', false, 'count', v_count, 'hash', v_hash);
end $$;

-- ---------------------------------------------------------------------------
-- A3 (continued)  What a device may learn about its own settings.
-- ---------------------------------------------------------------------------
create function public.get_device_context() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare uid uuid := (select auth.uid()); d public.devices; c public.children;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into d from public.devices where auth_user_id = uid;
  if not found or d.status <> 'active' then raise exception 'device_not_active' using errcode = '42501'; end if;
  select * into c from public.children where id = d.child_id;
  return jsonb_build_object(
    'server_now', now(),
    'timezone', public._family_tz(d.family_id),
    'child_id', c.id,
    'settings_version', c.settings_version,
    'settings_changed_at', c.settings_changed_at,
    'new_app_policy', c.new_app_policy,
    'inventory_state', public.device_inventory_state(d.confirmed_at, d.inventory_finalized_at));
end $$;

-- ---------------------------------------------------------------------------
-- A7  Reserved packages can never be blocked or limited.
--     Android itself refuses to suspend some critical packages, and the phone adds its own checks for the
--     current home app, dialer, keyboard and enabled accessibility services. This table is the server-side floor.
-- ---------------------------------------------------------------------------
create table public.reserved_packages (
  package_id text primary key check (char_length(package_id) between 1 and 200),
  kind       text not null check (kind in ('guardian_flow', 'emergency', 'telephony', 'alerts', 'accessibility', 'input', 'home', 'system_core')),
  reason     text not null
);
alter table public.reserved_packages enable row level security;
create policy reserved_select on public.reserved_packages for select to authenticated using (true);
revoke all on public.reserved_packages from public, anon, authenticated;
grant select on public.reserved_packages to authenticated;

insert into public.reserved_packages (package_id, kind, reason) values
  ('com.guardianflow.child',                         'guardian_flow', 'The Guardian Flow child app'),
  ('com.guardianflow.parent',                        'guardian_flow', 'The Guardian Flow parent app'),
  ('com.android.emergency',                          'emergency',     'Emergency information'),
  ('com.google.android.apps.safetyhub',              'emergency',     'Personal Safety'),
  ('com.android.cellbroadcastreceiver',              'alerts',        'Government emergency alerts'),
  ('com.google.android.cellbroadcastreceiver',       'alerts',        'Government emergency alerts'),
  ('com.android.cellbroadcastservice',               'alerts',        'Government emergency alerts'),
  ('com.google.android.cellbroadcastservice',        'alerts',        'Government emergency alerts'),
  ('com.android.phone',                              'telephony',     'Phone services, including emergency calls'),
  ('com.android.server.telecom',                     'telephony',     'Call routing, including emergency calls'),
  ('com.android.dialer',                             'telephony',     'Dialer'),
  ('com.google.android.dialer',                      'telephony',     'Dialer'),
  ('com.samsung.android.dialer',                     'telephony',     'Dialer'),
  ('com.android.incallui',                           'telephony',     'In-call screen'),
  ('com.samsung.android.incallui',                   'telephony',     'In-call screen'),
  ('com.android.providers.telephony',                'telephony',     'Telephony data'),
  ('com.android.providers.contacts',                 'telephony',     'Contacts data used by the dialer'),
  ('com.google.android.marvin.talkback',             'accessibility', 'Screen reader (Android Accessibility Suite)'),
  ('com.samsung.android.accessibility.talkback',     'accessibility', 'Screen reader'),
  ('com.google.android.apps.accessibility.voiceaccess', 'accessibility', 'Voice Access'),
  ('com.google.android.accessibility.switchaccess',  'accessibility', 'Switch Access'),
  ('com.google.android.inputmethod.latin',           'input',         'Keyboard'),
  ('com.android.inputmethod.latin',                  'input',         'Keyboard'),
  ('com.samsung.android.honeyboard',                 'input',         'Keyboard'),
  ('com.google.android.apps.nexuslauncher',          'home',          'Home screen'),
  ('com.android.launcher3',                          'home',          'Home screen'),
  ('com.sec.android.app.launcher',                   'home',          'Home screen'),
  ('android',                                        'system_core',   'Android system'),
  ('com.android.systemui',                           'system_core',   'System interface'),
  ('com.android.providers.settings',                 'system_core',   'System settings data'),
  ('com.google.android.gms',                         'system_core',   'Google Play services (notifications, location)'),
  ('com.google.android.gsf',                         'system_core',   'Google services framework'),
  ('com.google.android.webview',                     'system_core',   'WebView used by other apps'),
  ('com.android.webview',                            'system_core',   'WebView used by other apps'),
  ('com.google.android.permissioncontroller',        'system_core',   'Permission controller'),
  ('com.android.permissioncontroller',               'system_core',   'Permission controller');

update public.app_rules r set rule = 'allow', daily_limit_minutes = null, updated_at = now()
 where r.rule <> 'allow' and exists (select 1 from public.reserved_packages p where p.package_id = r.package_id);

create function public.guard_app_rule_reserved() returns trigger
language plpgsql set search_path = '' as $$
begin
  if new.rule in ('block', 'limit') and exists (select 1 from public.reserved_packages p where p.package_id = new.package_id) then
    raise exception 'package_protected' using errcode = '23514',
      detail = 'This app provides emergency calling, alerts, accessibility, input, the home screen or Guardian Flow itself and cannot be blocked or limited.';
  end if;
  return new;
end $$;
create trigger a_guard_app_rule_reserved before insert or update on public.app_rules
  for each row execute function public.guard_app_rule_reserved();

-- What a device (or the parent dashboard) should do with a package.
create function public.app_effective_policy(p_child uuid, p_package text) returns text
language plpgsql stable security definer set search_path = '' as $$
declare c public.children; r public.app_rules; a public.installed_apps;
begin
  select * into c from public.children where id = p_child
     and (public.is_family_staff(family_id) or public.is_child_of(family_id, id));
  if not found then return null; end if;
  if exists (select 1 from public.reserved_packages p where p.package_id = p_package) then return 'allow'; end if;
  select * into r from public.app_rules where child_id = p_child and package_id = p_package;
  if found then return r.rule; end if;                                  -- allow | block | limit
  select * into a from public.installed_apps where child_id = p_child and package_id = p_package
     order by baseline desc limit 1;
  if found and a.baseline then return 'allow_unreviewed'; end if;     -- present when supervision began
  return case c.new_app_policy
           when 'allow' then 'allow_unreviewed'
           when 'require_approval' then 'pending_approval'
           else 'blocked_install' end;
end $$;

-- ---------------------------------------------------------------------------
-- A9  Heartbeat permissions: fixed keys, boolean values only.
-- ---------------------------------------------------------------------------
create function public.clean_device_permissions(p jsonb) returns jsonb
language sql immutable set search_path = '' as $$
  select coalesce(
    (select jsonb_object_agg(e.key, e.value)
       from jsonb_each(case when jsonb_typeof(p) = 'object' then p else '{}'::jsonb end) e
      where e.key = any (array['usage_access', 'accessibility', 'device_owner', 'profile_owner', 'overlay', 'notifications',
                               'notification_access', 'battery_unrestricted', 'exact_alarms', 'location', 'location_background'])
        and jsonb_typeof(e.value) = 'boolean'),
    '{}'::jsonb);
$$;
-- B1: runs as the function owner so a signed-in user's UPDATE on devices (a parent renaming a phone, a phone
-- reporting its own permissions) can use the sanitizer without being given EXECUTE on it. It does not look at
-- current_user, so it cleans the value for every caller.
create function public.guard_device_permissions() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  new.permissions := public.clean_device_permissions(new.permissions);
  return new;
end $$;
create trigger b_clean_device_permissions before insert or update on public.devices
  for each row execute function public.guard_device_permissions();
update public.devices set permissions = public.clean_device_permissions(permissions)
 where permissions is distinct from public.clean_device_permissions(permissions);

-- ---------------------------------------------------------------------------
-- B3  Command states only move forward.
--     pending -> delivered | completed | failed ;  delivered -> completed | failed.
--     completed, failed and expired never change again. Writing the same status again is allowed,
--     so a phone that lost the reply to its acknowledgement can send it a second time.
--     Expiry and revocation are done by internal functions, which are not subject to this check.
-- ---------------------------------------------------------------------------
create or replace function public.guard_command_update() returns trigger
language plpgsql set search_path = '' as $$
begin
  if current_user <> 'authenticated' then return new; end if;
  if (to_jsonb(new) - array['status', 'updated_at']) is distinct from (to_jsonb(old) - array['status', 'updated_at']) then
    raise exception 'forbidden_column_change' using errcode = '42501';
  end if;
  if new.status is distinct from old.status
     and not ((old.status = 'pending'   and new.status in ('delivered', 'completed', 'failed'))
           or (old.status = 'delivered' and new.status in ('completed', 'failed'))) then
    raise exception 'invalid_command_transition' using errcode = '22023';
  end if;
  return new;
end $$;

-- ---------------------------------------------------------------------------
-- B4  A family's own helper for "is location sharing on for this child" is the only caller allowed to learn it.
--     Same rule as _family_tz: a verified parent of the child's family, or that child's active phone.
--     (Used by the location insert policy, which runs as the signed-in phone.)
-- ---------------------------------------------------------------------------
create or replace function public.child_location_enabled(cid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce((select c.location_sharing_enabled from public.children c
                    where c.id = cid
                      and (public.is_family_staff(c.family_id)
                           or exists (select 1 from public.devices d
                                       where d.child_id = cid and d.auth_user_id = (select auth.uid()) and d.status = 'active'))), false);
$$;

-- ---------------------------------------------------------------------------
-- B5  The device limit holds even when two phones are linked at the same moment.
--     redeem_pairing_code counts seats and then inserts; two requests running together could both
--     see a free seat. This trigger takes a lock per family, counts again and refuses the second one.
--     It counts the same rows redeem_pairing_code counts and, like it, does not count the phone being replaced.
-- ---------------------------------------------------------------------------
create function public.guard_device_limit() returns trigger
language plpgsql security definer set search_path = '' as $$
declare v_max integer; v_used integer;
begin
  if new.status not in ('pending', 'active') then return new; end if;
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('guardian-flow-devices:' || new.family_id::text, 0));
  select p.max_devices into v_max
    from public.subscriptions s join public.subscription_plans p on p.id = s.plan_id
   where s.family_id = new.family_id;
  select count(*) into v_used from public.devices d
   where d.family_id = new.family_id
     and (d.status = 'active' or (d.status = 'pending' and d.pending_expires_at > now()))
     and d.id is distinct from new.replaces_device_id;
  if v_max is not null and v_used >= v_max then
    raise exception 'device_limit_reached' using errcode = 'P0001';
  end if;
  return new;
end $$;
create trigger a_guard_device_limit before insert on public.devices
  for each row execute function public.guard_device_limit();

-- ---------------------------------------------------------------------------
-- B6  Pairing requests that were never confirmed are cleaned up.
--     An unconfirmed request holds no seat after its 10 minutes, but its row and its anonymous
--     sign-in account stayed forever. After one more day both are removed. Only anonymous accounts
--     that belong to no family are deleted; a confirmed phone is never touched.
-- ---------------------------------------------------------------------------
create function public.purge_expired_pairings() returns integer
language plpgsql security definer set search_path = '' as $$
declare r record; n integer := 0;
begin
  for r in select d.id, d.auth_user_id from public.devices d
            where d.status = 'pending' and d.pending_expires_at < now() - interval '1 day'
            for update skip locked
  loop
    delete from public.devices where id = r.id;
    if r.auth_user_id is not null
       and not exists (select 1 from public.family_members m where m.user_id = r.auth_user_id)
       and not exists (select 1 from public.devices o where o.auth_user_id = r.auth_user_id) then
      delete from auth.users u where u.id = r.auth_user_id and u.is_anonymous;
    end if;
    n := n + 1;
  end loop;
  return n;
end $$;
do $$ begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.schedule('guardian-flow-purge-pairings', '17 3 * * *', 'select public.purge_expired_pairings()');
  end if;
end $$;

-- ---------------------------------------------------------------------------
-- Privileges (same pattern as 0006): internal functions stay internal.
-- ---------------------------------------------------------------------------
revoke all on function public.expire_stale_commands(), public._family_tz(uuid), public.guard_usage_row(),
  public.bump_on_family_timezone(), public.device_inventory_state(timestamptz, timestamptz), public.guard_installed_app(),
  public.submit_initial_inventory(jsonb, text), public.guard_app_rule_reserved(), public.clean_device_permissions(jsonb),
  public.guard_device_permissions(), public.get_device_context(), public.app_effective_policy(uuid, text),
  public.guard_device_limit(), public.purge_expired_pairings()
  from public, anon, authenticated;
grant execute on function public.get_device_context(), public.app_effective_policy(uuid, text),
  public.submit_initial_inventory(jsonb, text) to authenticated;
-- The lookup helpers are called from guard triggers that run as the signed-in user, so they must be executable.
-- _family_tz() and child_location_enabled() answer only for the caller's own family or child (B2, B4);
-- device_inventory_state() is a pure function of two timestamps.
grant execute on function public._family_tz(uuid), public.device_inventory_state(timestamptz, timestamptz) to authenticated;
-- bump_settings_version() and bump_child_settings_version() keep the privileges set in 0006
-- (create or replace preserves them); expire_stale_commands() stays internal.

commit;
