import { AccountView } from '@/components/account-view';
import { PageHeader } from '@/components/ui';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';
import type { SessionRow } from '@/lib/types';

export const metadata = { title: 'Account' };

export default async function AccountPage() {
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const [{ data: profile }, { data: sessions }] = await Promise.all([
    supabase.from('profiles').select('display_name,timezone').eq('id', ctx.user_id).single(),
    supabase.rpc('list_my_sessions'),
  ]);
  return (
    <>
      <PageHeader title="Account" description="Your profile, password, sessions and personal data." />
      <AccountView email={ctx.email ?? ''} verified={ctx.email_verified} displayName={(profile?.display_name as string) ?? ctx.display_name ?? ''} timezone={(profile?.timezone as string) ?? 'UTC'} role={ctx.role} sessions={(sessions ?? []) as SessionRow[]} />
    </>
  );
}
