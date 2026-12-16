-- 0010: a parent must approve every phone before it can join a family.
--
-- Problem fixed (found by review of 0006): confirm_device_pairing() let a phone join as soon as the phone's own
-- user tapped Confirm. No parent action was required, the 4-digit PIN came from random() and was kept in clear
-- text, and the PIN was only ever "compared by eye" by the parent.
--
-- New flow:
--   1. redeem_pairing_code()   phone asks to join; gets a 6-digit PIN made with a cryptographically secure source.
--                              Only a salted hash of the PIN is stored, in a closed table. The family is notified.
--   2. approve_device_pairing()  a parent (admin or parent role, verified e-mail) types the PIN shown on the phone.
--                              Wrong PINs are counted; 5 wrong tries cancel the request.
--   3. confirm_device_pairing()  the phone's own Confirm only works AFTER step 2, and the approving parent must
--                              still be a parent of the family at that moment.
--
-- Not in this migration (planned, see the build register): extra sign-in check (MFA) for the approving parent,
-- a separate approval step for replacing a phone, and a cap across many throw-away anonymous accounts.
-- This migration does NOT touch the migration-0009 sequence question and does not replace migration 0009.
begin;

-- ---------------------------------------------------------------- closed table for the PIN hash
create table public.device_pairing_secrets (
  device_id  uuid primary key references public.devices (id) on delete cascade,
  pin_hash   text not null,
  attempts   smallint not null default 0 check (attempts >= 0),
  created_at timestamptz not null default now()
);
alter table public.device_pairing_secrets enable row level security;   -- no policy and no grant: no client access at all
revoke all on public.device_pairing_secrets from public, anon, authenticated;

alter table public.devices
  add column approved_at timestamptz,
  add column approved_by uuid;

-- A PIN is never kept in the clear any more.
update public.devices set pairing_pin = null where pairing_pin is not null;

-- ---------------------------------------------------------------- step 1: redeem (same signature as 0006)
create or replace function public.redeem_pairing_code(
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

  delete from public.devices where auth_user_id = uid and status = 'pending';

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
  -- 6 digits from gen_random_uuid(), which PostgreSQL fills from its cryptographically secure generator
  -- (the first 8 hex characters are all random; the fixed version bits sit later in the value).
  v_pin := lpad(((('x' || substr(replace(gen_random_uuid()::text, '-', ''), 1, 8))::bit(32)::bigint) % 1000000)::text, 6, '0');

  insert into public.devices (family_id, child_id, auth_user_id, name, platform, model, os_version, app_version,
                              install_id, status, pairing_pin, pending_expires_at, replaces_device_id, last_seen_at)
    values (v_pc.family_id, v_pc.child_id, uid,
            coalesce(nullif(left(btrim(coalesce(p_device_name, '')), 60), ''), 'Device'),
            p_platform, left(p_model, 80), left(p_os_version, 40), left(p_app_version, 40),
            nullif(left(p_install_id, 64), ''), 'pending', null, v_exp, v_pc.replaces_device_id, now())
    returning id into v_dev;
  insert into public.device_pairing_secrets (device_id, pin_hash) values (v_dev, public._hash(v_dev::text || ':' || v_pin));
  update public.device_pairing_codes set redeemed_at = now(), redeemed_device_id = v_dev where id = v_pc.id;
  insert into public.pairing_attempts (user_id, succeeded) values (uid, true);
  insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
    values (v_pc.family_id, v_pc.child_id, v_dev, 'pairing_requested', 'warning',
            'A phone wants to join ' || v_child.name,
            'Open Children & devices and type the 6-digit PIN shown on the phone to approve it. If you do not recognise it, cancel the request.');
  perform public.log_audit(v_pc.family_id, 'device.pairing_requested', 'device', v_dev::text, jsonb_build_object('child_id', v_pc.child_id));

  return jsonb_build_object('ok', true, 'pending', true, 'device_id', v_dev, 'pin', v_pin, 'expires_at', v_exp,
                            'child_name', v_child.name, 'family_name', v_family.name,
                            'is_reconnect', v_pc.replaces_device_id is not null,
                            'location_sharing_requested', v_child.location_sharing_enabled,
                            'awaiting_guardian_approval', true);
end $$;

-- ---------------------------------------------------------------- step 2: the parent approves
create function public.approve_device_pairing(p_device_id uuid, p_pin text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  d public.devices; s public.device_pairing_secrets;
  v_pin text := regexp_replace(coalesce(p_pin, ''), '[^0-9]', '', 'g');
begin
  select * into d from public.devices where id = p_device_id for update;
  if not found or not public.is_family_staff(d.family_id) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  if d.status <> 'pending' or d.pending_expires_at is null or d.pending_expires_at < now() then
    return jsonb_build_object('ok', false, 'error', 'request_expired_or_handled');
  end if;
  if d.approved_at is not null then
    return jsonb_build_object('ok', true, 'already_approved', true);
  end if;
  select * into s from public.device_pairing_secrets where device_id = d.id for update;
  if not found then return jsonb_build_object('ok', false, 'error', 'request_expired_or_handled'); end if;
  if s.attempts >= 5 then return jsonb_build_object('ok', false, 'error', 'too_many_attempts'); end if;

  if char_length(v_pin) <> 6 or s.pin_hash <> public._hash(d.id::text || ':' || v_pin) then
    update public.device_pairing_secrets set attempts = attempts + 1 where device_id = d.id;
    if s.attempts + 1 >= 5 then
      update public.devices set pending_expires_at = now() where id = d.id;   -- cancels the request
      perform public.log_audit(d.family_id, 'device.pairing_locked', 'device', d.id::text, '{}'::jsonb);
      return jsonb_build_object('ok', false, 'error', 'too_many_attempts');
    end if;
    perform public.log_audit(d.family_id, 'device.pairing_wrong_pin', 'device', d.id::text, '{}'::jsonb);
    return jsonb_build_object('ok', false, 'error', 'wrong_pin', 'attempts_left', 4 - s.attempts);
  end if;

  update public.devices set approved_at = now(), approved_by = (select auth.uid()) where id = d.id;
  delete from public.device_pairing_secrets where device_id = d.id;
  perform public.log_audit(d.family_id, 'device.pairing_approved', 'device', d.id::text, jsonb_build_object('child_id', d.child_id));
  return jsonb_build_object('ok', true, 'device_id', d.id);
end $$;

-- ---------------------------------------------------------------- step 3: the phone confirms, only after approval
create or replace function public.confirm_device_pairing() returns jsonb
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
  if d.approved_at is null then
    return jsonb_build_object('ok', false, 'error', 'awaiting_guardian_approval');
  end if;
  -- Re-check at the moment of joining: the approving person must still be a parent of this family.
  if not exists (select 1 from public.family_members fm
                  where fm.family_id = d.family_id and fm.user_id = d.approved_by and fm.role in ('admin', 'parent')) then
    return jsonb_build_object('ok', false, 'error', 'approver_no_longer_valid');
  end if;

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
            'Device linked to ' || v_child.name, d.name || ' was linked after a parent approved it and the device confirmed.');
  perform public.log_audit(d.family_id, 'device.linked', 'device', d.id::text, jsonb_build_object('child_id', d.child_id));
  return jsonb_build_object('ok', true, 'device_id', d.id, 'child_id', d.child_id, 'child_name', v_child.name, 'family_id', d.family_id);
end $$;

-- ---------------------------------------------------------------- privileges (same pattern as 0005-0007)
revoke all on function public.approve_device_pairing(uuid, text) from public, anon, authenticated;
grant execute on function public.approve_device_pairing(uuid, text) to authenticated;

commit;
