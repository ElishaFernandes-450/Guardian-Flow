import { FamilyManager, type AuditView, type InviteView, type MemberView } from '@/components/family-manager';
import { PageHeader } from '@/components/ui';
import { getFamily, getPlanUsage } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';

export const metadata = { title: 'Family' };

const ACTIONS: Record<string, string> = {
  'family.created': 'created the family', 'pairing_code.created': 'generated a device pairing code', 'device.linked': 'linked a device', 'device.revoked': 'unlinked a device',
  'invite.created': 'invited a guardian', 'invite.accepted': 'accepted an invitation', 'invite.revoked': 'revoked an invitation', 'member.role_changed': 'changed a member’s role',
  'member.removed': 'removed a member', 'member.left': 'left the family', 'member.account_deleted': 'deleted their account', 'subscription.downgraded': 'moved to the Free plan',
};

export default async function FamilyPage() {
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const isAdmin = ctx.role === 'admin';
  const [family, mem, inv, aud, plan] = await Promise.all([
    getFamily(supabase, ctx.family_id),
    supabase.from('family_members').select('user_id,role,created_at').neq('role', 'child').order('created_at'),
    isAdmin ? supabase.from('family_invites').select('id,email,role,expires_at').is('accepted_at', null).is('revoked_at', null).gt('expires_at', new Date().toISOString()).order('created_at', { ascending: false }) : Promise.resolve({ data: [] }),
    isAdmin ? supabase.from('audit_log').select('id,actor_id,action,entity,metadata,created_at').order('created_at', { ascending: false }).limit(30) : Promise.resolve({ data: [] }),
    getPlanUsage(supabase, ctx.family_id),
  ]);
  const ids = [...new Set([...(mem.data ?? []).map((m) => m.user_id as string), ...((aud.data ?? []) as { actor_id: string | null }[]).map((a) => a.actor_id).filter(Boolean) as string[]])];
  const { data: profiles } = ids.length ? await supabase.from('profiles').select('id,display_name').in('id', ids) : { data: [] };
  const name = new Map((profiles ?? []).map((p) => [p.id as string, p.display_name as string]));
  const fmt = (iso: string) => new Date(iso).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });

  const members: MemberView[] = (mem.data ?? []).map((m) => ({ userId: m.user_id as string, name: name.get(m.user_id as string) ?? 'Guardian', role: m.role as 'admin' | 'parent', since: fmt(m.created_at as string), isMe: m.user_id === ctx.user_id }));
  const invites: InviteView[] = ((inv.data ?? []) as { id: string; email: string; role: 'admin' | 'parent'; expires_at: string }[]).map((i) => ({ id: i.id, email: i.email, role: i.role, expires: fmt(i.expires_at) }));
  const audit: AuditView[] = ((aud.data ?? []) as { id: number; actor_id: string | null; action: string; metadata: Record<string, unknown>; created_at: string }[]).map((a) => ({
    id: a.id, action: ACTIONS[a.action] ?? a.action, actor: a.actor_id ? (name.get(a.actor_id) ?? 'A guardian') : 'A child device', at: a.created_at,
    detail: a.action === 'invite.created' && typeof a.metadata.email === 'string' ? a.metadata.email : '',
  }));

  return (
    <>
      <PageHeader title="Family" description="Manage who can see and control your family’s account." />
      <FamilyManager family={{ name: family?.name ?? '', timezone: family?.timezone ?? 'UTC' }} members={members} invites={invites} audit={audit} isAdmin={isAdmin} adultLimit={{ used: plan.counts.adults + invites.length, max: plan.plan?.max_adults ?? null }} />
    </>
  );
}
