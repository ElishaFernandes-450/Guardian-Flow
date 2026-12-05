import { AcceptInviteCard, SignOutLink } from '@/components/setup-forms';

export const metadata = { title: 'Accept invitation' };

export default async function AcceptInvitePage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  return (<><AcceptInviteCard token={sp.token ?? ''} /><div className="text-center"><SignOutLink /></div></>);
}
