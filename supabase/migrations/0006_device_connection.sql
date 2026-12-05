-- =============================================================================
-- 0006 — Device connection: on-device confirmation, identification, status,
-- heartbeat / last sync, reconnection, settings-sync acknowledgement.
--
-- Pairing is now two-step and CONSENT-BASED:
--   1. parent creates a code / QR            (create_pairing_code)
--   2. child device redeems it               (redeem_pairing_code)  -> device is PENDING, has no access
--   3. the person holding the device sees who is asking to link and taps
--      "Allow" (confirm_device_pairing) or "Decline" (decline_device_pairing).
-- Only step 3 grants any access. Nothing is linked silently.
-- =============================================================================

-- ---- columns ---------------------------------------------------------------
alter table public.devices drop constraint devices_status_check;
alter table public.devices add constraint devices_status_check check (status in ('pending', 'active', 'revoked'));

alter table public.devices
  add column install_id               text check (install_id is null or char_length(install_id) between 16 and 64),
  add column pairing_pin              text check (pairing_pin is null or pairing_pin ~ '^[0-9]{4}$'),
  add column pending_expires_at       timestamptz,
  add column replaces_device_id       uuid references public.devices (id) on delete set null,
  add column confirmed_at             timestamptz,
  add column last_sync_at             timestamptz,
  add column permissions              jsonb not null default '{}'::jsonb
                                      check (jsonb_typeof(permissions) = 'object' and pg_column_size(permissions) <= 1024),
  add column applied_settings_version bigint,
  add column offline_notified_at      timestamptz;
create index devices_install_idx on public.devices (family_id, install_id) where install_id is not null;

alter table public.device_pairing_codes add column replaces_device_id uuid references public.devices (id) on delete set null;

-- Backfill: devices created before this migration were already confirmed.
update public.devices set confirmed_at = linked_at where status = 'active' and confirmed_at is null;

-- ---- settings version (lets the dashboard show "applied on device" honestly) --
alter table public.children add column settings_version bigint not null default 1;

create function public.bump_settings_version() returns trigger
language plpgsql security definer set search_path = '' as $$
declare cid uuid := coalesce(new.child_id, old.child_id);
begin
  update public.children set settings_version = settings_version + 1 where id = cid;
  return null;
end $$;

create trigger z_bump_app_rules   after insert or update or delete on public.app_rules            for each row execute function public.bump_settings_version();
create trigger z_bump_web_set     after insert or update or delete on public.web_filter_settings   for each row execute function public.bump_settings_version();
create trigger z_bump_web_rules   after insert or update or delete on public.web_filter_rules      for each row execute function public.bump_settings_version();
create trigger z_bump_schedules   after insert or update or delete on public.schedules             for each row execute function public.bump_settings_version();

create function public.bump_child_settings_version() returns trigger
language plpgsql set search_path = '' as $$
begin
  if (new.daily_limit_minutes is distinct from old.daily_limit_minutes
      or new.location_sharing_enabled is distinct from old.location_sharing_enabled) then
    new.settings_version := old.settings_version + 1;
  end if;
  return new;
end $$;
create trigger y_bump_child_settings before update on public.children for each row execute function public.bump_child_settings_version();

-- ---- guard: what a device may report about itself ---------------------------
create or replace function public.guard_device_update() returns trigger
language plpgsql set search_path = '' as $$
declare allowed text[];
begin
  if current_user <> 'authenticated' then return new; end if;
  if public.is_family_staff(old.family_id) then
    allowed := array['name', 'updated_at'];                                   -- parents may only rename
  else
    allowed := array['model', 'os_version', 'app_version', 'battery_level', 'last_seen_at', 'last_sync_at',
                     'permissions', 'applied_settings_version', 'updated_at'];  -- the device reports telemetry only
  end if;
  if (to_jsonb(new) - allowed) is distinct from (to_jsonb(old) - allowed) then
    raise exception 'forbidden_column_change' using errcode = '42501';
  end if;
  return new;
end $$;

-- ---- connection state (single definition of online/offline) -----------------
-- Android's WorkManager cannot run more often than every 15 minutes and iOS gives
-- no guarantees, so "online" means "reported within the last 30 minutes".
create function public.device_connection_state(p_status text, p_last_seen timestamptz) returns text
language sql stable set search_path = '' as $$
  select case
    when p_status = 'pending' then 'pending'
    when p_status = 'revoked' then 'removed'
    when p_last_seen is null then 'offline'
    when p_last_seen > now() - interval '30 minutes' then 'online'
    when p_last_seen > now() - interval '6 hours' then 'delayed'
    else 'offline'
  end;
