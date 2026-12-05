'use server';
import { actionStaff, NOT_ALLOWED } from '@/lib/action-auth';
import { fail, ok, type ActionResult } from '@/lib/action-result';
import { friendlyError } from '@/lib/errors';

/** Falling back to the free plan is the only plan change a client may make; paid plans need a payment provider. */
export async function switchToFreeAction(): Promise<ActionResult> {
  const a = await actionStaff({ adminOnly: true });
  if (!a) return fail('Only the family administrator can change the plan.');
  const { error } = await a.supabase.rpc('switch_to_free_plan');
  return error ? fail(friendlyError(error)) : ok(undefined, 'You are now on the Free plan.');
}

/** Everything the signed-in guardian is allowed to read, as one JSON document (RLS applies to every query). */
export async function exportFamilyDataAction(): Promise<ActionResult<{ json: string; filename: string }>> {
  const a = await actionStaff();
  if (!a) return fail(NOT_ALLOWED);
  const s = a.supabase;
  const [family, members, children, devices, usage, rules, webSettings, webRules, schedules, geofences, locations, notifications] = await Promise.all([
    s.from('families').select('id,name,timezone,created_at').eq('id', a.ctx.family_id).single(),
    s.from('family_members').select('user_id,role,created_at').neq('role', 'child'),
    s.from('children').select('*'),
    s.from('devices').select('id,child_id,name,platform,model,os_version,app_version,status,battery_level,last_seen_at,linked_at,revoked_at'),
    s.from('app_usage_daily').select('child_id,device_id,usage_date,package_id,app_name,category,seconds').limit(50000),
    s.from('app_rules').select('child_id,package_id,app_name,category,rule,daily_limit_minutes'),
    s.from('web_filter_settings').select('child_id,mode,safe_search,blocked_categories'),
    s.from('web_filter_rules').select('child_id,domain,action,created_at'),
    s.from('schedules').select('child_id,name,kind,days,start_time,end_time,enabled'),
    s.from('geofences').select('child_id,name,lat,lng,radius_m,notify_on,enabled'),
    s.from('locations').select('child_id,device_id,lat,lng,accuracy_m,recorded_at').order('recorded_at', { ascending: false }).limit(20000),
    s.from('notifications').select('child_id,type,severity,title,body,created_at').order('created_at', { ascending: false }).limit(5000),
  ]);
  const doc = {
    exportedAt: new Date().toISOString(), exportedBy: a.ctx.user_id,
    family: family.data, members: members.data, children: children.data, devices: devices.data, appUsageDaily: usage.data, appRules: rules.data,
    webFilterSettings: webSettings.data, webFilterRules: webRules.data, schedules: schedules.data, geofences: geofences.data, locations: locations.data, notifications: notifications.data,
  };
  return ok({ json: JSON.stringify(doc, null, 2), filename: `guardian-flow-export-${new Date().toISOString().slice(0, 10)}.json` });
}
