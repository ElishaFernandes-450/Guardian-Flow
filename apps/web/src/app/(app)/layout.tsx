import { AppShell } from '@/components/app-shell';
import { getPrefs, getUnreadCount } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';

export default async function AppLayout({ children }: { children: React.ReactNode }) {
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const prefs = await getPrefs(supabase, ctx.user_id);
  const unread = await getUnreadCount(supabase, ctx.user_id, prefs);
  return (
    <AppShell user={{ name: ctx.display_name ?? 'Parent', email: ctx.email ?? '' }} familyId={ctx.family_id} familyName={ctx.family_name ?? 'My family'} role={ctx.role} unread={unread}>
      {children}
    </AppShell>
  );
}
