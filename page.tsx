import { ChildrenManager, type ChildView, type DeviceView } from '@/components/children-manager';
import { PageHeader } from '@/components/ui';
import { getChildren, getDevices, getFamily, getPlanUsage } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';
import { deriveInventoryState } from '@gf/shared/device-connection';
import { ageFromBirthDate, dateInTz, relativeTime } from '@/lib/utils';

export const metadata = { title: 'Children & devices' };

export default async function ChildrenPage() {
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const family = await getFamily(supabase, ctx.family_id);
  const tz = family?.timezone ?? 'UTC';
  const today = dateInTz(tz);
  const [children, devices, usage, cmds, planUsage] = await Promise.all([
    getChildren(supabase), getDevices(supabase, { includePending: true }),
    supabase.from('daily_screen_time').select('child_id,seconds').eq('usage_date', today),
    supabase.from('device_commands').select('device_id,command').eq('status', 'pending').gt('expires_at', new Date().toISOString()).order('created_at'),
    getPlanUsage(supabase, ctx.family_id),
  ]);
  const todayBy = new Map((usage.data ?? []).map((u) => [u.child_id as string, u.seconds as number]));
  const pending = new Map((cmds.data ?? []).map((c) => [c.device_id as string, c.command as 'lock' | 'unlock']));
  const now = Date.now();

  const childViews: ChildView[] = children.map((c) => ({ ...c, age: ageFromBirthDate(c.birth_date), todaySeconds: todayBy.get(c.id) ?? 0 }));
  const deviceViews: DeviceView[] = devices.map((d) => ({
    id: d.id, child_id: d.child_id, name: d.name, platform: d.platform, model: d.model, os_version: d.os_version, app_version: d.app_version,
    battery_level: d.battery_level, lastSeen: relativeTime(d.last_seen_at, now),
    online: d.status === 'active' && !!d.last_seen_at && now - new Date(d.last_seen_at).getTime() < 5 * 60_000, pendingCommand: pending.get(d.id) ?? null,
    status: d.status === 'pending' ? 'pending' : 'active', approved: d.status === 'pending' && !!d.approved_at, pendingExpiresAt: d.status === 'pending' ? d.pending_expires_at : null,
    inventory: d.status === 'active' ? deriveInventoryState(d.confirmed_at, d.inventory_finalized_at, now) : null,
  }));

  return (
    <>
      <PageHeader title="Children & devices" description="Create a profile for each child and link their devices securely with one-time codes." />
      <ChildrenManager children={childViews} devices={deviceViews} isAdmin={ctx.role === 'admin'} childLimit={{ used: children.length, max: planUsage.plan?.max_children ?? null }} />
    </>
  );
}
