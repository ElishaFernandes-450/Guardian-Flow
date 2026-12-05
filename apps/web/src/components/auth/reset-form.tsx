'use client';
import { useRouter } from 'next/navigation';
import { useState } from 'react';
import { setNewPasswordAction } from '@/actions/auth';
import { Alert, Button, Field } from '@/components/ui';
import { PasswordInput } from '@/components/auth/password-input';
import { useAction } from '@/lib/use-action';

export function ResetForm() {
  const router = useRouter();
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [fields, setFields] = useState<Record<string, string>>({});
  const { run, pending } = useAction(setNewPasswordAction, { refresh: false, silent: true, onSuccess: () => router.replace('/dashboard'), onError: (e, f) => setFields(f ?? { form: e }) });
  return (
    <form onSubmit={(e) => { e.preventDefault(); setFields({}); run({ password, confirm }); }} className="space-y-5" noValidate>
      {fields.form && <Alert tone="danger">{fields.form}</Alert>}
      <Field label="New password" htmlFor="password" hint="At least 12 characters with upper-case, lower-case and a number." error={fields.password}>
        <PasswordInput id="password" value={password} onChange={setPassword} autoComplete="new-password" showMeter invalid={!!fields.password} />
      </Field>
      <Field label="Confirm new password" htmlFor="confirm" error={fields.confirm}>
        <PasswordInput id="confirm" value={confirm} onChange={setConfirm} autoComplete="new-password" invalid={!!fields.confirm} />
      </Field>
      <Button type="submit" size="lg" className="w-full" loading={pending}>Update password</Button>
    </form>
  );
}
