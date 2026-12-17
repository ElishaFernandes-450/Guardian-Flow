-- =============================================================================
-- Guardian Flow — 0001 core schema
--
-- Identity model
--   * Adults (family administrator / parent) are normal Supabase Auth users
--     (email + password, email verification required).
--   * Child devices authenticate as *anonymous* Supabase Auth users that are
--     bound to exactly one child + one device by redeeming a single-use pairing
--     code (see 0003_rpc.sql). A child never holds a password.
--   * Every user belongs to at most one family (family_members.user_id is unique).
--
-- Integrity model
--   * Child-scoped tables carry (child_id, family_id) with a composite FK to
--     children(id, family_id); device-scoped tables carry
--     (device_id, family_id, child_id) with a composite FK to devices. A row can
--     therefore never point at a child/device of a different family, which is
--     what RLS in 0002 relies on.
-- =============================================================================

create type public.family_role as enum ('admin', 'parent', 'child');

-- ---------------------------------------------------------------- updated_at
create function public.set_updated_at() returns trigger
language plpgsql set search_path = '' as $$
begin
  new.updated_at := now();
  return new;
end $$;

-- ------------------------------------------------------------------ profiles
create table public.profiles (
  id            uuid primary key references auth.users (id) on delete cascade,
  display_name  text not null check (char_length(btrim(display_name)) between 1 and 80),
  timezone      text not null default 'UTC',
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);

-- ------------------------------------------------------------------ families
create table public.families (
  id          uuid primary key default gen_random_uuid(),
  name        text not null check (char_length(btrim(name)) between 1 and 80),
  timezone    text not null default 'UTC',
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now()
);

-- ------------------------------------------------------------------ children
create table public.children (
  id                         uuid primary key default gen_random_uuid(),
  family_id                  uuid not null references public.families (id) on delete cascade,
  name                       text not null check (char_length(btrim(name)) between 1 and 60),
  birth_date                 date check (birth_date is null or birth_date between date '1990-01-01' and date '2100-01-01'),
  color                      text not null default '#14b8a6' check (color ~ '^#[0-9a-fA-F]{6}$'),
  location_sharing_enabled   boolean not null default false,
  daily_limit_minutes        integer check (daily_limit_minutes is null or daily_limit_minutes between 0 and 1440),
  created_by                 uuid references auth.users (id) on delete set null,
  created_at                 timestamptz not null default now(),
  updated_at                 timestamptz not null default now(),
  unique (id, family_id)
);
create index children_family_idx on public.children (family_id);

-- ----------------------------------------------------------- family_members
-- role = 'child' rows are created only by redeem_pairing_code() and are bound
-- to a specific child profile.
create table public.family_members (
  family_id   uuid not null references public.families (id) on delete cascade,
  user_id     uuid not null references auth.users (id) on delete cascade,
  role        public.family_role not null,
  child_id    uuid,
  created_at  timestamptz not null default now(),
  primary key (family_id, user_id),
  unique (user_id),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade,
  check ((role = 'child') = (child_id is not null))
);
create index family_members_family_idx on public.family_members (family_id);

-- ------------------------------------------------------------------- devices
create table public.devices (
  id             uuid primary key default gen_random_uuid(),
  family_id      uuid not null references public.families (id) on delete cascade,
  child_id       uuid not null,
  auth_user_id   uuid unique references auth.users (id) on delete set null,
  name           text not null check (char_length(btrim(name)) between 1 and 60),
  platform       text not null check (platform in ('android', 'ios')),
  model          text check (char_length(model) <= 80),
  os_version     text check (char_length(os_version) <= 40),
  app_version    text check (char_length(app_version) <= 40),
  status         text not null default 'active' check (status in ('active', 'revoked')),
  battery_level  smallint check (battery_level between 0 and 100),
  last_seen_at   timestamptz,
  linked_at      timestamptz not null default now(),
  revoked_at     timestamptz,
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade,
  unique (id, family_id, child_id)
);
create index devices_child_idx on public.devices (child_id);
create index devices_family_idx on public.devices (family_id);

-- ------------------------------------------------------ device_pairing_codes
create table public.device_pairing_codes (
  id            uuid primary key default gen_random_uuid(),
  family_id     uuid not null references public.families (id) on delete cascade,
  child_id      uuid not null,
  code_hash     text not null unique,               -- sha256 hex of the normalised code
  created_by    uuid references auth.users (id) on delete set null,
  expires_at    timestamptz not null,
  redeemed_at   timestamptz,
  redeemed_device_id uuid references public.devices (id) on delete set null,
  created_at    timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);
create index pairing_codes_child_idx on public.device_pairing_codes (child_id);

create table public.pairing_attempts (             -- brute-force throttle; no client access
  id            bigint generated always as identity primary key,
  user_id       uuid not null references auth.users (id) on delete cascade,
  succeeded     boolean not null,
  attempted_at  timestamptz not null default now()
);
create index pairing_attempts_user_idx on public.pairing_attempts (user_id, attempted_at desc);

