-- 0017: a parent-editable "blocked words" list, and letting the child's phone actually tell the
-- family (as a real row in `notifications`, not just a silent `content_alerts` entry) when a
-- website is blocked or a high-risk Smart Alert keyword is matched. Nothing here changes what the
-- phone collects - only what happens with a match it already finds today.

alter table public.child_controls
  add column if not exists blocked_words text[] not null default '{}';

alter table public.child_controls
  drop constraint if exists child_controls_blocked_words_len;
alter table public.child_controls
  add constraint child_controls_blocked_words_len check (cardinality(blocked_words) <= 50);

-- 'content_alert' joins the existing device-raised notification types, for a high-risk Smart
-- Alert keyword match (self-harm, weapons, "meeting a stranger", malicious/pirated software) -
-- distinct from 'blocked_attempt', which is specifically a website the child was stopped from
-- opening.
drop policy if exists notif_insert on public.notifications;
create policy notif_insert on public.notifications for insert to authenticated
  with check (device_id is not null and child_id is not null
              and public.is_active_device(device_id, family_id, child_id)
              and type in ('limit_reached', 'blocked_attempt', 'content_alert', 'geofence_enter', 'geofence_exit', 'device_offline', 'device_event'));
