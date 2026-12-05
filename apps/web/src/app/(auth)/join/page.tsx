import Link from 'next/link';
import { redirect } from 'next/navigation';
import { UserPlus } from 'lucide-react';
import { createClient } from '@/lib/supabase/server';

export const metadata = { title: 'Join a family' };

export default async function JoinPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  const token = sp.token;
  if (!token) redirect('/login');
  const supabase = await createClient();
  const { data: { user } } = await supabase.auth.getUser();
  if (user) redirect(`/accept-invite?token=${encodeURIComponent(token)}`);
  const q = `invite=${encodeURIComponent(token)}${sp.email ? `&email=${encodeURIComponent(sp.email)}` : ''}`;
  return (
    <div className="space-y-6 text-center">
      <span className="mx-auto inline-flex h-16 w-16 items-center justify-center rounded-2xl bg-gradient-to-br from-primary/20 to-accent/20 text-primary"><UserPlus className="h-8 w-8" /></span>
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">You’ve been invited</h1>
        <p className="mt-2 text-sm text-muted">Join a Guardian Flow family as a parent or guardian. Use the e-mail address the invitation was sent to{sp.email ? <> (<strong className="text-fg">{sp.email}</strong>)</> : null}.</p>
      </div>
      <div className="space-y-3">
        <Link href={`/register?${q}`} className="inline-flex h-12 w-full items-center justify-center rounded-xl bg-gradient-to-br from-primary to-accent font-medium text-primary-fg">Create an account</Link>
        <Link href={`/login?${q}`} className="inline-flex h-12 w-full items-center justify-center rounded-xl border border-border bg-surface font-medium">I already have an account</Link>
      </div>
    </div>
  );
}
