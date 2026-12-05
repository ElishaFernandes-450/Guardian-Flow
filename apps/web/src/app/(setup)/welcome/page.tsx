import { redirect } from 'next/navigation';
import { CreateFamilyCard, AcceptInviteCard, SignOutLink } from '@/components/setup-forms';
import { getContext } from '@/lib/session';

export const metadata = { title: 'Welcome' };

export default async function WelcomePage() {
  const ctx = await getContext();
  if (ctx?.family_id) redirect('/dashboard');
  return (
    <div className="space-y-4">
      <CreateFamilyCard defaultName={ctx?.display_name ? `${ctx.display_name}’s family` : ''} />
      <AcceptInviteCard token="" />
      <div className="text-center"><SignOutLink /></div>
    </div>
  );
}
