-- =============================================================================
-- Guardian Flow — 0003 privileged operations (RPC)
--
-- Everything that needs more power than a table policy allows is a SECURITY
-- DEFINER function with its own explicit permission checks. This means the
-- Supabase service-role key is NEVER needed by the web or mobile apps.
-- Error codes are stable machine-readable strings (the exception message).
-- =============================================================================

-- --------------------------------------------------------------- internals
create function public._hash(p_text text) returns text
language sql immutable set search_path = '' as $$
  select encode(sha256(convert_to(p_text, 'UTF8')), 'hex');
$$;

-- Pairing code: 10 chars from a 32-symbol alphabet (50 bits) built from the
-- random bytes of a v4 UUID (bytes 6 and 8 hold fixed version/variant bits and are skipped).
create function public._random_code(p_len int default 10) returns text
language plpgsql volatile set search_path = '' as $$
declare
  alphabet constant text := '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
  idx int[] := array[0,1,2,3,4,5,7,9,10,11,12,13,14,15];
  b bytea;
  out text := '';
  i int := 1;
begin
  b := decode(replace(gen_random_uuid()::text, '-', ''), 'hex');
  while char_length(out) < p_len loop
    out := out || substr(alphabet, (get_byte(b, idx[i]) & 31) + 1, 1);
    i := i + 1;
    if i > array_length(idx, 1) then
      b := decode(replace(gen_random_uuid()::text, '-', ''), 'hex');
      i := 1;
    end if;
  end loop;
  return out;
end $$;

