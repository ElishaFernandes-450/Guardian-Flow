import { LoginForm } from '@/components/auth/login-form';

export const metadata = { title: 'Sign in' };

export default async function LoginPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  const notice = sp.deleted ? 'deleted' : sp.reset ? 'reset' : sp.verified ? 'verified' : sp.error;
  return (
    <>
      <h1 className="text-2xl font-semibold tracking-tight">Welcome back</h1>
      <p className="mb-7 mt-1.5 text-sm text-muted">Sign in to your family dashboard.</p>
      <LoginForm next={sp.next} notice={notice} invite={sp.invite} />
    </>
  );
}
