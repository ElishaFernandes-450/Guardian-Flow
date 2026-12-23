-- These 6 tables have had row-level security policies since they were created, but were never given the
-- base table GRANT that Postgres checks before RLS even runs - so every single request to them failed with
-- 403, for every user, since the day they were built. This is why calls/SMS/messages, call blocking rules,
-- call recordings and Smart Alerts screenshots have never actually reached the parent or the child's own
-- enforcement, despite the app code being correct. RLS policies (already in place) keep deciding who sees
-- what; this only removes the blanket wall in front of them.
grant select, insert, update, delete on public.call_log to authenticated;
grant select, insert, update, delete on public.sms_log to authenticated;
grant select, insert, update, delete on public.message_log to authenticated;
grant select, insert, update, delete on public.call_number_rules to authenticated;
grant select, insert, update, delete on public.content_alerts to authenticated;
grant select, insert, update, delete on public.call_recordings to authenticated;