-- ----------------------------------------------------------- family_invites
create table public.family_invites (
  id           uuid primary key default gen_random_uuid(),
  family_id    uuid not null references public.families (id) on delete cascade,
  email        text not null check (email = lower(btrim(email)) and email like '%_@_%'),
  role         public.family_role not null check (role in ('admin', 'parent')),
  token_hash   text not null unique,
  invited_by   uuid references auth.users (id) on delete set null,
  expires_at   timestamptz not null,
  accepted_at  timestamptz,
  accepted_by  uuid references auth.users (id) on delete set null,
  revoked_at   timestamptz,
  created_at   timestamptz not null default now()
);
create index family_invites_family_idx on public.family_invites (family_id);
create index family_invites_email_idx on public.family_invites (email);

-- ------------------------------------------------------------ installed_apps
create table public.installed_apps (
  id            uuid primary key default gen_random_uuid(),
  family_id     uuid not null references public.families (id) on delete cascade,
  child_id      uuid not null,
  device_id     uuid not null,
  package_id    text not null check (char_length(package_id) between 1 and 200),
  name          text not null check (char_length(name) between 1 and 120),
  category      text not null default 'other',
  first_seen_at timestamptz not null default now(),
  last_seen_at  timestamptz not null default now(),
  foreign key (device_id, family_id, child_id) references public.devices (id, family_id, child_id) on delete cascade,
  unique (device_id, package_id)
);
create index installed_apps_child_idx on public.installed_apps (child_id);

-- ----------------------------------------------------------------- app_rules
create table public.app_rules (
  id                   uuid primary key default gen_random_uuid(),
  family_id            uuid not null references public.families (id) on delete cascade,
  child_id             uuid not null,
  package_id           text not null check (char_length(package_id) between 1 and 200),
  app_name             text not null check (char_length(app_name) between 1 and 120),
  category             text not null default 'other',
  rule                 text not null check (rule in ('allow', 'block', 'limit')),
  daily_limit_minutes  integer check (daily_limit_minutes between 1 and 1440),
  created_by           uuid references auth.users (id) on delete set null,
  created_at           timestamptz not null default now(),
  updated_at           timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade,
  unique (child_id, package_id),
  check ((rule = 'limit') = (daily_limit_minutes is not null))
);

-- ----------------------------------------------------------- app_usage_daily
create table public.app_usage_daily (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid not null,
  device_id   uuid not null,
  usage_date  date not null,
  package_id  text not null check (char_length(package_id) between 1 and 200),
  app_name    text not null check (char_length(app_name) between 1 and 120),
  category    text not null default 'other',
  seconds     integer not null check (seconds between 0 and 86400),
  updated_at  timestamptz not null default now(),
  foreign key (device_id, family_id, child_id) references public.devices (id, family_id, child_id) on delete cascade,
  unique (device_id, usage_date, package_id)
);
create index usage_child_date_idx on public.app_usage_daily (child_id, usage_date desc);

-- ------------------------------------------------------ website filtering
create table public.web_filter_settings (
  child_id            uuid primary key,
  family_id           uuid not null references public.families (id) on delete cascade,
  mode                text not null default 'blocklist' check (mode in ('blocklist', 'allowlist')),
  safe_search         boolean not null default true,
  blocked_categories  text[] not null default '{}',
  updated_at          timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);

create table public.web_filter_rules (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid,                                   -- null = applies to every child in the family
  domain      text not null check (domain = lower(domain) and domain ~ '^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$'),
  action      text not null check (action in ('allow', 'block')),
  created_by  uuid references auth.users (id) on delete set null,
  created_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade,
  unique nulls not distinct (family_id, child_id, domain)
);

-- ----------------------------------------------------------------- schedules
create table public.schedules (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid not null,
  name        text not null check (char_length(btrim(name)) between 1 and 60),
  kind        text not null default 'custom' check (kind in ('bedtime', 'school', 'homework', 'custom')),
  days        smallint[] not null check (cardinality(days) between 1 and 7 and days <@ array[0,1,2,3,4,5,6]::smallint[]),
  start_time  time not null,
  end_time    time not null check (end_time <> start_time),   -- end < start means the window crosses midnight
  enabled     boolean not null default true,
  created_by  uuid references auth.users (id) on delete set null,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);
create index schedules_child_idx on public.schedules (child_id);

-- ----------------------------------------------------------------- locations
create table public.locations (
  id           bigint generated always as identity primary key,
  family_id    uuid not null references public.families (id) on delete cascade,
  child_id     uuid not null,
  device_id    uuid not null,
  lat          double precision not null check (lat between -90 and 90),
  lng          double precision not null check (lng between -180 and 180),
  accuracy_m   real check (accuracy_m >= 0),
  recorded_at  timestamptz not null default now(),
  foreign key (device_id, family_id, child_id) references public.devices (id, family_id, child_id) on delete cascade
);
create index locations_child_time_idx on public.locations (child_id, recorded_at desc);

