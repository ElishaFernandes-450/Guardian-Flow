import { SubscriptionView } from '@/components/subscription-view';
import { PageHeader } from '@/components/ui';
import { getPlanUsage } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';

export const metadata = { title: 'Subscription' };

export default async function SubscriptionPage() {
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const { subscription, plans, counts } = await getPlanUsage(supabase, ctx.family_id);
  return (
    <>
      <PageHeader title="Subscription" description="Your plan and what it includes." />
      <SubscriptionView plans={plans} currentId={subscription?.plan_id ?? null} status={subscription?.status ?? null} usage={counts} isAdmin={ctx.role === 'admin'} />
    </>
  );
}
