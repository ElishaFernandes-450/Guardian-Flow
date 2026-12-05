import { VerifyPanel } from '@/components/auth/verify-panel';

export const metadata = { title: 'Verify your e-mail' };

export default async function VerifyEmailPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  return <VerifyPanel email={sp.email} unverified={sp.unverified === '1'} />;
}
