-- 0014: storage + a row per best-effort call recording. See CallRecording.kt for the (large, honest)
-- caveats on when this can actually capture anything on modern Android.
create table public.call_recordings (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid not null,
  device_id   uuid not null references public.devices (id) on delete cascade,
  number      text check (number is null or char_length(number) <= 40),
  started_at  timestamptz not null default now(),
  duration_sec integer check (duration_sec is null or duration_sec >= 0),
  audio_path  text not null check (char_length(audio_path) <= 300),
  note        text check (note is null or char_length(note) <= 200),
  created_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);
create index call_recordings_family_time_idx on public.call_recordings (family_id, child_id, started_at desc);
alter table public.call_recordings enable row level security;
create policy call_recordings_select on public.call_recordings for select to authenticated
  using (public.is_family_staff(family_id) or public.is_child_of(family_id, child_id));
create policy call_recordings_insert on public.call_recordings for insert to authenticated
  with check (public.is_active_device(device_id, family_id, child_id));

insert into storage.buckets (id, name, public) values ('call-recordings', 'call-recordings', false)
  on conflict (id) do nothing;

create function public.call_recording_upload_ok(p_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.devices d
    where d.auth_user_id = (select auth.uid()) and d.status = 'active'
      and d.id::text = split_part(p_name, '/', 2)
      and d.family_id::text = split_part(p_name, '/', 1)
  );
$$;

create function public.call_recording_read_ok(p_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select case when split_part(p_name, '/', 1) ~ '^[0-9a-fA-F-]{36}$'
    then public.is_family_staff(split_part(p_name, '/', 1)::uuid) else false end;
$$;

create policy call_recordings_storage_insert on storage.objects for insert to authenticated
  with check (bucket_id = 'call-recordings' and public.call_recording_upload_ok(name));
create policy call_recordings_storage_select on storage.objects for select to authenticated
  using (bucket_id = 'call-recordings' and public.call_recording_read_ok(name));