$$;

-- ---- parent: pairing code (also used for reconnection) ----------------------
drop function public.create_pairing_code(uuid);
create function public.create_pairing_code(p_child_id uuid, p_replaces_device_id uuid default null)
returns table (pairing_code text, code_expires_at timestamptz)
language plpgsql security definer set search_path = '' as $$
declare v_family uuid; v_code text; v_exp timestamptz := now() + interval '15 minutes';
begin
  select c.family_id into v_family from public.children c where c.id = p_child_id;
  if v_family is null or not public.is_family_staff(v_family) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  if p_replaces_device_id is not null and not exists (
       select 1 from public.devices d where d.id = p_replaces_device_id and d.family_id = v_family and d.child_id = p_child_id) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  delete from public.device_pairing_codes
    where family_id = v_family and ((child_id = p_child_id and redeemed_at is null) or created_at < now() - interval '1 day');
  v_code := public._random_code(10);
  insert into public.device_pairing_codes (family_id, child_id, code_hash, created_by, expires_at, replaces_device_id)
    values (v_family, p_child_id, public._hash(v_code), (select auth.uid()), v_exp, p_replaces_device_id);
  perform public.log_audit(v_family, 'pairing_code.created', 'child', p_child_id::text,
                           jsonb_build_object('reconnect', p_replaces_device_id is not null));
  return query select v_code, v_exp;
end $$;

