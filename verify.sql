-- Guardian Flow: post-setup security & setup verification. Safe to run any time (read-only).
-- Paste into the Supabase SQL Editor. Every row should show ok = true.
with
pub_tables as (select c.oid, c.relname, c.relrowsecurity from pg_class c join pg_namespace n on n.oid = c.relnamespace where n.nspname = 'public' and c.relkind = 'r'),
pub_funcs  as (select p.oid, p.proname, p.prosecdef, p.proconfig, p.proacl, p.proowner from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'public' and p.prokind = 'f'),
checks as (
  select 1 as n, 'Every public table has Row Level Security on' as check_name,
         coalesce((select string_agg(relname, ', ') from pub_tables where not relrowsecurity), 'none missing') as detail,
         not exists (select 1 from pub_tables where not relrowsecurity) as ok
  union all select 2, 'Expected tables exist (25)', (select count(*)::text from pub_tables), (select count(*) from pub_tables) = 25
  union all select 3, 'Every table except pairing_attempts and device_pairing_secrets has at least one policy',
         coalesce((select string_agg(t.relname, ', ') from pub_tables t where t.relname not in ('pairing_attempts', 'device_pairing_secrets') and not exists (select 1 from pg_policy p where p.polrelid = t.oid)), 'none missing'),
         not exists (select 1 from pub_tables t where t.relname not in ('pairing_attempts', 'device_pairing_secrets') and not exists (select 1 from pg_policy p where p.polrelid = t.oid))
  union all select 4, 'Signed-out visitors (anon) have NO table privileges',
         coalesce((select string_agg(distinct table_name, ', ') from information_schema.role_table_grants where table_schema = 'public' and grantee = 'anon'), 'none'),
         not exists (select 1 from information_schema.role_table_grants where table_schema = 'public' and grantee = 'anon')
  union all select 5, 'Signed-out visitors (anon) cannot run any function',
         coalesce((select string_agg(proname, ', ') from pub_funcs where has_function_privilege('anon', oid, 'execute')), 'none'),
         not exists (select 1 from pub_funcs where has_function_privilege('anon', oid, 'execute'))
  union all select 6, 'No function is executable by PUBLIC',
         coalesce((select string_agg(proname, ', ') from pub_funcs f where exists (select 1 from aclexplode(coalesce(f.proacl, acldefault('f', f.proowner))) a where a.grantee = 0 and a.privilege_type = 'EXECUTE')), 'none'),
         not exists (select 1 from pub_funcs f where exists (select 1 from aclexplode(coalesce(f.proacl, acldefault('f', f.proowner))) a where a.grantee = 0 and a.privilege_type = 'EXECUTE'))
  union all select 7, 'Internal functions are not callable by signed-in users',
         coalesce((select string_agg(proname, ', ') from pub_funcs where proname in ('_hash','_random_code','_purge_family','log_audit','detect_offline_devices','bump_settings_version','bump_child_settings_version','handle_new_user','expire_stale_commands','purge_expired_pairings','guard_device_limit','guard_usage_row','guard_installed_app','guard_app_rule_reserved','guard_device_permissions','clean_device_permissions','bump_on_family_timezone') and has_function_privilege('authenticated', oid, 'execute')), 'none'),
         not exists (select 1 from pub_funcs where proname in ('_hash','_random_code','_purge_family','log_audit','detect_offline_devices','bump_settings_version','bump_child_settings_version','handle_new_user','expire_stale_commands','purge_expired_pairings','guard_device_limit','guard_usage_row','guard_installed_app','guard_app_rule_reserved','guard_device_permissions','clean_device_permissions','bump_on_family_timezone') and has_function_privilege('authenticated', oid, 'execute'))
  union all select 8, 'Every SECURITY DEFINER function pins search_path',
         coalesce((select string_agg(proname, ', ') from pub_funcs where prosecdef and not exists (select 1 from unnest(coalesce(proconfig, '{}')) c where c like 'search_path=%')), 'none'),
         not exists (select 1 from pub_funcs where prosecdef and not exists (select 1 from unnest(coalesce(proconfig, '{}')) c where c like 'search_path=%'))
  union all select 9, 'Subscription plans seeded (free, family, premium)', (select string_agg(id, ', ' order by id) from public.subscription_plans), (select count(*) from public.subscription_plans) = 3
  union all select 10, 'Sign-up trigger exists on auth.users', coalesce((select tgname from pg_trigger where tgrelid = 'auth.users'::regclass and tgname = 'on_auth_user_created'), 'MISSING'),
         exists (select 1 from pg_trigger where tgrelid = 'auth.users'::regclass and tgname = 'on_auth_user_created')
  union all select 11, 'Migration 0006 applied (devices.pairing_pin, children.settings_version)', '',
         exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'devices' and column_name = 'pairing_pin')
         and exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'children' and column_name = 'settings_version')
  union all select 12, 'Realtime publishes the 5 live tables',
         coalesce((select string_agg(tablename, ', ' order by tablename) from pg_publication_tables where pubname = 'supabase_realtime' and schemaname = 'public'), 'publication missing'),
         (select count(*) from pg_publication_tables where pubname = 'supabase_realtime' and schemaname = 'public' and tablename in ('notifications','locations','devices','device_commands','children')) = 5
  union all select 13, 'Migration 0007 applied (command expiry, new-app policy, inventory handshake)', '',
         exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'device_commands' and column_name = 'expires_at')
         and exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'children' and column_name = 'new_app_policy')
         and exists (select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'public' and p.proname = 'submit_initial_inventory')
  union all select 14, 'Reserved (never-restrictable) package list is filled',
         case when to_regclass('public.reserved_packages') is null then 'table missing'
              else (xpath('/row/c/text()', query_to_xml('select count(*) as c from public.reserved_packages', false, true, '')))[1]::text end,
         case when to_regclass('public.reserved_packages') is null then false
              else (xpath('/row/c/text()', query_to_xml('select count(*) as c from public.reserved_packages', false, true, '')))[1]::text::int >= 30 end
  union all select 15, 'Devices cannot delete rows from the parent''s installed-app list', '',
         not has_table_privilege('authenticated', 'public.installed_apps', 'DELETE')
  union all select 16, 'No row-changing helper (guard_/clean_/expire_) is callable by signed-in users',
         coalesce((select string_agg(proname, ', ') from pub_funcs where proname ~ '^(guard_|clean_|expire_)' and has_function_privilege('authenticated', oid, 'execute')), 'none'),
         not exists (select 1 from pub_funcs where proname ~ '^(guard_|clean_|expire_)' and has_function_privilege('authenticated', oid, 'execute'))
  union all select 17, 'Migration 0010 applied (a parent must approve every phone; PINs not stored in the clear)',
         (select count(*)::text from public.devices where pairing_pin is not null),
         exists (select 1 from pub_funcs where proname = 'approve_device_pairing' and has_function_privilege('authenticated', oid, 'execute'))
           and not exists (select 1 from pub_funcs where proname = 'approve_device_pairing' and has_function_privilege('anon', oid, 'execute'))
           and not exists (select 1 from public.devices where pairing_pin is not null)
           and not has_table_privilege('authenticated', 'public.device_pairing_secrets', 'select')
)
select n, check_name, ok, detail from checks order by n;
