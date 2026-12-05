'use server';
import { z } from 'zod';
import { createClient } from '@/lib/supabase/server';
import { actionStaff, NOT_ALLOWED } from '@/lib/action-auth';
import { fail, ok, type ActionResult } from '@/lib/action-result';
import { friendlyError } from '@/lib/errors';
import { siteUrl } from '@/lib/env';

const tzOk = (tz: string) => { try { new Intl.DateTimeFormat('en', { timeZone: tz }); return true; } catch { return false; } };

export async function createFamilyAction(name: string): Promise<ActionResult<{ redirect: string }>> {
  const parsed = z.string().trim().min(1, 'Enter a family name').max(80).safeParse(name);
  if (!parsed.success) return fail(parsed.error.issues[0]!.message);
  const supabase = await createClient();
  const { error } = await supabase.rpc('create_my_family', { p_name: parsed.data });
  return error ? fail(friendlyError(error)) : ok({ redirect: '/dashboard' });
}

export async function acceptInviteAction(token: string): Promise<ActionResult<{ redirect: string }>> {
  if (!token || token.length > 200) return fail('This invitation is invalid, expired or already used.');
  const supabase = await createClient();
  const { error } = await supabase.rpc('accept_family_invite', { p_token: token.trim() });
  return error ? fail(friendlyError(error)) : ok({ redirect: '/dashboard' }, 'Welcome to the family!');
}

export async function updateFamilyAction(input: { name: string; timezone: string }): Promise<ActionResult> {
  const a = await actionStaff({ adminOnly: true });
  if (!a) return fail(NOT_ALLOWED);
  const parsed = z.object({ name: z.string().trim().min(1, 'Enter a family name').max(80), timezone: z.string().refine(tzOk, 'Unknown time zone') }).safeParse(input);
  if (!parsed.success) return fail(parsed.error.issues[0]!.message);
  const { data, error } = await a.supabase.from('families').update(parsed.data).eq('id', a.ctx.family_id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'Family settings saved.') : fail(NOT_ALLOWED);
}

export async function createInviteAction(input: { email: string; role: 'admin' | 'parent' }): Promise<ActionResult<{ link: string; email: string; expires: string }>> {
  const a = await actionStaff({ adminOnly: true });
  if (!a) return fail(NOT_ALLOWED);
  const parsed = z.object({ email: z.string().trim().toLowerCase().email('Enter a valid e-mail address'), role: z.enum(['admin', 'parent']) }).safeParse(input);
  if (!parsed.success) return fail(parsed.error.issues[0]!.message);
  const { data, error } = await a.supabase.rpc('create_family_invite', { p_email: parsed.data.email, p_role: parsed.data.role });
  if (error) return fail(friendlyError(error));
  const row = (data as { invite_token: string; invite_expires_at: string }[])[0]!;
  const link = `${siteUrl()}/join?token=${row.invite_token}&email=${encodeURIComponent(parsed.data.email)}`;
  return ok({ link, email: parsed.data.email, expires: row.invite_expires_at }, 'Invitation created.');
}

export async function revokeInviteAction(id: string): Promise<ActionResult> {
  const a = await actionStaff({ adminOnly: true });
  if (!a || !z.string().uuid().safeParse(id).success) return fail(NOT_ALLOWED);
  const { error } = await a.supabase.rpc('revoke_family_invite', { p_invite_id: id });
  return error ? fail(friendlyError(error)) : ok(undefined, 'Invitation revoked.');
}

export async function setMemberRoleAction(userId: string, role: 'admin' | 'parent'): Promise<ActionResult> {
  const a = await actionStaff({ adminOnly: true });
  if (!a || !z.string().uuid().safeParse(userId).success || !['admin', 'parent'].includes(role)) return fail(NOT_ALLOWED);
  const { error } = await a.supabase.rpc('set_member_role', { p_user_id: userId, p_role: role });
  return error ? fail(friendlyError(error)) : ok(undefined, 'Role updated.');
}

export async function removeMemberAction(userId: string): Promise<ActionResult> {
  const a = await actionStaff({ adminOnly: true });
  if (!a || !z.string().uuid().safeParse(userId).success) return fail(NOT_ALLOWED);
  const { error } = await a.supabase.rpc('remove_member', { p_user_id: userId });
  return error ? fail(friendlyError(error)) : ok(undefined, 'Member removed from the family.');
}

export async function leaveFamilyAction(): Promise<ActionResult<{ redirect: string }>> {
  const a = await actionStaff();
  if (!a) return fail(NOT_ALLOWED);
  const { error } = await a.supabase.rpc('leave_family');
  return error ? fail(friendlyError(error)) : ok({ redirect: '/welcome' }, 'You left the family.');
}

export async function deleteFamilyAction(confirmName: string): Promise<ActionResult<{ redirect: string }>> {
  const a = await actionStaff({ adminOnly: true });
  if (!a) return fail(NOT_ALLOWED);
  const { error } = await a.supabase.rpc('delete_family', { p_confirm_name: confirmName });
  return error ? fail(friendlyError(error)) : ok({ redirect: '/welcome' }, 'Family deleted.');
}
