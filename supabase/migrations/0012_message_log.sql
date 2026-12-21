-- 0012: the full on-screen text log across monitored apps (not just flagged snippets) -
-- what the customer asked for as "text messages displayed... across all platforms plus cellular".
-- content_alerts (0011) stays the separate, AI/keyword-flagged subset with a screengrab attached.
create table public.message_log (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid not null,
  device_id   uuid not null references public.devices (id) on delete cascade,
  app_package text not null check (char_length(app_package) between 1 and 160),
  app_name    text check (app_name is null or char_length(app_name) <= 80),
  sender      text check (sender is null or char_length(sender) <= 120),
  direction   text not null default 'unknown' check (direction in ('incoming', 'outgoing', 'unknown')),
  body        text not null check (char_length(body) between 1 and 2000),
  occurred_at timestamptz not null default now(),
  created_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);
create index message_log_family_time_idx on public.message_log (family_id, child_id, occurred_at desc);
alter table public.message_log enable row level security;
create policy message_log_select on public.message_log for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy message_log_insert on public.message_log for insert to authenticated
  with check (public.is_active_device(device_id, family_id, child_id));
