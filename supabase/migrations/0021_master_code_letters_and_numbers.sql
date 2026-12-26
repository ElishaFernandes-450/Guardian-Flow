-- The family master unlock code (0015) was numeric-only (it stripped every non-digit character
-- before hashing or comparing). The account owner asked for a 6-7 character code that can mix
-- letters and numbers, so this makes both the "set" and "check" side of that same feature accept
-- letters too, case-insensitively (typed lowercase or uppercase, it's stored and compared the
-- same way, so there is nothing fiddly to remember about capitals). Nothing else about the
-- feature changes: still admin-only to set, still only a salted hash is ever stored, still the
-- same 5-attempts/10-minutes throttle via access_code_attempts, still family-wide rather than
-- per-child.

create or replace function public.set_family_master_code(p_family_id uuid, p_code text, p_minutes integer default 60)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_code text := regexp_replace(upper(coalesce(p_code, '')), '[^A-Z0-9]', '', 'g');
  v_min integer := greatest(5, least(coalesce(p_minutes, 60), 720));
begin
  if not public.is_family_admin(p_family_id) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  if length(v_code) < 6 or length(v_code) > 7 then
    raise exception 'code_bad_length' using errcode = '22023';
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

-- Same change on the checking side: the per-child access code path is untouched (those are still
-- server-generated numeric codes), only the master-code fallback now normalizes letters+numbers
-- instead of stripping letters out before comparing.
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
  v_digits text := regexp_replace(coalesce(p_code, ''), '\D', '', 'g');
  v_alnum text := regexp_replace(upper(coalesce(p_code, '')), '[^A-Z0-9]', '', 'g');
  v_family public.families;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into d from public.devices where auth_user_id = uid and status = 'active';
  if not found then raise exception 'device_not_active' using errcode = '42501'; end if;

  select count(*) into v_recent from public.access_code_attempts where device_id = d.id and attempted_at > now() - interval '10 minutes';
  if v_recent >= 5 then return jsonb_build_object('ok', false, 'error', 'too_many_attempts'); end if;
  insert into public.access_code_attempts (device_id) values (d.id);

  select * into ac from public.access_codes
    where child_id = d.child_id and used_at is null and expires_at > now() and code_hash = public._hash(d.child_id::text || ':' || v_digits)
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
  if v_family.master_code_hash is not null and length(v_alnum) >= 6
     and v_family.master_code_hash = public._hash(d.family_id::text || ':master:' || v_alnum) then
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
