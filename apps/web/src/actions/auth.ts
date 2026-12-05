'use server';
import { cookies } from 'next/headers';
import { z } from 'zod';
import { createClient } from '@/lib/supabase/server';
import { siteUrl } from '@/lib/env';
import { fail, ok, type ActionResult } from '@/lib/action-result';
import { friendlyError } from '@/lib/errors';
import { passwordSchema } from '@/lib/password';
import { safeNext } from '@/lib/utils';

const emailSchema = z.string().trim().toLowerCase().email('Enter a valid e-mail address').max(254);
const flatten = (e: z.ZodError) => {
  const fields: Record<string, string> = {};
  for (const i of e.issues) fields[String(i.path[0] ?? 'form')] ??= i.message;
  return fail(Object.values(fields)[0] ?? 'Check the form and try again.', fields);
};

export async function registerAction(input: { displayName: string; familyName?: string; email: string; password: string; confirm: string; inviteToken?: string; acceptTerms: boolean }): Promise<ActionResult<{ email: string }>> {
  const schema = z.object({
    displayName: z.string().trim().min(1, 'Enter your name').max(80),
    familyName: z.string().trim().max(80).optional(),
    email: emailSchema,
    password: passwordSchema,
    confirm: z.string(),
    inviteToken: z.string().trim().max(200).optional(),
    acceptTerms: z.literal(true, { errorMap: () => ({ message: 'Please accept the terms to continue' }) }),
  }).refine((v) => v.password === v.confirm, { message: 'Passwords do not match', path: ['confirm'] });
  const parsed = schema.safeParse(input);
  if (!parsed.success) return flatten(parsed.error);
  const v = parsed.data;

  const supabase = await createClient();
  const next = v.inviteToken ? `/accept-invite?token=${encodeURIComponent(v.inviteToken)}` : '/dashboard';
  const { error } = await supabase.auth.signUp({
    email: v.email,
    password: v.password,
    options: {
      emailRedirectTo: `${siteUrl()}/auth/confirm?next=${encodeURIComponent(next)}`,
      data: { display_name: v.displayName, ...(v.familyName ? { family_name: v.familyName } : {}), ...(v.inviteToken ? { invite_token: v.inviteToken } : {}) },
    },
  });
  if (error) {
    if (error.code === 'weak_password') return fail('That password is too weak. Choose a longer, less common password.', { password: 'Too weak' });
    if (error.code === 'over_email_send_rate_limit' || error.status === 429) return fail('Too many attempts. Please wait a few minutes and try again.');
    return fail('We could not create your account. Please check your details and try again.');
  }
  // A session is never trusted until the e-mail is verified (enforced by the database as well).
  await supabase.auth.signOut();
  // Same response whether or not the address was already registered (no account enumeration).
  return ok({ email: v.email });
}

export async function loginAction(input: { email: string; password: string; next?: string }): Promise<ActionResult<{ redirect: string } | { unverifiedEmail: string }>> {
  const parsed = z.object({ email: emailSchema, password: z.string().min(1, 'Enter your password').max(200) }).safeParse(input);
  if (!parsed.success) return flatten(parsed.error);
  const supabase = await createClient();
  const { error } = await supabase.auth.signInWithPassword(parsed.data);
  if (error) {
    if (error.code === 'email_not_confirmed') return ok({ unverifiedEmail: parsed.data.email });
    if (error.status === 429) return fail('Too many attempts. Please wait a few minutes and try again.');
    // Only a real credentials rejection may say "incorrect": an unreachable or failing auth service must not
    // look like a wrong password.
    if (error.code === 'invalid_credentials' || error.status === 400) return fail('Incorrect e-mail or password.');
    return fail('We couldn’t reach the sign-in service. Please try again in a moment.');
  }
  return ok({ redirect: safeNext(input.next) });
}

export async function resendVerificationAction(email: string): Promise<ActionResult> {
  const parsed = emailSchema.safeParse(email);
  if (!parsed.success) return fail('Enter a valid e-mail address');
  const supabase = await createClient();
  const { error } = await supabase.auth.resend({ type: 'signup', email: parsed.data, options: { emailRedirectTo: `${siteUrl()}/auth/confirm?next=/dashboard` } });
  if (error?.status === 429 || error?.code === 'over_email_send_rate_limit') return fail('Please wait a minute before requesting another e-mail.');
  return ok(undefined, 'If that address is waiting for verification, a new e-mail is on its way.');
}

export async function requestPasswordResetAction(email: string): Promise<ActionResult> {
  const parsed = emailSchema.safeParse(email);
  if (!parsed.success) return fail('Enter a valid e-mail address');
  const supabase = await createClient();
  const { error } = await supabase.auth.resetPasswordForEmail(parsed.data, { redirectTo: `${siteUrl()}/auth/confirm?next=/reset-password` });
  if (error?.status === 429 || error?.code === 'over_email_send_rate_limit') return fail('Please wait a minute before requesting another e-mail.');
  return ok(undefined, 'If an account exists for that address, a reset link is on its way.');   // never reveal whether it exists
}

