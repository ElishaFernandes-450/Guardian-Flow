-- =============================================================================
-- Guardian Flow — 0005 function privileges (allow-list)
--
-- PostgreSQL grants EXECUTE on every new function to PUBLIC, and Supabase adds
-- grants for anon/authenticated through default privileges. A schema-scoped
-- "alter default privileges ... revoke" cannot remove the built-in PUBLIC grant,
-- so we close everything explicitly here and then open ONLY the allow-list.
-- Keep this migration LAST: re-run its pattern whenever a function is added.
-- (supabase/tests/01_security_tests.sql asserts the internal functions are not callable.)
-- =============================================================================
revoke all on all functions in schema public from public, anon, authenticated;

-- Future functions created by this role are not executable by PUBLIC unless granted.
alter default privileges revoke execute on functions from public;
alter default privileges in schema public revoke execute on functions from anon, authenticated;

-- Helpers referenced by RLS policies (evaluated as the calling role).
grant execute on function
  public.is_verified_user(), public.is_family_staff(uuid), public.is_family_admin(uuid),
  public.is_child_of(uuid, uuid), public.is_child_in_family(uuid),
  public.is_active_device(uuid, uuid, uuid), public.child_location_enabled(uuid)
to authenticated;

-- Client-callable RPCs (signed-in users only; anon gets nothing).
grant execute on function
  public.create_pairing_code(uuid), public.redeem_pairing_code(text, text, text, text, text, text),
  public.revoke_device(uuid), public.create_my_family(text),
  public.create_family_invite(text, public.family_role), public.revoke_family_invite(uuid),
  public.accept_family_invite(text), public.set_member_role(uuid, public.family_role),
  public.remove_member(uuid), public.leave_family(),
  public.list_my_sessions(), public.revoke_my_session(uuid),
  public.delete_my_account(text), public.delete_family(text),
  public.switch_to_free_plan(), public.mark_all_notifications_read(), public.get_my_context()
to authenticated;

-- NOT granted (internal only): _hash, _random_code, _purge_family, log_audit, trigger functions.