-- ---- child device: step 2, redeem -> PENDING (no access yet) ----------------
drop function public.redeem_pairing_code(text, text, text, text, text, text);
create function public.redeem_pairing_code(
  p_code text, p_device_name text, p_platform text,
  p_model text default null, p_os_version text default null, p_app_version text default null,
  p_install_id text default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := (select auth.uid());
  v_norm text; v_pc public.device_pairing_codes; v_child public.children; v_family public.families;
  v_dev uuid; v_fails int; v_max int; v_used int; v_pin text; v_exp timestamptz := now() + interval '10 minutes';
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  if not exists (select 1 from auth.users u where u.id = uid and u.is_anonymous) then
    raise exception 'device_session_required' using errcode = '42501';
  end if;
  if exists (select 1 from public.family_members where user_id = uid) then
    raise exception 'already_linked' using errcode = 'P0001';
  end if;
  if p_platform not in ('android', 'ios') then raise exception 'invalid_platform' using errcode = '22023'; end if;

  select count(*) into v_fails from public.pairing_attempts
    where user_id = uid and not succeeded and attempted_at > now() - interval '15 minutes';
  if v_fails >= 8 then return jsonb_build_object('ok', false, 'error', 'too_many_attempts'); end if;

  v_norm := translate(upper(regexp_replace(coalesce(p_code, ''), '[^A-Za-z0-9]', '', 'g')), 'OIL', '011');
  select * into v_pc from public.device_pairing_codes
    where code_hash = public._hash(v_norm) and redeemed_at is null and expires_at > now()
    for update;
  if not found or char_length(v_norm) <> 10 then
    insert into public.pairing_attempts (user_id, succeeded) values (uid, false);
    return jsonb_build_object('ok', false, 'error', 'invalid_or_expired_code');
  end if;

  -- a device that scans again replaces its own earlier unconfirmed request
  delete from public.devices where auth_user_id = uid and status = 'pending';

  -- unconfirmed requests older than their window no longer hold a seat
  delete from public.devices where family_id = v_pc.family_id and status = 'pending' and pending_expires_at < now()
    and auth_user_id is null;
  select p.max_devices into v_max from public.subscriptions s join public.subscription_plans p on p.id = s.plan_id
    where s.family_id = v_pc.family_id;
  select count(*) into v_used from public.devices d
    where d.family_id = v_pc.family_id
      and (d.status = 'active' or (d.status = 'pending' and d.pending_expires_at > now()))
      and d.id is distinct from v_pc.replaces_device_id;
  if v_max is not null and v_used >= v_max then
    return jsonb_build_object('ok', false, 'error', 'device_limit_reached');
  end if;

  select * into v_child from public.children where id = v_pc.child_id;
  select * into v_family from public.families where id = v_pc.family_id;
  v_pin := lpad((floor(random() * 10000))::int::text, 4, '0');

  insert into public.devices (family_id, child_id, auth_user_id, name, platform, model, os_version, app_version,
                              install_id, status, pairing_pin, pending_expires_at, replaces_device_id, last_seen_at)
    values (v_pc.family_id, v_pc.child_id, uid,
            coalesce(nullif(left(btrim(coalesce(p_device_name, '')), 60), ''), 'Device'),
            p_platform, left(p_model, 80), left(p_os_version, 40), left(p_app_version, 40),
            nullif(left(p_install_id, 64), ''), 'pending', v_pin, v_exp, v_pc.replaces_device_id, now())
    returning id into v_dev;
  update public.device_pairing_codes set redeemed_at = now(), redeemed_device_id = v_dev where id = v_pc.id;
  insert into public.pairing_attempts (user_id, succeeded) values (uid, true);
  perform public.log_audit(v_pc.family_id, 'device.pairing_requested', 'device', v_dev::text, jsonb_build_object('child_id', v_pc.child_id));

  -- Everything the child device needs to show its consent screen. It has no table access yet.
  return jsonb_build_object('ok', true, 'pending', true, 'device_id', v_dev, 'pin', v_pin, 'expires_at', v_exp,
                            'child_name', v_child.name, 'family_name', v_family.name,
                            'is_reconnect', v_pc.replaces_device_id is not null,
                            'location_sharing_requested', v_child.location_sharing_enabled);
end $$;

-- ---- child device: step 3a, explicit consent --------------------------------
create function public.confirm_device_pairing() returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := (select auth.uid());
  d public.devices; old public.devices; v_child public.children;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  if not exists (select 1 from auth.users u where u.id = uid and u.is_anonymous) then
    raise exception 'device_session_required' using errcode = '42501';
  end if;
  select * into d from public.devices where auth_user_id = uid and status = 'pending' for update;
  if not found then return jsonb_build_object('ok', false, 'error', 'no_pending_pairing'); end if;
  if d.pending_expires_at < now() then return jsonb_build_object('ok', false, 'error', 'pairing_expired'); end if;

  -- Reconnection / reinstall: the superseded device record is removed and its login destroyed.
  for old in
    select * from public.devices o
     where o.id <> d.id and o.family_id = d.family_id and o.child_id = d.child_id and o.status <> 'revoked'
       and o.status <> 'pending'
       and (o.id = d.replaces_device_id or (d.install_id is not null and o.install_id = d.install_id))
  loop
    update public.devices set status = 'revoked', revoked_at = now() where id = old.id;
    update public.device_commands set status = 'expired' where device_id = old.id and status in ('pending', 'delivered');
    perform public.log_audit(old.family_id, 'device.replaced', 'device', old.id::text, jsonb_build_object('by', d.id));
    if old.auth_user_id is not null then delete from auth.users where id = old.auth_user_id; end if;
  end loop;

  insert into public.family_members (family_id, user_id, role, child_id) values (d.family_id, uid, 'child', d.child_id);
  update public.devices
     set status = 'active', confirmed_at = now(), linked_at = now(), last_seen_at = now(),
         pairing_pin = null, pending_expires_at = null
   where id = d.id;
  select * into v_child from public.children where id = d.child_id;
  insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
    values (d.family_id, d.child_id, d.id, 'device_linked', 'info',
            'Device linked to ' || v_child.name, d.name || ' was linked after confirmation on the device.');
  perform public.log_audit(d.family_id, 'device.linked', 'device', d.id::text, jsonb_build_object('child_id', d.child_id));
  return jsonb_build_object('ok', true, 'device_id', d.id, 'child_id', d.child_id, 'child_name', v_child.name, 'family_id', d.family_id);
end $$;

-- ---- child device: step 3b, decline -----------------------------------------
create function public.decline_device_pairing() returns jsonb
language plpgsql security definer set search_path = '' as $$
declare uid uuid := (select auth.uid()); d public.devices;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  if not exists (select 1 from auth.users u where u.id = uid and u.is_anonymous) then
    raise exception 'device_session_required' using errcode = '42501';
  end if;
  select * into d from public.devices where auth_user_id = uid and status = 'pending';
  if not found then return jsonb_build_object('ok', false, 'error', 'no_pending_pairing'); end if;
  delete from public.devices where id = d.id;
  insert into public.notifications (family_id, child_id, type, severity, title, body)
    values (d.family_id, d.child_id, 'device_pairing_declined', 'warning',
            'Device link was declined', d.name || ' was not linked: it was declined on the device.');
  perform public.log_audit(d.family_id, 'device.pairing_declined', 'device', d.id::text, jsonb_build_object('child_id', d.child_id));
  delete from auth.users where id = uid;     -- the anonymous session ends
  return jsonb_build_object('ok', true);
end $$;

-- ---- parent: remove a device or cancel a pending request --------------------
create or replace function public.revoke_device(p_device_id uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare d public.devices;
begin
  select * into d from public.devices where id = p_device_id;
  if not found or not public.is_family_staff(d.family_id) then raise exception 'forbidden' using errcode = '42501'; end if;
  if d.status = 'revoked' then return; end if;
  if d.status = 'pending' then
    delete from public.devices where id = d.id;
    perform public.log_audit(d.family_id, 'device.pairing_cancelled', 'device', d.id::text, jsonb_build_object('child_id', d.child_id));
  else
    update public.devices set status = 'revoked', revoked_at = now() where id = d.id;
    update public.device_commands set status = 'expired' where device_id = d.id and status in ('pending', 'delivered');
    perform public.log_audit(d.family_id, 'device.revoked', 'device', d.id::text, jsonb_build_object('child_id', d.child_id));
  end if;
  if d.auth_user_id is not null then delete from auth.users where id = d.auth_user_id; end if;
end $$;

-- ---- child device: heartbeat / sync report ----------------------------------
create function public.device_heartbeat(
  p_battery smallint default null, p_app_version text default null, p_os_version text default null,
  p_model text default null, p_permissions jsonb default null,
  p_applied_settings_version bigint default null, p_synced boolean default false)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare uid uuid := (select auth.uid()); d public.devices; v_ver bigint; v_child public.children;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into d from public.devices where auth_user_id = uid for update;
  if not found or d.status <> 'active' then raise exception 'device_not_active' using errcode = '42501'; end if;
  if p_permissions is not null and (jsonb_typeof(p_permissions) <> 'object' or pg_column_size(p_permissions) > 1024) then
    raise exception 'invalid_permissions' using errcode = '22023';
  end if;
  if p_battery is not null and p_battery not between 0 and 100 then raise exception 'invalid_battery' using errcode = '22023'; end if;

  update public.devices set
      last_seen_at = now(),
      last_sync_at = case when p_synced then now() else last_sync_at end,
      battery_level = coalesce(p_battery, battery_level),
      app_version = coalesce(left(p_app_version, 40), app_version),
      os_version = coalesce(left(p_os_version, 40), os_version),
      model = coalesce(left(p_model, 80), model),
      permissions = coalesce(p_permissions, permissions),
      applied_settings_version = coalesce(p_applied_settings_version, applied_settings_version),
      offline_notified_at = null
    where id = d.id;

  if d.offline_notified_at is not null then
    insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
      values (d.family_id, d.child_id, d.id, 'device_online', 'info', d.name || ' is back online', 'The device reconnected.');
  end if;
  select * into v_child from public.children where id = d.child_id;
  return jsonb_build_object('ok', true, 'server_time', now(), 'device_id', d.id, 'child_id', d.child_id,
                            'settings_version', v_child.settings_version);
end $$;

-- ---- offline detection (internal; run on a schedule) ------------------------
create function public.detect_offline_devices() returns integer
language plpgsql security definer set search_path = '' as $$
declare r record; n integer := 0;
begin
  for r in select * from public.devices
            where status = 'active' and offline_notified_at is null and coalesce(last_seen_at, linked_at) < now() - interval '6 hours'
  loop
    update public.devices set offline_notified_at = now() where id = r.id;
    insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
      values (r.family_id, r.child_id, r.id, 'device_offline', 'warning', r.name || ' has not connected for 6 hours',
              'The device may be switched off, offline, or the app may have been closed or removed. Settings last synced to it may still apply.');
    n := n + 1;
  end loop;
  return n;
end $$;

do $$
begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.schedule('guardian-flow-offline-detect', '*/10 * * * *', 'select public.detect_offline_devices()');
  end if;
end $$;

-- children rows are readable by the child's own device (RLS applies): lets it resync on a version change.
do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    alter publication supabase_realtime add table public.children;
  end if;
end $$;

-- ---- privileges --------------------------------------------------------------
revoke all on function public.create_pairing_code(uuid, uuid), public.redeem_pairing_code(text, text, text, text, text, text, text),
  public.confirm_device_pairing(), public.decline_device_pairing(),
  public.device_heartbeat(smallint, text, text, text, jsonb, bigint, boolean),
  public.device_connection_state(text, timestamptz), public.detect_offline_devices(),
  public.bump_settings_version(), public.bump_child_settings_version() from public, anon, authenticated;
grant execute on function public.create_pairing_code(uuid, uuid), public.redeem_pairing_code(text, text, text, text, text, text, text),
  public.confirm_device_pairing(), public.decline_device_pairing(),
  public.device_heartbeat(smallint, text, text, text, jsonb, bigint, boolean),
  public.device_connection_state(text, timestamptz) to authenticated;
-- detect_offline_devices() and the bump triggers stay internal.
