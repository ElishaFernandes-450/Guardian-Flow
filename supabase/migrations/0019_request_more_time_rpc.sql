-- The child's "Ask for more time" button has called this RPC since it was first built, but the function was
-- never created - so every request silently failed and no parent ever saw one. This adds it, following the
-- same pattern as send_sos (security definer, resolves the child from the device's own login, rate-limited
-- to one request every 5 minutes per child).

create or replace function public.request_more_time(p_minutes integer default 15)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $function$
declare uid uuid := (select auth.uid()); d public.devices; v_child public.children; v_mins integer;
begin
  if uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into d from public.devices where auth_user_id = uid and status = 'active';
  if not found then raise exception 'device_not_active' using errcode = '42501'; end if;
  if exists (
    select 1 from public.notifications
    where child_id = d.child_id and type = 'extra_time_request' and created_at > now() - interval '5 minutes'
  ) then
    raise exception 'rate_limited' using errcode = '42901';
  end if;
  select * into v_child from public.children where id = d.child_id;
  v_mins := greatest(1, least(coalesce(p_minutes, 15), 180));

  insert into public.notifications (family_id, child_id, device_id, type, severity, title, body)
    values (d.family_id, d.child_id, d.id, 'extra_time_request', 'info',
            coalesce(v_child.name, 'Your child') || ' asked for ' || v_mins || ' more minutes',
            'Approve to give them ' || v_mins || ' extra minutes right now, or deny.');
  return jsonb_build_object('ok', true, 'minutes', v_mins);
end $function$;

revoke all on function public.request_more_time(integer) from public;
grant execute on function public.request_more_time(integer) to authenticated;
