-- 0011: call/SMS logs (metadata only, never content), per-number allow/block rules,
-- content-keyword alerts with an optional screengrab, and an SOS/panic button.
-- Same patterns as the existing device-authenticated tables (locations, app_activity_log).

-- ------------------------------------------------------------------ call_log
create table public.call_log (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid not null,
  device_id   uuid not null references public.devices (id) on delete cascade,
  direction   text not null check (direction in ('incoming', 'outgoing', 'missed')),
  number      text not null check (char_length(number) between 1 and 40),
  started_at  timestamptz not null,
  duration_sec integer check (duration_sec is null or duration_sec >= 0),
  created_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);
create index call_log_family_time_idx on public.call_log (family_id, child_id, started_at desc);
alter table public.call_log enable row level security;
create policy call_log_select on public.call_log for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy call_log_insert on public.call_log for insert to authenticated
  with check (public.is_active_device(device_id, family_id, child_id));

-- ------------------------------------------------------------------- sms_log
-- Who texted who, and when - never the message text itself.
create table public.sms_log (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid not null,
  device_id   uuid not null references public.devices (id) on delete cascade,
  direction   text not null check (direction in ('incoming', 'outgoing')),
  number      text not null check (char_length(number) between 1 and 40),
  sent_at     timestamptz not null,
  created_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);
create index sms_log_family_time_idx on public.sms_log (family_id, child_id, sent_at desc);
alter table public.sms_log enable row level security;
create policy sms_log_select on public.sms_log for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy sms_log_insert on public.sms_log for insert to authenticated
  with check (public.is_active_device(device_id, family_id, child_id));

-- ------------------------------------------------------------ call_number_rules
-- Parent-managed only: a child's phone never writes these, it only reads them.
create table public.call_number_rules (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid not null,
  number      text not null check (char_length(number) between 1 and 40),
  label       text check (label is null or char_length(label) <= 60),
  action      text not null check (action in ('allow', 'block')),
  created_by  uuid references auth.users (id) on delete set null,
  created_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade,
  unique (child_id, number)
);
alter table public.call_number_rules enable row level security;
create policy call_number_rules_select on public.call_number_rules for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy call_number_rules_write on public.call_number_rules for all to authenticated
  using (public.is_family_staff(family_id)) with check (public.is_family_staff(family_id));

-- ------------------------------------------------------------------ content_alerts
-- A short on-screen snippet that matched a flagged keyword/category, with the risk level
-- Guardian Flow Kids worked out on the phone, and (when it managed to capture one) a path to a
-- screengrab taken at that moment in the "content-alerts" storage bucket.
create table public.content_alerts (
  id              uuid primary key default gen_random_uuid(),
  family_id       uuid not null references public.families (id) on delete cascade,
  child_id        uuid not null,
  device_id       uuid not null references public.devices (id) on delete cascade,
  app_package     text not null check (char_length(app_package) between 1 and 160),
  app_name        text check (app_name is null or char_length(app_name) <= 80),
  risk            text not null check (risk in ('low', 'medium', 'high')),
  category        text not null check (char_length(category) between 1 and 40),
  snippet         text check (snippet is null or char_length(snippet) <= 400),
  screenshot_path text check (screenshot_path is null or char_length(screenshot_path) <= 300),
  created_at      timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);
create index content_alerts_family_time_idx on public.content_alerts (family_id, child_id, created_at desc);
alter table public.content_alerts enable row level security;
create policy content_alerts_select on public.content_alerts for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy content_alerts_insert on public.content_alerts for insert to authenticated
  with check (public.is_active_device(device_id, family_id, child_id));

-- Screengrabs for content_alerts. Path convention: "<family_id>/<device_id>/<file>".
insert into storage.buckets (id, name, public) values ('content-alerts', 'content-alerts', false)
  on conflict (id) do nothing;

create function public.content_alert_upload_ok(p_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.devices d
    where d.auth_user_id = (select auth.uid()) and d.status = 'active'
      and d.id::text = split_part(p_name, '/', 2)
      and d.family_id::text = split_part(p_name, '/', 1)
  );
$$;

create function public.content_alert_read_ok(p_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select case when split_part(p_name, '/', 1) ~ '^[0-9a-fA-F-]{36}$'
    then public.is_family_staff(split_part(p_name, '/', 1)::uuid) else false end;
$$;

create policy content_alerts_storage_insert on storage.objects for insert to authenticated
  with check (bucket_id = 'content-alerts' and public.content_alert_upload_ok(name));
create policy content_alerts_storage_select on storage.objects for select to authenticated
  using (bucket_id = 'content-alerts' and public.content_alert_read_ok(name));

-- ------------------------------------------------------------- monitoring toggles
alter table public.child_controls
  add column if not exists monitor_calls_enabled boolean not null default false,
  add column if not exists monitor_messages_enabled boolean not null default false,
  add column if not exists calls_incoming_enabled boolean not null default true,
  add column if not exists calls_outgoing_enabled boolean not null default true,
  add column if not exists smart_alerts_enabled boolean not null default false;

-- ------------------------------------------------------------------------ SOS
-- The child's own phone calls this. No permission check beyond "this is a real, active
-- device" - a panic button that could be blocked by a setting would defeat its own purpose.
create function public.send_sos(p_lat double precision default null, p_lng double precision default null, p_message text default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare uid uuid := (select auth.uid()); d public.devices; v_child public.children;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into d from public.devices where auth_user_id = uid and status = 'active';
  if not found then raise exception 'device_not_active' using errcode = '42501'; end if;
  select * into v_child from public.children where id = d.child_id;

  if p_lat is not null and p_lng is not null then
    insert into public.locations (family_id, child_id, device_id, lat, lng, recorded_at)
      values (d.family_id, d.child_id, d.id, p_lat, p_lng, now());
  end if;

  insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
    values (d.family_id, d.child_id, d.id, 'sos', 'critical',
            coalesce(v_child.name, 'Your child') || ' used the SOS button',
            coalesce(nullif(btrim(p_message), ''), 'They asked for help right now.') ||
            case when p_lat is not null then ' Their location was sent with this alert.' else '' end);
  perform public.log_audit(d.family_id, 'child.sos', 'device', d.id::text, jsonb_build_object('child_id', d.child_id));
  return jsonb_build_object('ok', true);
end $$;

revoke all on function public.send_sos(double precision, double precision, text) from public, anon, authenticated;
grant execute on function public.send_sos(double precision, double precision, text) to authenticated;
