-- Lets the parent block a whole category of apps (Games, Social, Video, etc.), not just one app at a time.
-- "Family pause" itself needs no new column - it reuses the existing per-child locked_at/lock_mode, just set
-- for every child in the family at once from the parent app.

alter table public.child_controls
  add column if not exists blocked_categories text[] not null default '{}';
alter table public.child_controls
  drop constraint if exists child_controls_blocked_categories_len;
alter table public.child_controls
  add constraint child_controls_blocked_categories_len check (cardinality(blocked_categories) <= 20);
