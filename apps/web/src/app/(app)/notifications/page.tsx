import { NotificationsView, type NotifView } from '@/components/notifications-view';
import { PageHeader } from '@/components/ui';
import { getChildren, getPrefs } from '@/lib/data';
import { allowedTypes } from '@/lib/notification-types';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';

export const metadata = { title: 'Notifications' };

export default async function NotificationsPage() {
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const prefs = await getPrefs(supabase, ctx.user_id);
  const types = allowedTypes(prefs);
  const [children, notifs, reads] = await Promise.all([
    getChildren(supabase),
    types.length ? supabase.from('notifications').select('id,child_id,type,severity,title,body,created_at').in('type', types).order('created_at', { ascending: false }).limit(200) : Promise.resolve({ data: [] }),
    supabase.from('notification_reads').select('notification_id').eq('user_id', ctx.user_id),
  ]);
  const name = new Map(children.map((c) => [c.id, c.name]));
  const readSet = new Set((reads.data ?? []).map((r) => r.notification_id as string));
  const items: NotifView[] = ((notifs.data ?? []) as { id: string; child_id: string | null; type: string; severity: 'info' | 'warning' | 'critical'; title: string; body: string | null; created_at: string }[])
    .map((n) => ({ id: n.id, type: n.type, severity: n.severity, title: n.title, body: n.body, at: n.created_at, childName: n.child_id ? (name.get(n.child_id) ?? null) : null, read: readSet.has(n.id) }));
  return (
    <>
      <PageHeader title="Notifications" description="Alerts from your children’s devices, updated live." />
      <NotificationsView items={items} prefs={prefs} />
    </>
  );
}
