'use client';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useState } from 'react';
import { loginAction } from '@/actions/auth';
import { Alert, Button, Field, Input } from '@/components/ui';
import { PasswordInput } from '@/components/auth/password-input';
import { useAction } from '@/lib/use-action';

const NOTICES: Record<string, { tone: 'info' | 'success' | 'danger'; text: string }> = {
  deleted: { tone: 'success', text: 'Your account has been deleted.' },
  reset: { tone: 'success', text: 'Password updated. Sign in with your new password.' },
  verified: { tone: 'success', text: 'E-mail verified. You can sign in.' },
  link_expired: { tone: 'danger', text: 'That link is invalid or has expired. Request a new one.' },
  child_account: { tone: 'danger', text: 'Child devices use the Guardian Flow child app. This dashboard is for parents and guardians.' },
};

export function LoginForm({ next, notice, invite }: { next?: string; notice?: string; invite?: string }) {
  const router = useRouter();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [fields, setFields] = useState<Record<string, string>>({});
  const { run, pending } = useAction(loginAction, {
    refresh: false, silent: true,
    onSuccess: (d) => {
      if (d && 'unverifiedEmail' in d) router.push(`/verify-email?email=${encodeURIComponent(d.unverifiedEmail)}&unverified=1`);
      else if (d && 'redirect' in d) router.replace(invite ? `/accept-invite?token=${encodeURIComponent(invite)}` : d.redirect);
    },
    onError: (e, f) => setFields(f ?? { form: e }),
  });
  const n = notice ? NOTICES[notice] : undefined;

  return (
    <form onSubmit={(e) => { e.preventDefault(); setFields({}); run({ email, password, next }); }} className="space-y-5" noValidate>
      {n && <Alert tone={n.tone}>{n.text}</Alert>}
      {fields.form && <Alert tone="danger">{fields.form}</Alert>}
      <Field label="E-mail" htmlFor="email" error={fields.email}>
        <Input id="email" name="email" type="email" autoComplete="email" inputMode="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="you@example.com" required />
      </Field>
      <Field label="Password" htmlFor="password" error={fields.password}>
        <PasswordInput id="password" value={password} onChange={setPassword} autoComplete="current-password" />
      </Field>
      <div className="flex justify-end -mt-2"><Link href="/forgot-password" className="text-sm font-medium text-primary hover:underline">Forgot password?</Link></div>
      <Button type="submit" size="lg" className="w-full" loading={pending}>Sign in</Button>
      <p className="text-center text-sm text-muted">New to Guardian Flow? <Link href={invite ? `/register?invite=${encodeURIComponent(invite)}` : '/register'} className="font-medium text-primary hover:underline">Create an account</Link></p>
    </form>
  );
}
