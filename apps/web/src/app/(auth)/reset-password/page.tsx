import { redirect } from 'next/navigation';
import { ResetForm } from '@/components/auth/reset-form';
import { createClient } from '@/lib/supabase/server';

export const metadata = { title: 'Choose a new password' };

export default async function ResetPasswordPage() {
  const supabase = await createClient();
  const { data: { user } } = await supabase.auth.getUser();
  if (!user) redirect('/login?error=link_expired');   // only reachable with a valid recovery session
  return (
    <>
      <h1 className="text-2xl font-semibold tracking-tight">Choose a new password</h1>
      <p className="mb-7 mt-1.5 text-sm text-muted">You’ll be signed out of all your other devices.</p>
      <ResetForm />
    </>
  );
}
