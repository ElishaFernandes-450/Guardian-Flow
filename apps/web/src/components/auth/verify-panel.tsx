'use client';
import { MailCheck } from 'lucide-react';
import Link from 'next/link';
import { useEffect, useState } from 'react';
import { resendVerificationAction } from '@/actions/auth';
import { Alert, Button } from '@/components/ui';
import { useAction } from '@/lib/use-action';

export function VerifyPanel({ email, unverified }: { email?: string; unverified?: boolean }) {
  const [cooldown, setCooldown] = useState(0);
  useEffect(() => { if (cooldown <= 0) return; const t = setTimeout(() => setCooldown((c) => c - 1), 1000); return () => clearTimeout(t); }, [cooldown]);
  const { run, pending } = useAction(resendVerificationAction, { refresh: false, onSuccess: () => setCooldown(60) });
  return (
    <div className="space-y-6 text-center">
      <span className="mx-auto inline-flex h-16 w-16 items-center justify-center rounded-2xl bg-gradient-to-br from-primary/20 to-accent/20 text-primary animate-fade-up"><MailCheck className="h-8 w-8" /></span>
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">Check your e-mail</h1>
        <p className="mt-2 text-sm text-muted">
          {unverified ? 'Your e-mail address is not verified yet. ' : 'We sent a verification link to '}
          {email ? <strong className="text-fg">{email}</strong> : 'your inbox'}. Open it to activate your account — links expire after a short time.
        </p>
      </div>
      {unverified && <Alert tone="warning">You need to verify your e-mail before you can sign in.</Alert>}
      <div className="space-y-3">
        {email && <Button variant="outline" className="w-full" loading={pending} disabled={cooldown > 0} onClick={() => run(email)}>{cooldown > 0 ? `Resend available in ${cooldown}s` : 'Resend verification e-mail'}</Button>}
        <Link href="/login" className="block text-sm font-medium text-primary hover:underline">Back to sign in</Link>
      </div>
    </div>
  );
}
