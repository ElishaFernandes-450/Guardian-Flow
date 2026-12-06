import 'server-only';
import type { createClient } from '@/lib/supabase/server';
import type { Child, Device, Family, NotificationPrefs } from '@/lib/types';
import { allowedTypes, DEFAULT_PREFS } from '@/lib/notification-types';

export type Supa = Awaited<ReturnType<typeof createClient>>;

export async function getFamily(supabase: Supa, id: string) {
  const { data } = await supabase.from('families').select('id,name,timezone,created_at').eq('id', id).single();
  return data as Family | null;
}
export async function getChildren(supabase: Supa) {
  const { data } = await supabase.from('children').select('*').order('created_at');
  return (data ?? []) as Child[];
}
export async function getDevices(supabase: Supa, opts: { includeRevoked?: boolean; includePending?: boolean } = {}) {
  let q = supabase.from('devices').select('*').order('linked_at', { ascending: false });
  if (!opts.includeRevoked) q = q.in('status', opts.includePending ? ['active', 'pending'] : ['active']);
  const { data } = await q;
  return (data ?? []) as Device[];
}
export async function getPrefs(supabase: Supa, userId: string): Promise<NotificationPrefs> {
  const { data } = await supabase.from('notification_preferences').select('limit_reached,blocked_attempt,geofence,device_offline,device_events').eq('user_id', userId).maybeSingle();
  return (data as NotificationPrefs | null) ?? DEFAULT_PREFS;
}
export async function getUnreadCount(supabase: Supa, userId: string, prefs: NotificationPrefs) {
  const types = allowedTypes(prefs);
  if (!types.length) return 0;
  const [{ data: n }, { data: r }] = await Promise.all([
    supabase.from('notifications').select('id').in('type', types).order('created_at', { ascending: false }).limit(100),
    supabase.from('notification_reads').select('notification_id').eq('user_id', userId),
  ]);
  const read = new Set((r ?? []).map((x) => x.notification_id as string));
  return (n ?? []).filter((x) => !read.has(x.id as string)).length;
}
/** The child selected via ?child=, defaulting to the first. */
export function pickChild(children: Child[], id?: string) {
  return children.find((c) => c.id === id) ?? children[0] ?? null;
}

export async function getPlanUsage(supabase: Supa, familyId: string) {
  const [{ data: sub }, { data: plans }, c, d, a] = await Promise.all([
    supabase.from('subscriptions').select('family_id,plan_id,status,current_period_end,provider').eq('family_id', familyId).maybeSingle(),
    supabase.from('subscription_plans').select('*').order('sort_order'),
    supabase.from('children').select('id', { count: 'exact', head: true }),
    supabase.from('devices').select('id', { count: 'exact', head: true }).eq('status', 'active'),
    supabase.from('family_members').select('user_id', { count: 'exact', head: true }).in('role', ['admin', 'parent']),
  ]);
  const allPlans = (plans ?? []) as import('@/lib/types').Plan[];
  const subscription = sub as import('@/lib/types').Subscription | null;
  const plan = allPlans.find((p) => p.id === subscription?.plan_id) ?? null;
  return { subscription, plan, plans: allPlans, counts: { children: c.count ?? 0, devices: d.count ?? 0, adults: a.count ?? 0 } };
}
