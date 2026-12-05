'use server';
import { z } from 'zod';
import { actionStaff, NOT_ALLOWED } from '@/lib/action-auth';
import { fail, ok, type ActionResult } from '@/lib/action-result';
import { friendlyError } from '@/lib/errors';

const ids = z.array(z.string().uuid()).min(1).max(200);

export async function markReadAction(idList: string[], read: boolean): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = ids.safeParse(idList); if (!p.success) return fail('Nothing selected.');
  if (read) {
    const { error } = await a.supabase.from('notification_reads').upsert(p.data.map((id) => ({ notification_id: id, user_id: a.ctx.user_id })), { onConflict: 'notification_id,user_id', ignoreDuplicates: true });
    return error ? fail(friendlyError(error)) : ok();
  }
  const { error } = await a.supabase.from('notification_reads').delete().eq('user_id', a.ctx.user_id).in('notification_id', p.data);
  return error ? fail(friendlyError(error)) : ok();
}

export async function markAllReadAction(): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const { error } = await a.supabase.rpc('mark_all_notifications_read');
  return error ? fail(friendlyError(error)) : ok(undefined, 'All notifications marked as read.');
}

export async function deleteNotificationsAction(idList: string[]): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = ids.safeParse(idList); if (!p.success) return fail('Nothing selected.');
  const { error } = await a.supabase.from('notifications').delete().in('id', p.data);
  return error ? fail(friendlyError(error)) : ok(undefined, p.data.length === 1 ? 'Notification deleted.' : 'Notifications deleted.');
}

export async function savePrefsAction(prefs: { limit_reached: boolean; blocked_attempt: boolean; geofence: boolean; device_offline: boolean; device_events: boolean }): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = z.object({ limit_reached: z.boolean(), blocked_attempt: z.boolean(), geofence: z.boolean(), device_offline: z.boolean(), device_events: z.boolean() }).safeParse(prefs);
  if (!p.success) return fail('Invalid preferences.');
  const { error } = await a.supabase.from('notification_preferences').update(p.data).eq('user_id', a.ctx.user_id);
  return error ? fail(friendlyError(error)) : ok(undefined, 'Preferences saved.');
}