create function public._purge_family(p_family uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare v_users uuid[];
begin
  select coalesce(array_agg(auth_user_id) filter (where auth_user_id is not null), '{}') into v_users
    from public.devices where family_id = p_family;
  -- Device accounts first (while their device rows still exist), then the family,
  -- which cascades to every family-owned row.
  delete from auth.users where id = any (v_users);
  delete from public.families where id = p_family;
end $$;

-- ------------------------------------------------------------ device pairing
-- Parent/admin: create a single-use, 15-minute pairing code for a child.
-- The plaintext code is returned once and only its hash is stored.
create function public.create_pairing_code(p_child_id uuid)
returns table (pairing_code text, code_expires_at timestamptz)
language plpgsql security definer set search_path = '' as $$
declare v_family uuid; v_code text; v_exp timestamptz := now() + interval '15 minutes';
begin
  select c.family_id into v_family from public.children c where c.id = p_child_id;
  if v_family is null or not public.is_family_staff(v_family) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  delete from public.device_pairing_codes
    where family_id = v_family and ((child_id = p_child_id and redeemed_at is null) or created_at < now() - interval '1 day');
  v_code := public._random_code(10);
  insert into public.device_pairing_codes (family_id, child_id, code_hash, created_by, expires_at)
    values (v_family, p_child_id, public._hash(v_code), (select auth.uid()), v_exp);
  perform public.log_audit(v_family, 'pairing_code.created', 'child', p_child_id::text, '{}');
  return query select v_code, v_exp;
end $$;

-- Child device: redeem a pairing code. The caller must be a Supabase *anonymous*
-- session. On success that session becomes the device's identity, bound to one
-- child. Invalid/expired codes are reported in the result (not raised) so the
-- failed attempt is recorded for throttling.
create function public.redeem_pairing_code(
  p_code text, p_device_name text, p_platform text,
  p_model text default null, p_os_version text default null, p_app_version text default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := (select auth.uid());
  v_norm text; v_pc public.device_pairing_codes; v_child public.children;
  v_dev uuid; v_fails int; v_max int; v_active int;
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

  select p.max_devices into v_max from public.subscriptions s join public.subscription_plans p on p.id = s.plan_id
    where s.family_id = v_pc.family_id;
  select count(*) into v_active from public.devices where family_id = v_pc.family_id and status = 'active';
  if v_max is not null and v_active >= v_max then
    return jsonb_build_object('ok', false, 'error', 'device_limit_reached');
  end if;

  select * into v_child from public.children where id = v_pc.child_id;
  insert into public.devices (family_id, child_id, auth_user_id, name, platform, model, os_version, app_version, last_seen_at)
    values (v_pc.family_id, v_pc.child_id, uid,
            coalesce(nullif(left(btrim(coalesce(p_device_name, '')), 60), ''), 'Device'),
            p_platform, left(p_model, 80), left(p_os_version, 40), left(p_app_version, 40), now())
    returning id into v_dev;
  insert into public.family_members (family_id, user_id, role, child_id) values (v_pc.family_id, uid, 'child', v_pc.child_id);
  update public.device_pairing_codes set redeemed_at = now(), redeemed_device_id = v_dev where id = v_pc.id;
  insert into public.pairing_attempts (user_id, succeeded) values (uid, true);
  insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
    values (v_pc.family_id, v_pc.child_id, v_dev, 'device_linked', 'info',
            'New device linked to ' || v_child.name, coalesce(nullif(btrim(p_device_name), ''), 'A device') || ' was paired with ' || v_child.name || '.');
  perform public.log_audit(v_pc.family_id, 'device.linked', 'device', v_dev::text, jsonb_build_object('child_id', v_pc.child_id));

  return jsonb_build_object('ok', true, 'device_id', v_dev, 'child_id', v_child.id,
                            'child_name', v_child.name, 'family_id', v_pc.family_id);
end $$;

-- Parent/admin: unlink a device. Deletes the device's auth account, which
-- invalidates its refresh tokens immediately (an already-issued access token
-- stops being useful at once because every policy also checks the device row).
create function public.revoke_device(p_device_id uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare d public.devices;
begin
  select * into d from public.devices where id = p_device_id;
  if not found or not public.is_family_staff(d.family_id) then raise exception 'forbidden' using errcode = '42501'; end if;
  if d.status = 'revoked' then return; end if;
  update public.devices set status = 'revoked', revoked_at = now() where id = d.id;
  update public.device_commands set status = 'expired' where device_id = d.id and status in ('pending', 'delivered');
  perform public.log_audit(d.family_id, 'device.revoked', 'device', d.id::text, jsonb_build_object('child_id', d.child_id));
  if d.auth_user_id is not null then delete from auth.users where id = d.auth_user_id; end if;
end $$;

-- ------------------------------------------------------ family & invitations
create function public.create_my_family(p_name text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare uid uuid := (select auth.uid()); v_family uuid;
begin
  if uid is null or not public.is_verified_user() then raise exception 'email_not_verified' using errcode = '42501'; end if;
  if exists (select 1 from public.family_members where user_id = uid) then raise exception 'already_in_family' using errcode = 'P0001'; end if;
  if char_length(btrim(coalesce(p_name, ''))) not between 1 and 80 then raise exception 'invalid_name' using errcode = '22023'; end if;
  insert into public.families (name) values (btrim(p_name)) returning id into v_family;
  insert into public.family_members (family_id, user_id, role) values (v_family, uid, 'admin');
  insert into public.subscriptions (family_id, plan_id) values (v_family, 'free');
  perform public.log_audit(v_family, 'family.created', 'family', v_family::text, '{}');
  return v_family;
end $$;

create function public.create_family_invite(p_email text, p_role public.family_role)
returns table (invite_id uuid, invite_token text, invite_expires_at timestamptz)
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := (select auth.uid()); v_family uuid; v_email text := lower(btrim(coalesce(p_email, '')));
  v_token text; v_exp timestamptz := now() + interval '7 days'; v_id uuid; v_max int; v_adults int;
begin
  select family_id into v_family from public.family_members where user_id = uid and role = 'admin';
  if v_family is null or not public.is_family_admin(v_family) then raise exception 'forbidden' using errcode = '42501'; end if;
  if p_role not in ('admin', 'parent') then raise exception 'invalid_role' using errcode = '22023'; end if;
  if v_email !~ '^[^@\s]+@[^@\s]+\.[^@\s]+$' or char_length(v_email) > 254 then raise exception 'invalid_email' using errcode = '22023'; end if;
  if exists (select 1 from public.family_members fm join auth.users u on u.id = fm.user_id
             where fm.family_id = v_family and lower(u.email) = v_email) then
    raise exception 'already_member' using errcode = 'P0001';
  end if;

  update public.family_invites set revoked_at = now()
    where family_id = v_family and email = v_email and accepted_at is null and revoked_at is null;

  select p.max_adults into v_max from public.subscriptions s join public.subscription_plans p on p.id = s.plan_id where s.family_id = v_family;
  select (select count(*) from public.family_members where family_id = v_family and role in ('admin', 'parent'))
       + (select count(*) from public.family_invites where family_id = v_family and accepted_at is null and revoked_at is null and expires_at > now())
    into v_adults;
  if v_max is not null and v_adults >= v_max then raise exception 'adult_limit_reached' using errcode = 'P0001'; end if;

  v_token := replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', '');
  insert into public.family_invites (family_id, email, role, token_hash, invited_by, expires_at)
    values (v_family, v_email, p_role, public._hash(v_token), uid, v_exp) returning id into v_id;
  perform public.log_audit(v_family, 'invite.created', 'invite', v_id::text, jsonb_build_object('email', v_email, 'role', p_role));
  return query select v_id, v_token, v_exp;
end $$;

create function public.revoke_family_invite(p_invite_id uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare v_family uuid;
begin
  select family_id into v_family from public.family_invites where id = p_invite_id;
  if v_family is null or not public.is_family_admin(v_family) then raise exception 'forbidden' using errcode = '42501'; end if;
  update public.family_invites set revoked_at = now() where id = p_invite_id and accepted_at is null and revoked_at is null;
  perform public.log_audit(v_family, 'invite.revoked', 'invite', p_invite_id::text, '{}');
end $$;

-- Join a family through an invitation. Requires a verified e-mail that matches
-- the invited address, so a leaked link alone is useless.
create function public.accept_family_invite(p_token text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := (select auth.uid()); u record; inv public.family_invites;
  v_existing uuid; v_existing_role public.family_role; v_max int; v_adults int;
begin
  select id, email, email_confirmed_at, is_anonymous into u from auth.users where id = uid;
  if not found or u.is_anonymous or u.email_confirmed_at is null then raise exception 'email_not_verified' using errcode = '42501'; end if;

  select * into inv from public.family_invites
    where token_hash = public._hash(coalesce(p_token, '')) and accepted_at is null and revoked_at is null and expires_at > now()
    for update;
  if not found then raise exception 'invalid_or_expired_invite' using errcode = 'P0001'; end if;
  if lower(u.email) <> inv.email then raise exception 'invite_email_mismatch' using errcode = '42501'; end if;

  select family_id, role into v_existing, v_existing_role from public.family_members where user_id = uid;
  if v_existing is not null then
    if v_existing = inv.family_id then raise exception 'already_member' using errcode = 'P0001'; end if;
    -- A brand-new, empty personal family may be abandoned in favour of the invited one.
    if v_existing_role = 'admin'
       and (select count(*) from public.family_members where family_id = v_existing) = 1
       and not exists (select 1 from public.children where family_id = v_existing) then
      delete from public.families where id = v_existing;
    else
      raise exception 'already_in_family' using errcode = 'P0001';
    end if;
  end if;

  select p.max_adults into v_max from public.subscriptions s join public.subscription_plans p on p.id = s.plan_id where s.family_id = inv.family_id;
  select count(*) into v_adults from public.family_members where family_id = inv.family_id and role in ('admin', 'parent');
  if v_max is not null and v_adults >= v_max then raise exception 'adult_limit_reached' using errcode = 'P0001'; end if;

  insert into public.family_members (family_id, user_id, role) values (inv.family_id, uid, inv.role);
  update public.family_invites set accepted_at = now(), accepted_by = uid where id = inv.id;
  perform public.log_audit(inv.family_id, 'invite.accepted', 'invite', inv.id::text, jsonb_build_object('role', inv.role));
  return inv.family_id;
end $$;

create function public.set_member_role(p_user_id uuid, p_role public.family_role) returns void
language plpgsql security definer set search_path = '' as $$
declare v_family uuid;
begin
  select family_id into v_family from public.family_members where user_id = (select auth.uid());
  if v_family is null or not public.is_family_admin(v_family) then raise exception 'forbidden' using errcode = '42501'; end if;
  if p_role not in ('admin', 'parent') then raise exception 'invalid_role' using errcode = '22023'; end if;
  update public.family_members set role = p_role
    where family_id = v_family and user_id = p_user_id and role <> 'child';
  if not found then raise exception 'member_not_found' using errcode = 'P0001'; end if;   -- 'last_admin' is raised by trigger
  perform public.log_audit(v_family, 'member.role_changed', 'user', p_user_id::text, jsonb_build_object('role', p_role));
end $$;

create function public.remove_member(p_user_id uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare v_family uuid;
begin
  select family_id into v_family from public.family_members where user_id = (select auth.uid());
  if v_family is null or not public.is_family_admin(v_family) then raise exception 'forbidden' using errcode = '42501'; end if;
  if p_user_id = (select auth.uid()) then raise exception 'use_leave_family' using errcode = 'P0001'; end if;
  delete from public.family_members where family_id = v_family and user_id = p_user_id and role <> 'child';
  if not found then raise exception 'member_not_found' using errcode = 'P0001'; end if;
  perform public.log_audit(v_family, 'member.removed', 'user', p_user_id::text, '{}');
end $$;

create function public.leave_family() returns void
language plpgsql security definer set search_path = '' as $$
declare v_family uuid;
begin
  select family_id into v_family from public.family_members where user_id = (select auth.uid()) and role in ('admin', 'parent');
  if v_family is null then raise exception 'not_in_family' using errcode = 'P0001'; end if;
  perform public.log_audit(v_family, 'member.left', 'user', (select auth.uid())::text, '{}');
  delete from public.family_members where user_id = (select auth.uid());   -- 'last_admin' raised by trigger
end $$;

-- --------------------------------------------------------- session management
create function public.list_my_sessions()
returns table (id uuid, created_at timestamptz, updated_at timestamptz, user_agent text, ip text, is_current boolean)
language sql stable security definer set search_path = '' as $$
  select s.id, s.created_at, s.updated_at, s.user_agent, s.ip::text,
         s.id = nullif((select auth.jwt()) ->> 'session_id', '')::uuid
  from auth.sessions s
  where s.user_id = (select auth.uid())
  order by s.updated_at desc nulls last;
$$;

create function public.revoke_my_session(p_session_id uuid) returns boolean
language plpgsql security definer set search_path = '' as $$
begin
  delete from auth.sessions where id = p_session_id and user_id = (select auth.uid());
  return found;
end $$;

-- --------------------------------------------------------- deletion
-- Delete the caller's own account.
--   * a parent / co-admin simply leaves the family;
--   * the only administrator of a family that still has other adults must first
--     transfer the role (error transfer_admin_first);
--   * the only adult deletes the whole family and every child device account.
create function public.delete_my_account(p_confirm_email text) returns void
language plpgsql security definer set search_path = '' as $$
declare uid uuid := (select auth.uid()); u record; m record;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select id, email, is_anonymous into u from auth.users where id = uid;
  if u.is_anonymous then raise exception 'not_allowed' using errcode = '42501'; end if;
  if lower(btrim(coalesce(p_confirm_email, ''))) <> lower(u.email) then raise exception 'confirmation_mismatch' using errcode = 'P0001'; end if;

  select * into m from public.family_members where user_id = uid;
  if found then
    if m.role = 'admin' and not exists (select 1 from public.family_members where family_id = m.family_id and role = 'admin' and user_id <> uid) then
      if exists (select 1 from public.family_members where family_id = m.family_id and role in ('admin', 'parent') and user_id <> uid) then
        raise exception 'transfer_admin_first' using errcode = 'P0001';
      end if;
      perform public._purge_family(m.family_id);
    else
      perform public.log_audit(m.family_id, 'member.account_deleted', 'user', uid::text, '{}');
    end if;
  end if;
  delete from auth.users where id = uid;     -- cascades profile, preferences, reads, memberships
end $$;

create function public.delete_family(p_confirm_name text) returns void
language plpgsql security definer set search_path = '' as $$
declare v_family uuid; v_name text;
begin
  select fm.family_id, f.name into v_family, v_name from public.family_members fm join public.families f on f.id = fm.family_id
    where fm.user_id = (select auth.uid());
  if v_family is null or not public.is_family_admin(v_family) then raise exception 'forbidden' using errcode = '42501'; end if;
  if lower(btrim(coalesce(p_confirm_name, ''))) <> lower(btrim(v_name)) then raise exception 'confirmation_mismatch' using errcode = 'P0001'; end if;
  perform public._purge_family(v_family);
end $$;

-- ---------------------------------------------------------- subscription
-- Paid plans must be activated by a payment-provider webhook (server-side,
-- service role, not part of this migration). Clients can only fall back to free.
create function public.switch_to_free_plan() returns void
language plpgsql security definer set search_path = '' as $$
declare v_family uuid; p public.subscription_plans; n_children int; n_devices int; n_adults int;
begin
  select family_id into v_family from public.family_members where user_id = (select auth.uid());
  if v_family is null or not public.is_family_admin(v_family) then raise exception 'forbidden' using errcode = '42501'; end if;
  select * into p from public.subscription_plans where id = 'free';
  select count(*) into n_children from public.children where family_id = v_family;
  select count(*) into n_devices from public.devices where family_id = v_family and status = 'active';
  select count(*) into n_adults from public.family_members where family_id = v_family and role in ('admin', 'parent');
  if n_children > p.max_children or n_devices > p.max_devices or n_adults > p.max_adults then
    raise exception 'exceeds_free_limits' using errcode = 'P0001';
  end if;
  update public.subscriptions set plan_id = 'free', status = 'active', provider = null, provider_ref = null, current_period_end = null
    where family_id = v_family;
  perform public.log_audit(v_family, 'subscription.downgraded', 'subscription', v_family::text, '{}');
end $$;

-- ------------------------------------------------------------ conveniences
create function public.mark_all_notifications_read() returns integer
language plpgsql security definer set search_path = '' as $$
declare v_family uuid; n integer;
begin
  select family_id into v_family from public.family_members where user_id = (select auth.uid());
  if v_family is null or not public.is_family_staff(v_family) then raise exception 'forbidden' using errcode = '42501'; end if;
  insert into public.notification_reads (notification_id, user_id)
    select n2.id, (select auth.uid()) from public.notifications n2
    where n2.family_id = v_family
      and not exists (select 1 from public.notification_reads r where r.notification_id = n2.id and r.user_id = (select auth.uid()))
    on conflict do nothing;
  get diagnostics n = row_count;
  return n;
end $$;

-- One round-trip for the app shell: who am I, what is my role, which family.
create function public.get_my_context() returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'user_id', u.id,
    'email', u.email,
    'email_verified', u.email_confirmed_at is not null,
    'is_anonymous', u.is_anonymous,
    'display_name', p.display_name,
    'role', fm.role,
    'family_id', fm.family_id,
    'family_name', f.name,
    'child_id', fm.child_id
  )
  from auth.users u
  left join public.profiles p on p.id = u.id
  left join public.family_members fm on fm.user_id = u.id
  left join public.families f on f.id = fm.family_id
  where u.id = (select auth.uid());
$$;

-- ---------------------------------------------------------------- privileges
grant execute on function
  public.create_pairing_code(uuid), public.redeem_pairing_code(text, text, text, text, text, text),
  public.revoke_device(uuid), public.create_my_family(text),
  public.create_family_invite(text, public.family_role), public.revoke_family_invite(uuid),
  public.accept_family_invite(text), public.set_member_role(uuid, public.family_role),
  public.remove_member(uuid), public.leave_family(),
  public.list_my_sessions(), public.revoke_my_session(uuid),
  public.delete_my_account(text), public.delete_family(text),
  public.switch_to_free_plan(), public.mark_all_notifications_read(), public.get_my_context()
to authenticated;
-- _hash, _random_code, _purge_family and log_audit stay private (no client grant).