/** Completes a recovery: the user arrives with a short-lived recovery session from /auth/confirm. */
export async function setNewPasswordAction(input: { password: string; confirm: string }): Promise<ActionResult> {
  const parsed = z.object({ password: passwordSchema, confirm: z.string() }).refine((v) => v.password === v.confirm, { message: 'Passwords do not match', path: ['confirm'] }).safeParse(input);
  if (!parsed.success) return flatten(parsed.error);
  const supabase = await createClient();
  const { error } = await supabase.auth.updateUser({ password: parsed.data.password });
  if (error) {
    if (error.code === 'same_password') return fail('Choose a password you have not used before.', { password: 'Must be different' });
    if (error.code === 'weak_password') return fail('That password is too weak.', { password: 'Too weak' });
    return fail('This reset link has expired. Request a new one.');
  }
  await supabase.auth.signOut({ scope: 'others' });   // a password reset signs out every other session
  return ok(undefined, 'Password updated.');
}

export async function changePasswordAction(input: { current: string; password: string; confirm: string }): Promise<ActionResult> {
  const parsed = z.object({ current: z.string().min(1, 'Enter your current password'), password: passwordSchema, confirm: z.string() }).refine((v) => v.password === v.confirm, { message: 'Passwords do not match', path: ['confirm'] }).safeParse(input);
  if (!parsed.success) return flatten(parsed.error);
  const supabase = await createClient();
  const { data: { user } } = await supabase.auth.getUser();
  if (!user?.email) return fail('Please sign in again.');
  const { error: verifyError } = await supabase.auth.signInWithPassword({ email: user.email, password: parsed.data.current });
  if (verifyError) return fail('Your current password is incorrect.', { current: 'Incorrect password' });
  const { error } = await supabase.auth.updateUser({ password: parsed.data.password });
  if (error) return fail(error.code === 'same_password' ? 'Choose a password you have not used before.' : 'Could not update the password.', error.code === 'same_password' ? { password: 'Must be different' } : undefined);
  await supabase.auth.signOut({ scope: 'others' });
  return ok(undefined, 'Password changed. Other devices were signed out.');
}

export async function signOutAction(scope: 'local' | 'others' | 'global'): Promise<ActionResult<{ redirect?: string }>> {
  const supabase = await createClient();
  const { error } = await supabase.auth.signOut({ scope });
  if (error && scope !== 'local') return fail('Could not sign out. Please try again.');
  return ok(scope === 'others' ? {} : { redirect: '/login' }, scope === 'others' ? 'Signed out of all other devices.' : undefined);
}

export async function revokeSessionAction(sessionId: string): Promise<ActionResult> {
  if (!z.string().uuid().safeParse(sessionId).success) return fail('Invalid session.');
  const supabase = await createClient();
  const { data, error } = await supabase.rpc('revoke_my_session', { p_session_id: sessionId });
  if (error) return fail(friendlyError(error));
  return data ? ok(undefined, 'Session signed out.') : fail('That session no longer exists.');
}

export async function updateProfileAction(input: { displayName: string; timezone: string }): Promise<ActionResult> {
  const parsed = z.object({ displayName: z.string().trim().min(1, 'Enter your name').max(80), timezone: z.string().min(1).max(64) }).safeParse(input);
  if (!parsed.success) return flatten(parsed.error);
  try { new Intl.DateTimeFormat('en', { timeZone: parsed.data.timezone }); } catch { return fail('Unknown time zone.', { timezone: 'Unknown time zone' }); }
  const supabase = await createClient();
  const { data: { user } } = await supabase.auth.getUser();
  if (!user) return fail('Please sign in again.');
  const { error } = await supabase.from('profiles').update({ display_name: parsed.data.displayName, timezone: parsed.data.timezone }).eq('id', user.id);
  return error ? fail(friendlyError(error)) : ok(undefined, 'Profile saved.');
}

export async function deleteAccountAction(confirmEmail: string): Promise<ActionResult<{ redirect: string }>> {
  const supabase = await createClient();
  const { error } = await supabase.rpc('delete_my_account', { p_confirm_email: confirmEmail });
  if (error) return fail(friendlyError(error));
  try { await supabase.auth.signOut({ scope: 'local' }); } catch { /* the user no longer exists server-side */ }
  const jar = await cookies();
  jar.getAll().filter((c) => c.name.startsWith('sb-')).forEach((c) => jar.delete(c.name));
  return ok({ redirect: '/login?deleted=1' });
}