create table public.geofences (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid,                                  -- null = every child
  name        text not null check (char_length(btrim(name)) between 1 and 60),
  lat         double precision not null check (lat between -90 and 90),
  lng         double precision not null check (lng between -180 and 180),
  radius_m    integer not null check (radius_m between 50 and 50000),
  notify_on   text not null default 'both' check (notify_on in ('enter', 'exit', 'both')),
  enabled     boolean not null default true,
  created_by  uuid references auth.users (id) on delete set null,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade
);

-- ------------------------------------------------------------- notifications
create table public.notifications (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid,
  device_id   uuid,
  type        text not null check (char_length(type) between 1 and 40),
  severity    text not null default 'info' check (severity in ('info', 'warning', 'critical')),
  title       text not null check (char_length(title) between 1 and 160),
  body        text check (char_length(body) <= 1000),
  created_at  timestamptz not null default now(),
  foreign key (child_id, family_id) references public.children (id, family_id) on delete cascade,
  foreign key (device_id) references public.devices (id) on delete cascade
);
create index notifications_family_time_idx on public.notifications (family_id, created_at desc);

create table public.notification_reads (
  notification_id  uuid not null references public.notifications (id) on delete cascade,
  user_id          uuid not null references auth.users (id) on delete cascade,
  read_at          timestamptz not null default now(),
  primary key (notification_id, user_id)
);

create table public.notification_preferences (
  user_id           uuid primary key references auth.users (id) on delete cascade,
  limit_reached     boolean not null default true,
  blocked_attempt   boolean not null default true,
  geofence          boolean not null default true,
  device_offline    boolean not null default true,
  device_events     boolean not null default true,
  updated_at        timestamptz not null default now()
);

-- ----------------------------------------------------------- device_commands
create table public.device_commands (
  id          uuid primary key default gen_random_uuid(),
  family_id   uuid not null references public.families (id) on delete cascade,
  child_id    uuid not null,
  device_id   uuid not null,
  command     text not null check (command in ('lock', 'unlock')),
  status      text not null default 'pending' check (status in ('pending', 'delivered', 'completed', 'failed', 'expired')),
  created_by  uuid references auth.users (id) on delete set null,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  foreign key (device_id, family_id, child_id) references public.devices (id, family_id, child_id) on delete cascade
);
create index device_commands_device_idx on public.device_commands (device_id, status);

-- ------------------------------------------------------------ subscriptions
create table public.subscription_plans (
  id             text primary key,
  name           text not null,
  description    text,
  price_monthly  numeric(10,2) check (price_monthly >= 0),
  currency       text not null default 'INR',
  max_children   integer not null check (max_children > 0),
  max_devices    integer not null check (max_devices > 0),
  max_adults     integer not null check (max_adults > 0),
  features       text[] not null default '{}',
  sort_order     integer not null default 0,
  active         boolean not null default true
);

create table public.subscriptions (
  family_id           uuid primary key references public.families (id) on delete cascade,
  plan_id             text not null references public.subscription_plans (id),
  status              text not null default 'active' check (status in ('active', 'trialing', 'past_due', 'canceled')),
  current_period_end  timestamptz,
  provider            text,
  provider_ref        text,
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now()
);

-- ----------------------------------------------------------------- audit log
create table public.audit_log (
  id          bigint generated always as identity primary key,
  family_id   uuid references public.families (id) on delete cascade,
  actor_id    uuid references auth.users (id) on delete set null,
  action      text not null,
  entity      text,
  entity_id   text,
  metadata    jsonb not null default '{}',
  created_at  timestamptz not null default now()
);
create index audit_family_time_idx on public.audit_log (family_id, created_at desc);

-- ------------------------------------------------------- updated_at triggers
do $$
declare t text;
begin
  foreach t in array array['profiles','families','children','devices','app_rules','app_usage_daily',
    'web_filter_settings','schedules','geofences','notification_preferences','device_commands','subscriptions']
  loop
    execute format('create trigger set_updated_at before update on public.%I
                    for each row execute function public.set_updated_at()', t);
  end loop;
end $$;

-- --------------------------------------------------------------- read views
create view public.daily_screen_time with (security_invoker = true) as
  select family_id, child_id, usage_date, sum(seconds)::integer as seconds
  from public.app_usage_daily
  group by family_id, child_id, usage_date;

create view public.latest_child_locations with (security_invoker = true) as
  select distinct on (child_id) id, family_id, child_id, device_id, lat, lng, accuracy_m, recorded_at
  from public.locations
  order by child_id, recorded_at desc;

select 'chunk 0 of 11 ok' as result;
