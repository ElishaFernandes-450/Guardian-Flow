-- 0013: a separate on/off switch for call-audio recording, kept apart from the plain
-- call/SMS metadata toggles (monitor_calls_enabled etc. from 0011) since recording audio is a
-- materially bigger step than logging who-called-when, and the two should not be bundled together.
alter table public.child_controls add column if not exists record_calls_enabled boolean not null default false;
