-- Removes the "Live screen" / screen-share feature entirely, at the owner's request: no app build
-- (Android or iOS) issues live_view/live_view_stop commands or reads/writes the live-view bucket
-- any more, so this backend support for it is dropped too, rather than left as dead, unused access.

drop policy if exists gf_live_device_delete on storage.objects;
drop policy if exists gf_live_device_insert on storage.objects;
drop policy if exists gf_live_device_select on storage.objects;
drop policy if exists gf_live_device_update on storage.objects;
drop policy if exists gf_live_staff_select on storage.objects;

-- The "live-view" bucket row itself is left in place: Supabase blocks deleting storage tables
-- directly from SQL ("Use the Storage API instead"), and it was already confirmed empty (no
-- frames were ever left behind) with every policy on it now dropped above, so nothing can read
-- or write to it any more. Delete the bucket by hand in the Supabase dashboard's Storage section
-- if you want it gone entirely - it is otherwise harmless and unused.

delete from public.device_commands where command in ('live_view', 'live_view_stop');

alter table public.device_commands drop constraint if exists device_commands_command_allowed;
alter table public.device_commands add constraint device_commands_command_allowed
  check (command = any (array['lock', 'unlock']));
