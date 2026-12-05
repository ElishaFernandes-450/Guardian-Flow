-- =============================================================================
-- Guardian Flow — 0002 security: role helpers, guards, signup trigger, RLS
--
-- Roles
--   admin  (Family administrator) – everything in the family incl. members,
--          invites, family settings, subscription, deletions.
--   parent – manage children, devices, rules, schedules, filters, geofences,
--          read analytics / locations / notifications. No member, billing or
--          family-deletion powers.
--   child  – a paired device. Can read ONLY its own child's configuration and
--          write ONLY its own telemetry (usage, installed apps, location when
--          sharing is enabled, notifications, command acknowledgements).
--
-- Adults only get access once their e-mail is verified (is_verified_user()),
-- enforced in the database on top of Supabase's "confirm e-mail" setting.
-- =============================================================================

-- ------------------------------------------------------------ role helpers
-- SECURITY DEFINER so policies can consult family_members without recursing
-- into its own RLS. search_path is pinned; every reference is schema-qualified.

create function public.is_verified_user() returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from auth.users u
    where u.id = (select auth.uid())
      and u.email_confirmed_at is not null
      and not u.is_anonymous
  );
$$;

create function public.is_family_staff(fid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select public.is_verified_user() and exists (
    select 1 from public.family_members fm
    where fm.family_id = fid and fm.user_id = (select auth.uid()) and fm.role in ('admin', 'parent')
  );
$$;

create function public.is_family_admin(fid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select public.is_verified_user() and exists (
    select 1 from public.family_members fm
    where fm.family_id = fid and fm.user_id = (select auth.uid()) and fm.role = 'admin'
  );
$$;

-- The caller is the (paired) child device account for exactly this child.
create function public.is_child_of(fid uuid, cid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.family_members fm
    where fm.family_id = fid and fm.user_id = (select auth.uid())
      and fm.role = 'child' and fm.child_id = cid
  );
$$;

-- The caller is a child device account somewhere in this family (for family-wide rules).
create function public.is_child_in_family(fid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.family_members fm
    where fm.family_id = fid and fm.user_id = (select auth.uid()) and fm.role = 'child'
  );
$$;

-- The caller IS this active device (and the device belongs to this child/family).
create function public.is_active_device(did uuid, fid uuid, cid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.devices d
    where d.id = did and d.family_id = fid and d.child_id = cid
      and d.auth_user_id = (select auth.uid()) and d.status = 'active'
  );
$$;

create function public.child_location_enabled(cid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce((select c.location_sharing_enabled from public.children c where c.id = cid), false);
$$;

-- ---------------------------------------------------------------- audit log
create function public.log_audit(p_family uuid, p_action text, p_entity text, p_entity_id text, p_meta jsonb default '{}')
returns void language sql security definer set search_path = '' as $$
  insert into public.audit_log (family_id, actor_id, action, entity, entity_id, metadata)
  values (p_family, (select auth.uid()), p_action, p_entity, p_entity_id, coalesce(p_meta, '{}'));
$$;

-- ------------------------------------------------------------ guard triggers
-- Client requests run as role "authenticated"; RPCs (SECURITY DEFINER, owner
-- postgres), migrations and the service role are not restricted by the guards.

create function public.forbid_family_change() returns trigger
language plpgsql set search_path = '' as $$
begin
  if new.family_id is distinct from old.family_id then
    raise exception 'family_id is immutable' using errcode = '42501';
  end if;
  return new;
end $$;

create function public.guard_device_update() returns trigger
language plpgsql set search_path = '' as $$
declare allowed text[];
begin
  if current_user <> 'authenticated' then return new; end if;
  if public.is_family_staff(old.family_id) then
    allowed := array['name', 'updated_at'];                                   -- parents may only rename
  else
    allowed := array['model', 'os_version', 'app_version', 'battery_level', 'last_seen_at', 'updated_at']; -- the device reports telemetry only
  end if;
  if (to_jsonb(new) - allowed) is distinct from (to_jsonb(old) - allowed) then
    raise exception 'forbidden_column_change' using errcode = '42501';
  end if;
  return new;
end $$;

create function public.guard_command_update() returns trigger
language plpgsql set search_path = '' as $$
begin
  if current_user <> 'authenticated' then return new; end if;
  if (to_jsonb(new) - array['status', 'updated_at']) is distinct from (to_jsonb(old) - array['status', 'updated_at']) then
    raise exception 'forbidden_column_change' using errcode = '42501';
  end if;
  return new;
end $$;

create function public.validate_child() returns trigger
language plpgsql set search_path = '' as $$
declare plan_max integer; current_count integer;
begin
  if new.birth_date is not null and new.birth_date > current_date then
    raise exception 'birth_date_in_future' using errcode = '23514';
  end if;
  if tg_op = 'INSERT' then
    select p.max_children into plan_max
      from public.subscriptions s join public.subscription_plans p on p.id = s.plan_id
      where s.family_id = new.family_id;
    select count(*) into current_count from public.children where family_id = new.family_id;
    if plan_max is not null and current_count >= plan_max then
      raise exception 'child_limit_reached' using errcode = 'P0001';
    end if;
  end if;
  return new;
end $$;

-- Deleting a child profile also deletes its device accounts (kills their sessions).
create function public.cleanup_child_devices() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  delete from auth.users where id in (select auth_user_id from public.devices where child_id = old.id and auth_user_id is not null);
  return old;
end $$;

-- A family must always keep one administrator (unless the family itself is being deleted).
create function public.protect_last_admin() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if old.role = 'admin'
     and (tg_op = 'DELETE' or new.role <> 'admin' or new.family_id <> old.family_id)
     and exists (select 1 from public.families f where f.id = old.family_id)
     and not exists (select 1 from public.family_members m
                     where m.family_id = old.family_id and m.role = 'admin' and m.user_id <> old.user_id)
  then
    raise exception 'last_admin' using errcode = 'P0001';
  end if;
  return case when tg_op = 'DELETE' then old else new end;
end $$;

create trigger a_guard_device_update  before update on public.devices         for each row execute function public.guard_device_update();
create trigger a_guard_command_update before update on public.device_commands for each row execute function public.guard_command_update();
create trigger a_validate_child       before insert or update on public.children for each row execute function public.validate_child();
create trigger a_cleanup_child_devices before delete on public.children      for each row execute function public.cleanup_child_devices();
create trigger a_protect_last_admin   before update or delete on public.family_members for each row execute function public.protect_last_admin();

do $$
declare t text;
begin
  foreach t in array array['children','devices','installed_apps','app_rules','app_usage_daily','web_filter_settings',
    'web_filter_rules','schedules','locations','geofences','notifications','device_commands','subscriptions','family_members']
  loop
    execute format('create trigger b_forbid_family_change before update on public.%I
                    for each row execute function public.forbid_family_change()', t);
  end loop;
end $$;

-- ------------------------------------------------------------ signup trigger
-- Creates profile + notification preferences for every real (non-anonymous) user.
-- Unless the sign-up came from an invitation link, it also creates the user's
-- family with them as administrator on the free plan. Invitations are accepted
-- later, after e-mail verification, by accept_family_invite().
create function public.handle_new_user() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  v_name text;
  v_family uuid;
begin
  if new.is_anonymous then return new; end if;   -- child devices have no profile

  v_name := left(btrim(coalesce(nullif(new.raw_user_meta_data ->> 'display_name', ''), split_part(coalesce(new.email, 'parent'), '@', 1))), 80);
  if v_name = '' then v_name := 'Parent'; end if;

  insert into public.profiles (id, display_name) values (new.id, v_name);
  insert into public.notification_preferences (user_id) values (new.id);

  if coalesce(new.raw_user_meta_data ->> 'invite_token', '') = '' then
    insert into public.families (name)
      values (left(btrim(coalesce(nullif(new.raw_user_meta_data ->> 'family_name', ''), v_name || '''s family')), 80))
      returning id into v_family;
    insert into public.family_members (family_id, user_id, role) values (v_family, new.id, 'admin');
    insert into public.subscriptions (family_id, plan_id) values (v_family, 'free');
    perform public.log_audit(v_family, 'family.created', 'family', v_family::text, '{}');
  end if;
  return new;
end $$;

create trigger on_auth_user_created after insert on auth.users
  for each row execute function public.handle_new_user();

-- ===================================================================== RLS
do $$
declare t text;
begin
  foreach t in array array['profiles','families','children','family_members','devices','device_pairing_codes',
    'pairing_attempts','family_invites','installed_apps','app_rules','app_usage_daily','web_filter_settings',
    'web_filter_rules','schedules','locations','geofences','notifications','notification_reads',
    'notification_preferences','device_commands','subscription_plans','subscriptions','audit_log']
  loop
    execute format('alter table public.%I enable row level security', t);
  end loop;
end $$;

-- profiles: your own, plus the other adults in your family
create policy profiles_select on public.profiles for select to authenticated
  using (id = (select auth.uid())
         or exists (select 1 from public.family_members fm
                    where fm.user_id = profiles.id and fm.role <> 'child' and public.is_family_staff(fm.family_id)));
create policy profiles_update on public.profiles for update to authenticated
  using (id = (select auth.uid())) with check (id = (select auth.uid()));

-- families
create policy families_select on public.families for select to authenticated using (public.is_family_staff(id));
create policy families_update on public.families for update to authenticated
  using (public.is_family_admin(id)) with check (public.is_family_admin(id));

-- family_members: staff see everyone in the family; a child sees only itself. Writes via RPC only.
create policy members_select on public.family_members for select to authenticated
  using (public.is_family_staff(family_id) or user_id = (select auth.uid()));

-- children
create policy children_select on public.children for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, id));
create policy children_insert on public.children for insert to authenticated with check (public.is_family_staff(family_id));
create policy children_update on public.children for update to authenticated
  using (public.is_family_staff(family_id)) with check (public.is_family_staff(family_id));
create policy children_delete on public.children for delete to authenticated using (public.is_family_admin(family_id));

-- devices: created only by redeem_pairing_code(), revoked only by revoke_device()
create policy devices_select on public.devices for select to authenticated
  using (public.is_family_staff(family_id) or auth_user_id = (select auth.uid()));
create policy devices_update on public.devices for update to authenticated
  using (public.is_family_staff(family_id) or (auth_user_id = (select auth.uid()) and status = 'active'))
  with check (public.is_family_staff(family_id) or (auth_user_id = (select auth.uid()) and status = 'active'));

-- pairing codes: staff may see metadata (hash column is not granted); created via RPC
create policy pairing_select on public.device_pairing_codes for select to authenticated using (public.is_family_staff(family_id));

-- invites: admin sees metadata (hash column is not granted); created/revoked via RPC
create policy invites_select on public.family_invites for select to authenticated using (public.is_family_admin(family_id));

-- installed apps: reported by the device, read by parents and the child itself
create policy apps_select on public.installed_apps for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy apps_insert on public.installed_apps for insert to authenticated with check (public.is_active_device(device_id, family_id, child_id));
create policy apps_update on public.installed_apps for update to authenticated
  using (public.is_active_device(device_id, family_id, child_id)) with check (public.is_active_device(device_id, family_id, child_id));
create policy apps_delete on public.installed_apps for delete to authenticated using (public.is_active_device(device_id, family_id, child_id));

-- app rules: parents write, child device reads its own
create policy app_rules_select on public.app_rules for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy app_rules_insert on public.app_rules for insert to authenticated with check (public.is_family_staff(family_id));
create policy app_rules_update on public.app_rules for update to authenticated
  using (public.is_family_staff(family_id)) with check (public.is_family_staff(family_id));
create policy app_rules_delete on public.app_rules for delete to authenticated using (public.is_family_staff(family_id));

-- usage: device writes, parents read (parents cannot fabricate usage)
create policy usage_select on public.app_usage_daily for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy usage_insert on public.app_usage_daily for insert to authenticated with check (public.is_active_device(device_id, family_id, child_id));
create policy usage_update on public.app_usage_daily for update to authenticated
  using (public.is_active_device(device_id, family_id, child_id)) with check (public.is_active_device(device_id, family_id, child_id));

-- web filtering
create policy wfs_select on public.web_filter_settings for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy wfs_insert on public.web_filter_settings for insert to authenticated with check (public.is_family_staff(family_id));
create policy wfs_update on public.web_filter_settings for update to authenticated
  using (public.is_family_staff(family_id)) with check (public.is_family_staff(family_id));

create policy wfr_select on public.web_filter_rules for select to authenticated
  using (public.is_family_staff(family_id)
         or (child_id is null and public.is_child_in_family(family_id))
         or (child_id is not null and public.is_child_of(family_id, child_id)));
create policy wfr_insert on public.web_filter_rules for insert to authenticated with check (public.is_family_staff(family_id));
create policy wfr_update on public.web_filter_rules for update to authenticated
  using (public.is_family_staff(family_id)) with check (public.is_family_staff(family_id));
create policy wfr_delete on public.web_filter_rules for delete to authenticated using (public.is_family_staff(family_id));

-- schedules
create policy sched_select on public.schedules for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy sched_insert on public.schedules for insert to authenticated with check (public.is_family_staff(family_id));
create policy sched_update on public.schedules for update to authenticated
  using (public.is_family_staff(family_id)) with check (public.is_family_staff(family_id));
create policy sched_delete on public.schedules for delete to authenticated using (public.is_family_staff(family_id));

-- locations: device writes only while the parent has enabled sharing for that child;
-- only the administrator may purge history.
create policy loc_select on public.locations for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy loc_insert on public.locations for insert to authenticated
  with check (public.is_active_device(device_id, family_id, child_id) and public.child_location_enabled(child_id));
create policy loc_delete on public.locations for delete to authenticated using (public.is_family_admin(family_id));

create policy geo_select on public.geofences for select to authenticated
  using (public.is_family_staff(family_id)
         or (child_id is null and public.is_child_in_family(family_id))
         or (child_id is not null and public.is_child_of(family_id, child_id)));
create policy geo_insert on public.geofences for insert to authenticated with check (public.is_family_staff(family_id));
create policy geo_update on public.geofences for update to authenticated
  using (public.is_family_staff(family_id)) with check (public.is_family_staff(family_id));
create policy geo_delete on public.geofences for delete to authenticated using (public.is_family_staff(family_id));

-- notifications: devices raise them, adults read/clear them. Children cannot read them.
create policy notif_select on public.notifications for select to authenticated using (public.is_family_staff(family_id));
create policy notif_insert on public.notifications for insert to authenticated
  with check (device_id is not null and child_id is not null
              and public.is_active_device(device_id, family_id, child_id)
              and type in ('limit_reached', 'blocked_attempt', 'geofence_enter', 'geofence_exit', 'device_offline', 'device_event'));
create policy notif_delete on public.notifications for delete to authenticated using (public.is_family_staff(family_id));

create policy reads_select on public.notification_reads for select to authenticated using (user_id = (select auth.uid()));
create policy reads_insert on public.notification_reads for insert to authenticated
  with check (user_id = (select auth.uid())
              and exists (select 1 from public.notifications n where n.id = notification_id and public.is_family_staff(n.family_id)));
create policy reads_delete on public.notification_reads for delete to authenticated using (user_id = (select auth.uid()));

create policy prefs_select on public.notification_preferences for select to authenticated using (user_id = (select auth.uid()));
create policy prefs_update on public.notification_preferences for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

-- device commands: parents queue them, the target device reads and acknowledges them
create policy cmd_select on public.device_commands for select to authenticated
  using (public.is_family_staff(family_id) or public.is_active_device(device_id, family_id, child_id));
create policy cmd_insert on public.device_commands for insert to authenticated
  with check (public.is_family_staff(family_id) and created_by = (select auth.uid()));
create policy cmd_update on public.device_commands for update to authenticated
  using (public.is_active_device(device_id, family_id, child_id))
  with check (public.is_active_device(device_id, family_id, child_id) and status in ('delivered', 'completed', 'failed'));

-- plans are public reference data for signed-in users; subscriptions readable by staff, never writable by clients
create policy plans_select on public.subscription_plans for select to authenticated using (active);
create policy subs_select on public.subscriptions for select to authenticated using (public.is_family_staff(family_id));

create policy audit_select on public.audit_log for select to authenticated using (public.is_family_admin(family_id));
-- pairing_attempts has RLS enabled and NO policy: no client access at all.

-- =============================================================== privileges
-- Start from zero and grant only what the policies above can use.
alter default privileges in schema public revoke all on tables from anon, authenticated;
alter default privileges in schema public revoke all on functions from anon, authenticated, public;
revoke all on all tables in schema public from anon, authenticated;
revoke all on all functions in schema public from anon, authenticated, public;

grant select                         on public.profiles, public.families, public.family_members, public.subscriptions,
                                        public.subscription_plans, public.audit_log, public.notification_reads to authenticated;
grant update (display_name, timezone) on public.profiles to authenticated;
grant update (name, timezone)         on public.families to authenticated;
grant select, insert, update, delete  on public.children, public.app_rules, public.web_filter_rules, public.schedules,
                                        public.geofences to authenticated;
grant select, insert, update          on public.web_filter_settings, public.app_usage_daily to authenticated;
grant select, insert, update, delete  on public.installed_apps to authenticated;
grant select, update                  on public.devices to authenticated;
grant select (id, family_id, child_id, created_by, expires_at, redeemed_at, redeemed_device_id, created_at)
                                      on public.device_pairing_codes to authenticated;
grant select (id, family_id, email, role, invited_by, expires_at, accepted_at, accepted_by, revoked_at, created_at)
                                      on public.family_invites to authenticated;
grant select, insert, delete          on public.locations, public.notifications to authenticated;
grant insert, delete                  on public.notification_reads to authenticated;
grant select, update                  on public.notification_preferences to authenticated;
grant select, insert, update          on public.device_commands to authenticated;
grant select                          on public.daily_screen_time, public.latest_child_locations to authenticated;
grant usage, select on all sequences in schema public to authenticated;

-- Helper functions used inside policies must be executable by clients.
grant execute on function public.is_verified_user(), public.is_family_staff(uuid), public.is_family_admin(uuid),
  public.is_child_of(uuid, uuid), public.is_child_in_family(uuid), public.is_active_device(uuid, uuid, uuid),
  public.child_location_enabled(uuid) to authenticated;

-- ------------------------------------------------------------------ realtime
do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    alter publication supabase_realtime add table public.notifications, public.locations, public.devices, public.device_commands;
  end if;
end $$;
