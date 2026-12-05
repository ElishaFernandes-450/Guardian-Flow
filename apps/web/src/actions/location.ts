'use server';
import { z } from 'zod';
import { actionStaff, NOT_ALLOWED } from '@/lib/action-auth';
import { fail, ok, type ActionResult } from '@/lib/action-result';
import { friendlyError } from '@/lib/errors';

const uuid = z.string().uuid();
const geofence = z.object({
  childId: uuid.nullable(), name: z.string().trim().min(1, 'Enter a name').max(60),
  lat: z.number().min(-90, 'Latitude must be between -90 and 90').max(90, 'Latitude must be between -90 and 90'),
  lng: z.number().min(-180, 'Longitude must be between -180 and 180').max(180, 'Longitude must be between -180 and 180'),
  radius: z.number().int().min(50, 'Minimum radius is 50 m').max(50000, 'Maximum radius is 50 km'), notifyOn: z.enum(['enter', 'exit', 'both']),
});
export type GeofenceInput = z.input<typeof geofence>;

export async function addGeofenceAction(input: GeofenceInput): Promise<ActionResult> {
  const a = await actionStaff(); if (!a) return fail(NOT_ALLOWED);
  const p = geofence.safeParse(input); if (!p.success) return fail(p.error.issues[0]!.message);
  const v = p.data;
  const { error } = await a.supabase.from('geofences').insert({ family_id: a.ctx.family_id, child_id: v.childId, name: v.name, lat: v.lat, lng: v.lng, radius_m: v.radius, notify_on: v.notifyOn, created_by: a.ctx.user_id });
  return error ? fail(friendlyError(error)) : ok(undefined, `${v.name} added.`);
}

export async function toggleGeofenceAction(id: string, enabled: boolean): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const { data, error } = await a.supabase.from('geofences').update({ enabled }).eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, enabled ? 'Place alerts on.' : 'Place alerts off.') : fail(NOT_ALLOWED);
}

export async function deleteGeofenceAction(id: string): Promise<ActionResult> {
  const a = await actionStaff(); if (!a || !uuid.safeParse(id).success) return fail(NOT_ALLOWED);
  const { data, error } = await a.supabase.from('geofences').delete().eq('id', id).select('id');
  if (error) return fail(friendlyError(error));
  return data?.length ? ok(undefined, 'Place removed.') : fail(NOT_ALLOWED);
}

export async function clearLocationHistoryAction(childId: string): Promise<ActionResult> {
  const a = await actionStaff({ adminOnly: true }); if (!a || !uuid.safeParse(childId).success) return fail('Only the family administrator can clear location history.');
  const { error } = await a.supabase.from('locations').delete().eq('child_id', childId);
  return error ? fail(friendlyError(error)) : ok(undefined, 'Location history cleared.');
}
