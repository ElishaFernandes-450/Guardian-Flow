import { RegisterForm } from '@/components/auth/register-form';

export const metadata = { title: 'Create account' };

export default async function RegisterPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  return (
    <>
      <h1 className="text-2xl font-semibold tracking-tight">Create your family account</h1>
      <p className="mb-7 mt-1.5 text-sm text-muted">You’ll become the family administrator. Invite other guardians later.</p>
      <RegisterForm invite={sp.invite} inviteEmail={sp.email} />
    </>
  );
}
