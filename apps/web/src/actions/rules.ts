'use server';
import { z } from 'zod';
import { actionStaff, NOT_ALLOWED } from '@/lib/action-auth';
import { fail, ok, type ActionResult } from '@/lib/action-result';
import { friendlyError } from '@/lib/errors';
import { parseDomain } from '@/lib/utils';
import { WEB_CATEGORIES } from '@/lib/web-categories';

const uuid = z.string().uuid();
const time = z.string().regex(/^([01]\d|2[0-3]):[0-5]\d(:[0-5]\d)?$/, 'Use a valid time');

/* ------------------------------------------------------------------ apps */
const appRule = z.object({
  childId: uuid, packageId: z.string().trim().min(1, 'Enter the package / bundle id').max(200).regex(/^[A-Za-z0-9._:-]+$/, 'Use letters, numbers, dots and dashes only'),
  appName: z.string().trim().min(1, 'Enter the app name').max(120), category: z.string().trim().min(1).max(40).default('other'),
  rule: z.enum(['allow', 'block', 'limit']), minutes: z.number().int().min(1, 'Minimum 1 minute').max(1440).nullable().optional(),
}).refine((v) => (v.rule === 'limit') === (v.minutes != null), { message: 'Set a limit in minutes for “Limit”', path: ['minutes'] });
export type AppRuleInput = z.input<typeof appRule>;

export async function setAppRuleAction(input: AppRuleInput): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = appRule.safeParse(input); if (!p.success) return fail(p.error.issues[0]!.message);
  const v = p.data;
  const { error } = await a.supabase.from('app_rules').upsert(
    { family_id: a.ctx.family_id, child_id: v.childId, package_id: v.packageId, app_name: v.appName, category: v.category, rule: v.rule, daily_limit_minutes: v.rule === 'limit' ? v.minutes : null, created_by: a.ctx.user_id },
    { onConflict: 'child_id,package_id' });
  return error ? fail(friendlyError(error)) : ok(undefined, v.rule === 'block' ? `${v.appName} is blocked.` : v.rule === 'limit' ? `${v.appName} limited to ${v.minutes} min/day.` : `${v.appName} is allowed.`);
}

export async function setNewAppPolicyAction(input: { childId: string; policy: 'require_approval' | 'allow' | 'block_installs' }): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = z.object({ childId: uuid, policy: z.enum(['require_approval', 'allow', 'block_installs']) }).safeParse(input);
  if (!p.success) return fail('Invalid setting.');
  const { data, error } = await a.supabase.from('children').update({ new_app_policy: p.data.policy }).eq('id', p.data.childId).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'New-app setting saved. It reaches the phone the next time it syncs.') : fail(NOT_ALLOWED);
}

export async function removeAppRuleAction(id: string): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const { data, error } = await a.supabase.from('app_rules').delete().eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'Rule removed.') : fail(NOT_ALLOWED);
}

/* ------------------------------------------------------------ web filter */

export async function saveWebSettingsAction(input: { childId: string; mode: 'blocklist' | 'allowlist'; safeSearch: boolean; categories: string[] }): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const allowed = WEB_CATEGORIES.map((c) => c.key) as string[];
  const p = z.object({ childId: uuid, mode: z.enum(['blocklist', 'allowlist']), safeSearch: z.boolean(), categories: z.array(z.string()).max(30) }).safeParse(input);
  if (!p.success) return fail('Invalid settings.');
  const cats = [...new Set(p.data.categories.filter((c) => allowed.includes(c)))];
  const { error } = await a.supabase.from('web_filter_settings').upsert({ child_id: p.data.childId, family_id: a.ctx.family_id, mode: p.data.mode, safe_search: p.data.safeSearch, blocked_categories: cats }, { onConflict: 'child_id' });
  return error ? fail(friendlyError(error)) : ok(undefined, 'Website filter saved.');
}

export async function addWebRuleAction(input: { childId: string | null; domain: string; action: 'allow' | 'block' }): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = z.object({ childId: uuid.nullable(), domain: z.string().max(300), action: z.enum(['allow', 'block']) }).safeParse(input);
  if (!p.success) return fail('Invalid rule.');
  const domain = parseDomain(p.data.domain);
  if (!domain) return fail('Enter a valid domain, for example example.com');
  const { error } = await a.supabase.from('web_filter_rules').insert({ family_id: a.ctx.family_id, child_id: p.data.childId, domain, action: p.data.action, created_by: a.ctx.user_id });
  if (error?.code === '23505') return fail(`${domain} already has a rule here. Remove it first to change it.`);
  return error ? fail(friendlyError(error)) : ok(undefined, `${domain} ${p.data.action === 'block' ? 'blocked' : 'allowed'}.`);
}

export async function removeWebRuleAction(id: string): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const { data, error } = await a.supabase.from('web_filter_rules').delete().eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'Rule removed.') : fail(NOT_ALLOWED);
}

/* -------------------------------------------------------------- schedules */
const scheduleSchema = z.object({
  id: uuid.optional(), childId: uuid, name: z.string().trim().min(1, 'Enter a name').max(60),
  kind: z.enum(['bedtime', 'school', 'homework', 'custom']), days: z.array(z.number().int().min(0).max(6)).min(1, 'Choose at least one day').max(7),
  start: time, end: time, enabled: z.boolean().default(true),
}).refine((v) => v.start.slice(0, 5) !== v.end.slice(0, 5), { message: 'Start and end time must be different', path: ['end'] });
export type ScheduleInput = z.input<typeof scheduleSchema>;

export async function saveScheduleAction(input: ScheduleInput): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = scheduleSchema.safeParse(input); if (!p.success) return fail(p.error.issues[0]!.message);
  const v = p.data;
  const row = { name: v.name, kind: v.kind, days: [...new Set(v.days)].sort(), start_time: v.start.slice(0, 5), end_time: v.end.slice(0, 5), enabled: v.enabled };
  if (v.id) {
    const { data, error } = await a.supabase.from('schedules').update(row).eq('id', v.id).select('id');
    if (error) return fail(friendlyError(error));
    return data?.length ? ok(undefined, 'Schedule saved.') : fail(NOT_ALLOWED);
  }
  const { error } = await a.supabase.from('schedules').insert({ ...row, family_id: a.ctx.family_id, child_id: v.childId, created_by: a.ctx.user_id });
  return error ? fail(friendlyError(error)) : ok(undefined, 'Schedule created.');
}

export async function toggleScheduleAction(id: string, enabled: boolean): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const { data, error } = await a.supabase.from('schedules').update({ enabled }).eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, enabled ? 'Schedule on.' : 'Schedule off.') : fail(NOT_ALLOWED);
}

export async function deleteScheduleAction(id: string): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const { data, error } = await a.supabase.from('schedules').delete().eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'Schedule deleted.') : fail(NOT_ALLOWED);
}
