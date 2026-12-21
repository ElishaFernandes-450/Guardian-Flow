-- A family-wide "master" unlock code: unlike the per-child access codes in create_access_code /
-- redeem_access_code (one-time, 5-120 minutes, tied to one child), this one stays valid - on any
-- child's phone in the family - until the admin replaces or clears it. Built at the account
-- owner's explicit, repeated request, for their own single-family use: they are the only admin,
-- there is only one family, and they understand it is reusable rather than one-time. Same 6-digit
-- numeric code space and the same 5-attempts/10-minutes throttle as the per-child codes (via the
-- existing access_code_attempts table) - no weaker than what already exists.

alter table public.families add column if not exists master_code_hash text;
alter table public.families add column if not exists master_code_minutes integer not null default 60;
alter table public.families add column if not exists master_code_set_at timestamptz;

-- Admin-only: set (or replace) the family's master code. p_minutes is how long each use unlocks a
-- phone for (same 5-720 minute bounds as the existing per-child codes, just a higher ceiling since
-- this is meant to cover "I need the phone open for a while", not a quick peek).
create or replace function public.set_family_master_code(p_family_id uuid, p_code text, p_minutes integer default 60)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_code text := regexp_replace(coalesce(p_code, ''), '\D', '', 'g');
  v_min integer := greatest(5, least(coalesce(p_minutes, 60), 720));
begin
  if not public.is_family_admin(p_family_id) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  if length(v_code) < 6 then
    raise exception 'code_too_short' using errcode = '22023';
  end if;
  update public.families
    set master_code_hash = public._hash(p_family_id::text || ':master:' || v_code),
        master_code_minutes = v_min,
        master_code_set_at = now()
    where id = p_family_id;
  perform public.log_audit(p_family_id, 'master_code.set', 'family', p_family_id::text, jsonb_build_object('minutes', v_min));
  return jsonb_build_object('ok', true, 'minutes', v_min);
end;
$$;

revoke all on function public.set_family_master_code(uuid, text, integer) from public, anon, authenticated;
grant execute on function public.set_family_master_code(uuid, text, integer) to authenticated;

-- Admin-only: turn the master code off without setting a new one.
create or replace function public.clear_family_master_code(p_family_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
  if not public.is_family_admin(p_family_id) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  update public.families set master_code_hash = null, master_code_set_at = null where id = p_family_id;
  perform public.log_audit(p_family_id, 'master_code.cleared', 'family', p_family_id::text, '{}'::jsonb);
  return jsonb_build_object('ok', true);
end;
$$;

revoke all on function public.clear_family_master_code(uuid) from public, anon, authenticated;
grant execute on function public.clear_family_master_code(uuid) to authenticated;

-- Admin-only: whether a master code is currently set, and for how long each use unlocks a phone.
-- Never returns the code itself - the parent is expected to have saved it themselves when they set it.
create or replace function public.family_master_code_status(p_family_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare f public.families;
begin
  if not public.is_family_admin(p_family_id) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  select * into f from public.families where id = p_family_id;
  return jsonb_build_object('is_set', f.master_code_hash is not null, 'minutes', f.master_code_minutes, 'set_at', f.master_code_set_at);
end;
$$;

revoke all on function public.family_master_code_status(uuid) from public, anon, authenticated;
grant execute on function public.family_master_code_status(uuid) to authenticated;

-- Extend the existing child-phone unlock path: if a per-child access code doesn't match, fall back
-- to the family's master code before giving up. Everything above the fallback is unchanged from
-- the original redeem_access_code.
create or replace function public.redeem_access_code(p_code text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  uid uuid := (select auth.uid());
  d public.devices;
  v_recent integer;
  ac public.access_codes;
  v_code text := regexp_replace(coalesce(p_code, ''), '\D', '', 'g');
  v_family public.families;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into d from public.devices where auth_user_id = uid and status = 'active';
  if not found then raise exception 'device_not_active' using errcode = '42501'; end if;

  select count(*) into v_recent from public.access_code_attempts where device_id = d.id and attempted_at > now() - interval '10 minutes';
  if v_recent >= 5 then return jsonb_build_object('ok', false, 'error', 'too_many_attempts'); end if;
  insert into public.access_code_attempts (device_id) values (d.id);

  select * into ac from public.access_codes
    where child_id = d.child_id and used_at is null and expires_at > now() and code_hash = public._hash(d.child_id::text || ':' || v_code)
    for update;

  if found then
    update public.access_codes set used_at = now() where id = ac.id;
    update public.child_controls set bonus_until = now() + make_interval(mins => ac.minutes), locked_at = null where child_id = d.child_id;
    insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
      values (d.family_id, d.child_id, d.id, 'access_code_used', 'info', 'Parent access code was used', 'The phone was unlocked for ' || ac.minutes || ' minutes.');
    perform public.log_audit(d.family_id, 'access_code.used', 'child', d.child_id::text, jsonb_build_object('minutes', ac.minutes));
    return jsonb_build_object('ok', true, 'minutes', ac.minutes);
  end if;

  select * into v_family from public.families where id = d.family_id;
  if v_family.master_code_hash is not null and length(v_code) >= 6
     and v_family.master_code_hash = public._hash(d.family_id::text || ':master:' || v_code) then
    update public.child_controls set bonus_until = now() + make_interval(mins => v_family.master_code_minutes), locked_at = null where child_id = d.child_id;
    insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
      values (d.family_id, d.child_id, d.id, 'master_code_used', 'info', 'Master unlock code was used', 'The phone was unlocked for ' || v_family.master_code_minutes || ' minutes.');
    perform public.log_audit(d.family_id, 'master_code.used', 'child', d.child_id::text, jsonb_build_object('minutes', v_family.master_code_minutes));
    return jsonb_build_object('ok', true, 'minutes', v_family.master_code_minutes);
  end if;

  return jsonb_build_object('ok', false, 'error', 'wrong_code', 'attempts_left', greatest(0, 4 - v_recent));
end;
$$;

revoke all on function public.redeem_access_code(text) from public, anon;
grant execute on function public.redeem_access_code(text) to authenticated;
