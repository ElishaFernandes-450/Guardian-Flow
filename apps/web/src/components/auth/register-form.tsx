'use client';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useState } from 'react';
import { registerAction } from '@/actions/auth';
import { Alert, Button, Field, Input } from '@/components/ui';
import { PasswordInput } from '@/components/auth/password-input';
import { useAction } from '@/lib/use-action';

export function RegisterForm({ invite, inviteEmail }: { invite?: string; inviteEmail?: string }) {
  const router = useRouter();
  const [v, setV] = useState({ displayName: '', familyName: '', email: inviteEmail ?? '', password: '', confirm: '', acceptTerms: false });
  const [fields, setFields] = useState<Record<string, string>>({});
  const { run, pending } = useAction(registerAction, {
    refresh: false, silent: true,
    onSuccess: (d) => router.push(`/verify-email?email=${encodeURIComponent(d?.email ?? v.email)}`),
    onError: (e, f) => setFields(f ?? { form: e }),
  });
  const set = (k: keyof typeof v) => (val: string | boolean) => setV((s) => ({ ...s, [k]: val }));

  return (
    <form onSubmit={(e) => { e.preventDefault(); setFields({}); run({ ...v, inviteToken: invite }); }} className="space-y-4" noValidate>
      {invite && <Alert tone="info" title="You’ve been invited to join a family">Create your account with the invited e-mail address. You’ll join the family after verifying it.</Alert>}
      {fields.form && <Alert tone="danger">{fields.form}</Alert>}
      <Field label="Your name" htmlFor="displayName" error={fields.displayName}>
        <Input id="displayName" autoComplete="name" value={v.displayName} onChange={(e) => set('displayName')(e.target.value)} placeholder="Alex Morgan" required />
      </Field>
      {!invite && (
        <Field label="Family name" htmlFor="familyName" hint="Optional. Shown to other guardians." error={fields.familyName}>
          <Input id="familyName" value={v.familyName} onChange={(e) => set('familyName')(e.target.value)} placeholder="The Morgans" />
        </Field>
      )}
      <Field label="E-mail" htmlFor="email" error={fields.email}>
        <Input id="email" type="email" autoComplete="email" inputMode="email" value={v.email} onChange={(e) => set('email')(e.target.value)} readOnly={!!inviteEmail} required />
      </Field>
      <Field label="Password" htmlFor="password" hint="At least 12 characters with upper-case, lower-case and a number." error={fields.password}>
        <PasswordInput id="password" value={v.password} onChange={set('password')} autoComplete="new-password" showMeter invalid={!!fields.password} />
      </Field>
      <Field label="Confirm password" htmlFor="confirm" error={fields.confirm}>
        <PasswordInput id="confirm" value={v.confirm} onChange={set('confirm')} autoComplete="new-password" invalid={!!fields.confirm} />
      </Field>
      <label className="flex items-start gap-2.5 text-sm text-muted">
        <input type="checkbox" checked={v.acceptTerms} onChange={(e) => set('acceptTerms')(e.target.checked)} className="mt-0.5 h-4 w-4 rounded border-border accent-[rgb(var(--primary))]" />
        <span>I am an adult and the parent or legal guardian of the children I will add, and I agree to the Terms and Privacy Policy.</span>
      </label>
      {fields.acceptTerms && <p role="alert" className="-mt-2 text-xs text-danger">{fields.acceptTerms}</p>}
      <Button type="submit" size="lg" className="w-full" loading={pending}>Create account</Button>
      <p className="text-center text-sm text-muted">Already have an account? <Link href={invite ? `/login?invite=${encodeURIComponent(invite)}` : '/login'} className="font-medium text-primary hover:underline">Sign in</Link></p>
    </form>
  );
}
