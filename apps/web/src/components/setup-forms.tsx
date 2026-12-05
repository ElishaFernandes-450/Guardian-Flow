'use client';
import { useRouter } from 'next/navigation';
import { useState } from 'react';
import { acceptInviteAction, createFamilyAction } from '@/actions/family';
import { signOutAction } from '@/actions/auth';
import { Button, Card, CardBody, Field, Input } from '@/components/ui';
import { useAction } from '@/lib/use-action';

export function CreateFamilyCard({ defaultName }: { defaultName: string }) {
  const router = useRouter();
  const [name, setName] = useState(defaultName);
  const { run, pending } = useAction(createFamilyAction, { refresh: false, onSuccess: (d) => d && router.replace(d.redirect) });
  return (
    <Card><CardBody>
      <h1 className="text-xl font-semibold tracking-tight">Set up your family</h1>
      <p className="mb-5 mt-1 text-sm text-muted">You’re not part of a family yet. Create one and you’ll be its administrator.</p>
      <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); run(name); }}>
        <Field label="Family name" htmlFor="family"><Input id="family" value={name} onChange={(e) => setName(e.target.value)} maxLength={80} required /></Field>
        <Button type="submit" className="w-full" loading={pending}>Create family</Button>
      </form>
    </CardBody></Card>
  );
}

export function AcceptInviteCard({ token }: { token: string }) {
  const router = useRouter();
  const [t, setT] = useState(token);
  const { run, pending } = useAction(acceptInviteAction, { refresh: false, onSuccess: (d) => d && router.replace(d.redirect) });
  return (
    <Card><CardBody>
      <h1 className="text-xl font-semibold tracking-tight">Join with an invitation</h1>
      <p className="mb-5 mt-1 text-sm text-muted">Your e-mail address must match the one the invitation was sent to.</p>
      <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); run(t.trim()); }}>
        <Field label="Invitation code" htmlFor="token"><Input id="token" value={t} onChange={(e) => setT(e.target.value)} autoComplete="off" spellCheck={false} required /></Field>
        <Button type="submit" className="w-full" loading={pending}>Accept invitation</Button>
      </form>
    </CardBody></Card>
  );
}

export function SignOutLink() {
  const router = useRouter();
  const { run } = useAction(signOutAction, { refresh: false, silent: true, onSuccess: () => router.replace('/login') });
  return <button onClick={() => run('local')} className="mt-6 text-sm text-muted hover:text-fg hover:underline">Sign out</button>;
}
