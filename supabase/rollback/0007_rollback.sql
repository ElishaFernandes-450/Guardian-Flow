-- 0007_rollback.sql (NOT a migration: kept in supabase/rollback so apply_all.sql never includes it). Returns the schema to the state after 0006.
-- Data written only by 0007 features is lost: command expiry times, new-app policy,
-- inventory records, install sources and uninstall marks, reserved-package list.
-- Take a backup first (see the review document).
begin;
-- B6 / B5 / B4 / B3 (review findings): remove the additions and put back the 0002 versions of the two replaced functions
do $$ begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.unschedule('guardian-flow-purge-pairings');
  end if;
end $$;
drop function public.purge_expired_pairings();
drop trigger a_guard_device_limit on public.devices;
drop function public.guard_device_limit();
create or replace function public.child_location_enabled(cid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce((select c.location_sharing_enabled from public.children c where c.id = cid), false);
$$;
create or replace function public.guard_command_update() returns trigger
language plpgsql set search_path = '' as $$
begin
  if current_user <> 'authenticated' then return new; end if;
  if (to_jsonb(new) - array['status', 'updated_at']) is distinct from (to_jsonb(old) - array['status', 'updated_at']) then
    raise exception 'forbidden_column_change' using errcode = '42501';
  end if;
  return new;
end $$;
-- A9
drop trigger b_clean_device_permissions on public.devices;
drop function public.guard_device_permissions(), public.clean_device_permissions(jsonb);
-- A7
drop function public.app_effective_policy(uuid, text);
drop trigger a_guard_app_rule_reserved on public.app_rules;
drop function public.guard_app_rule_reserved();
drop table public.reserved_packages;
-- A3 (context)
drop function public.get_device_context();
-- A5 / A6
drop function public.submit_initial_inventory(jsonb, text);
drop trigger a_guard_installed_app on public.installed_apps;
drop function public.guard_installed_app(), public.device_inventory_state(timestamptz, timestamptz);
alter table public.installed_apps drop column baseline, drop column source, drop column uninstalled_at;
alter table public.devices drop column inventory_finalized_at, drop column inventory_hash, drop column inventory_count;
create policy apps_delete on public.installed_apps for delete to authenticated using (public.is_active_device(device_id, family_id, child_id));
grant delete on public.installed_apps to authenticated;
-- A3 / A8 / A10 : restore the 0006 versions of the two bump functions
drop trigger a_pin_child_insert on public.children;
drop function public.pin_child_insert();
drop trigger z_bump_family_tz on public.families;
drop function public.bump_on_family_timezone();
create or replace function public.bump_settings_version() returns trigger
language plpgsql security definer set search_path = '' as $$
declare cid uuid := coalesce(new.child_id, old.child_id);
begin
  update public.children set settings_version = settings_version + 1 where id = cid;
  return null;
end $$;
create or replace function public.bump_child_settings_version() returns trigger
language plpgsql set search_path = '' as $$
begin
  if (new.daily_limit_minutes is distinct from old.daily_limit_minutes
      or new.location_sharing_enabled is distinct from old.location_sharing_enabled) then
    new.settings_version := old.settings_version + 1;
  end if;
  return new;
end $$;
alter table public.children drop column new_app_policy, drop column settings_changed_at;
-- A2 / A4
drop trigger a_guard_usage_row on public.app_usage_daily;
drop function public.guard_usage_row(), public._family_tz(uuid);
-- A1
do $$ begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.unschedule('guardian-flow-expire-commands');
  end if;
end $$;
drop function public.expire_stale_commands();
drop policy cmd_select on public.device_commands;
create policy cmd_select on public.device_commands for select to authenticated
  using (public.is_family_staff(family_id) or public.is_active_device(device_id, family_id, child_id));
drop policy cmd_update on public.device_commands;
create policy cmd_update on public.device_commands for update to authenticated
  using (public.is_active_device(device_id, family_id, child_id))
  with check (public.is_active_device(device_id, family_id, child_id) and status in ('delivered', 'completed', 'failed'));
alter table public.device_commands drop constraint device_commands_expiry_check, drop column expires_at;
commit;
