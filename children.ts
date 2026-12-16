'use server';
import { z } from 'zod';
import { actionStaff, NOT_ALLOWED } from '@/lib/action-auth';
import { fail, ok, type ActionResult } from '@/lib/action-result';
import { friendlyError } from '@/lib/errors';

const uuid = z.string().uuid();
const childFields = z.object({
  name: z.string().trim().min(1, 'Enter a name').max(60),
  birthDate: z.string().regex(/^\d{4}-\d{2}-\d{2}$/, 'Use a valid date').nullable().optional().or(z.literal('')),
  color: z.string().regex(/^#[0-9a-fA-F]{6}$/, 'Pick a colour'),
  dailyLimitMinutes: z.number().int().min(0).max(1440).nullable().optional(),
});
export type ChildInput = z.input<typeof childFields>;

const toRow = (v: z.output<typeof childFields>) => ({ name: v.name, birth_date: v.birthDate || null, color: v.color, daily_limit_minutes: v.dailyLimitMinutes ?? null });

export async function addChildAction(input: ChildInput): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = childFields.safeParse(input); if (!p.success) return fail(p.error.issues[0]!.message);
  const { error } = await a.supabase.from('children').insert({ ...toRow(p.data), family_id: a.ctx.family_id, created_by: a.ctx.user_id });
  return error ? fail(friendlyError(error)) : ok(undefined, `${p.data.name} was added.`);
}

export async function updateChildAction(id: string, input: ChildInput): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const p = childFields.safeParse(input); if (!p.success) return fail(p.error.issues[0]!.message);
  const { data, error } = await a.supabase.from('children').update(toRow(p.data)).eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'Profile saved.') : fail(NOT_ALLOWED);
}

export async function deleteChildAction(id: string, confirmName: string): Promise<ActionResult> {
  const a = await actionStaff({ adminOnly: true }); if (!a || !uuid.safeParse(id).success) return fail('Only the family administrator can delete a child profile.');
  const { data: child } = await a.supabase.from('children').select('name').eq('id', id).single();
  if (!child) return fail(NOT_ALLOWED);
  if (confirmName.trim().toLowerCase() !== (child.name as string).toLowerCase()) return fail('The name you typed does not match.');
  const { data, error } = await a.supabase.from('children').delete().eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'Child profile and all of its data were deleted.') : fail(NOT_ALLOWED);
}

export async function setLocationSharingAction(id: string, enabled: boolean): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const { data, error } = await a.supabase.from('children').update({ location_sharing_enabled: enabled }).eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, enabled ? 'Location sharing turned on.' : 'Location sharing turned off.') : fail(NOT_ALLOWED);
}

/** replacesDeviceId is set when re-linking a phone that was reset or reinstalled: the old record is replaced once the new one is confirmed on the device. */
export async function createPairingCodeAction(childId: string, replacesDeviceId?: string): Promise<ActionResult<{ code: string; expiresAt: string }>> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(childId).success) return fail(NOT_ALLOWED);
  if (replacesDeviceId !== undefined && !uuid.safeParse(replacesDeviceId).success) return fail(NOT_ALLOWED);
  const { data, error } = await a.supabase.rpc('create_pairing_code', { p_child_id: childId, p_replaces_device_id: replacesDeviceId ?? null });
  if (error) return fail(friendlyError(error));
  const row = (data as { pairing_code: string; code_expires_at: string }[])[0]!;
  return ok({ code: row.pairing_code, expiresAt: row.code_expires_at });
}

/** Cancels a link request that is still waiting for confirmation on the child's device (the database deletes the pending record and its temporary login). */
export async function cancelPairingRequestAction(deviceId: string): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(deviceId).success) return fail(NOT_ALLOWED);
  const { data: dev } = await a.supabase.from('devices').select('status').eq('id', deviceId).maybeSingle();
  if (!dev || dev.status !== 'pending') return fail('That request is no longer waiting.');
  const { error } = await a.supabase.rpc('revoke_device', { p_device_id: deviceId });
  return error ? fail(friendlyError(error)) : ok(undefined, 'Link request cancelled.');
}

/** A parent types the 6-digit PIN shown on the child's phone. The database checks the PIN, counts wrong tries and records who approved. */
export async function approveDevicePairingAction(deviceId: string, pin: string): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(deviceId).success) return fail(NOT_ALLOWED);
  const p = z.string().trim().regex(/^\d{6}$/, 'Enter the 6-digit PIN shown on the phone').safeParse(pin); if (!p.success) return fail(p.error.issues[0]!.message);
  const { data, error } = await a.supabase.rpc('approve_device_pairing', { p_device_id: deviceId, p_pin: p.data });
  if (error) return fail(friendlyError(error));
  const r = (data ?? {}) as { ok?: boolean; error?: string; attempts_left?: number };
  if (r.ok) return ok(undefined, 'Approved. Now ask the child to tap Confirm on the phone.');
  if (r.error === 'wrong_pin') return fail(`That PIN is wrong. ${r.attempts_left ?? 0} ${r.attempts_left === 1 ? 'try' : 'tries'} left.`);
  if (r.error === 'too_many_attempts') return fail('Too many wrong PINs. The request was cancelled. Create a new code and start again.');
  return fail('That request has expired or was already handled.');
}

export async function renameDeviceAction(id: string, name: string): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const p = z.string().trim().min(1, 'Enter a name').max(60).safeParse(name); if (!p.success) return fail(p.error.issues[0]!.message);
  const { data, error } = await a.supabase.from('devices').update({ name: p.data }).eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'Device renamed.') : fail(NOT_ALLOWED);
}

export async function revokeDeviceAction(id: string): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const { error } = await a.supabase.rpc('revoke_device', { p_device_id: id });
  return error ? fail(friendlyError(error)) : ok(undefined, 'Device unlinked. It can no longer access this family.');
}

export async function sendDeviceCommandAction(deviceId: string, command: 'lock' | 'unlock'): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(deviceId).success || !['lock', 'unlock'].includes(command)) return fail(NOT_ALLOWED);
  const { data: dev } = await a.supabase.from('devices').select('id,child_id,family_id,status').eq('id', deviceId).single();
  if (!dev || dev.status !== 'active') return fail('That device is not active.');
  const { error } = await a.supabase.from('device_commands').insert({ family_id: dev.family_id, child_id: dev.child_id, device_id: dev.id, command, created_by: a.ctx.user_id });
  return error ? fail(friendlyError(error)) : ok(undefined, `${command === 'lock' ? 'Lock' : 'Unlock'} request sent. If the device does not pick it up within 10 minutes, the request expires and you can send it again.`);
}
