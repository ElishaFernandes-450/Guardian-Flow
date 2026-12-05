'use client';
import Link from 'next/link';
import { useState } from 'react';
import { requestPasswordResetAction } from '@/actions/auth';
import { Alert, Button, Field, Input } from '@/components/ui';
import { useAction } from '@/lib/use-action';

export function ForgotForm() {
  const [email, setEmail] = useState('');
  const [sent, setSent] = useState(false);
  const { run, pending } = useAction(requestPasswordResetAction, { refresh: false, onSuccess: () => setSent(true) });
  if (sent) return (
    <div className="space-y-5">
      <Alert tone="success" title="Check your inbox">If an account exists for <strong>{email}</strong>, we’ve sent a link to reset the password. It expires shortly and can be used once.</Alert>
      <Link href="/login" className="block text-center text-sm font-medium text-primary hover:underline">Back to sign in</Link>
    </div>
  );
  return (
    <form onSubmit={(e) => { e.preventDefault(); run(email); }} className="space-y-5" noValidate>
      <Field label="E-mail" htmlFor="email"><Input id="email" type="email" autoComplete="email" inputMode="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="you@example.com" required /></Field>
      <Button type="submit" size="lg" className="w-full" loading={pending}>Send reset link</Button>
      <Link href="/login" className="block text-center text-sm font-medium text-primary hover:underline">Back to sign in</Link>
    </form>
  );
}
