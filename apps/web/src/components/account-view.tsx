'use client';
import { Download, Laptop, LogOut, Trash2 } from 'lucide-react';
import { useRouter } from 'next/navigation';
import { useMemo, useState } from 'react';
import { changePasswordAction, deleteAccountAction, revokeSessionAction, signOutAction, updateProfileAction } from '@/actions/auth';
import { exportFamilyDataAction } from '@/actions/billing';
import { PasswordInput } from '@/components/auth/password-input';
import { LocalTime } from '@/components/local-time';
import { Alert, Badge, Button, Card, CardBody, CardHeader, ConfirmDialog, Field, Input, Select, SegmentedControl } from '@/components/ui';
import { useAction } from '@/lib/use-action';
import { describeUserAgent } from '@/lib/utils';
import type { SessionRow } from '@/lib/types';

type Tab = 'profile' | 'security' | 'data';

export function AccountView({ email, verified, displayName, timezone, role, sessions }: { email: string; verified: boolean; displayName: string; timezone: string; role: 'admin' | 'parent'; sessions: SessionRow[] }) {
  const [tab, setTab] = useState<Tab>('profile');
  return (
    <div className="space-y-6">
      <SegmentedControl label="Account sections" value={tab} onChange={setTab} options={[{ value: 'profile', label: 'Profile' }, { value: 'security', label: 'Security' }, { value: 'data', label: 'Data & privacy' }]} />
      {tab === 'profile' && <Profile email={email} verified={verified} displayName={displayName} timezone={timezone} role={role} />}
      {tab === 'security' && <Security sessions={sessions} />}
      {tab === 'data' && <DataPanel email={email} role={role} />}
    </div>
  );
}

function Profile({ email, verified, displayName, timezone, role }: { email: string; verified: boolean; displayName: string; timezone: string; role: string }) {
  const [name, setName] = useState(displayName);
  const [tz, setTz] = useState(timezone);
  const zones = useMemo(() => { try { return Intl.supportedValuesOf('timeZone'); } catch { return ['UTC']; } }, []);
  const save = useAction(updateProfileAction);
  return (
    <Card className="animate-fade-up">
      <CardHeader title="Profile" />
      <CardBody>
        <form className="grid max-w-2xl gap-4 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); save.run({ displayName: name, timezone: tz }); }}>
          <Field label="Your name" htmlFor="p-name"><Input id="p-name" value={name} maxLength={80} onChange={(e) => setName(e.target.value)} required /></Field>
          <Field label="Time zone" htmlFor="p-tz"><Select id="p-tz" value={tz} onChange={(e) => setTz(e.target.value)}>{(zones.includes(tz) ? zones : [tz, ...zones]).map((z) => <option key={z} value={z}>{z.replace(/_/g, ' ')}</option>)}</Select></Field>
          <Field label="E-mail" htmlFor="p-email" hint="Your sign-in address."><div className="flex items-center gap-2"><Input id="p-email" value={email} readOnly disabled />{verified && <Badge tone="success">Verified</Badge>}</div></Field>
          <Field label="Role"><div className="flex h-10 items-center"><Badge tone="info">{role === 'admin' ? 'Family administrator' : 'Parent'}</Badge></div></Field>
          <div className="sm:col-span-2"><Button type="submit" loading={save.pending} disabled={name === displayName && tz === timezone}>Save profile</Button></div>
        </form>
      </CardBody>
    </Card>
  );
}

function Security({ sessions }: { sessions: SessionRow[] }) {
  const router = useRouter();
  const [f, setF] = useState({ current: '', password: '', confirm: '' });
  const [fields, setFields] = useState<Record<string, string>>({});
  const change = useAction(changePasswordAction, { silent: false, refresh: false, onSuccess: () => { setF({ current: '', password: '', confirm: '' }); setFields({}); router.refresh(); }, onError: (_e, fl) => setFields(fl ?? {}) });
  const revoke = useAction(revokeSessionAction);
  const out = useAction(signOutAction, { refresh: true, onSuccess: (d) => { if (d && 'redirect' in d && d.redirect) router.replace(d.redirect); } });
  return (
    <div className="space-y-6">
      <Card className="animate-fade-up">
        <CardHeader title="Change password" description="You’ll be signed out of your other devices." />
        <CardBody>
          <form className="max-w-md space-y-4" onSubmit={(e) => { e.preventDefault(); setFields({}); change.run(f); }}>
            <Field label="Current password" htmlFor="cp-cur" error={fields.current}><PasswordInput id="cp-cur" value={f.current} onChange={(v) => setF({ ...f, current: v })} autoComplete="current-password" invalid={!!fields.current} /></Field>
            <Field label="New password" htmlFor="cp-new" hint="At least 12 characters with upper-case, lower-case and a number." error={fields.password}><PasswordInput id="cp-new" value={f.password} onChange={(v) => setF({ ...f, password: v })} autoComplete="new-password" showMeter invalid={!!fields.password} /></Field>
            <Field label="Confirm new password" htmlFor="cp-conf" error={fields.confirm}><PasswordInput id="cp-conf" value={f.confirm} onChange={(v) => setF({ ...f, confirm: v })} autoComplete="new-password" invalid={!!fields.confirm} /></Field>
            <Button type="submit" loading={change.pending}>Update password</Button>
          </form>
        </CardBody>
      </Card>

      <Card className="animate-fade-up">
        <CardHeader title="Active sessions" description="Browsers and devices currently signed in to your account."
          action={<div className="flex flex-wrap gap-2"><Button size="sm" variant="outline" loading={out.pending} disabled={sessions.length <= 1} onClick={() => out.run('others')}>Sign out other devices</Button><Button size="sm" variant="outline" onClick={() => out.run('global')}><LogOut className="h-4 w-4" />Sign out everywhere</Button></div>} />
        {sessions.length === 0 ? <p className="p-5 text-sm text-muted">No sessions to show.</p> : (
          <ul className="divide-y divide-border/60">
            {sessions.map((s) => (
              <li key={s.id} className="flex flex-wrap items-center gap-4 px-5 py-4">
                <span className="inline-flex h-10 w-10 items-center justify-center rounded-xl bg-surface-2 text-muted"><Laptop className="h-5 w-5" /></span>
                <div className="min-w-0 flex-1"><p className="font-medium">{describeUserAgent(s.user_agent)} {s.is_current && <Badge tone="success" className="ml-1">This device</Badge>}</p><p className="text-xs text-muted">{s.ip ? `${s.ip} · ` : ''}Last active <LocalTime iso={s.updated_at ?? s.created_at} mode="relative" /></p></div>
                {!s.is_current && <Button variant="ghost" size="sm" className="text-danger" loading={revoke.pending} onClick={() => revoke.run(s.id)}>Sign out</Button>}
              </li>
            ))}
          </ul>
        )}
        <p className="border-t border-border/60 px-5 py-3 text-xs text-muted">A signed-out device is blocked from refreshing its session immediately; a short-lived access token it already holds can remain valid for up to an hour.</p>
      </Card>
    </div>
  );
}

function DataPanel({ email, role }: { email: string; role: string }) {
  const router = useRouter();
  const [open, setOpen] = useState(false);
  const [typed, setTyped] = useState('');
  const exp = useAction(exportFamilyDataAction, { refresh: false, success: 'Export ready.', onSuccess: (d) => {
    if (!d) return;
    const url = URL.createObjectURL(new Blob([d.json], { type: 'application/json' }));
    const a = document.createElement('a'); a.href = url; a.download = d.filename; a.click(); URL.revokeObjectURL(url);
  } });
  const del = useAction(deleteAccountAction, { refresh: false, onSuccess: (d) => d && router.replace(d.redirect) });
  return (
    <div className="space-y-6">
      <Card className="animate-fade-up">
        <CardHeader title="Export your data" description="Download everything you can see in this family as a JSON file." />
        <CardBody><Button variant="outline" loading={exp.pending} onClick={() => exp.run()}><Download className="h-4 w-4" />Download export</Button></CardBody>
      </Card>
      <Card className="border-danger/30 animate-fade-up">
        <CardHeader title="Delete account" />
        <CardBody className="space-y-4">
          <Alert tone="warning" title="What happens">
            {role === 'admin'
              ? 'If you are the only adult in the family, deleting your account deletes the whole family: all children, devices, rules and history. If other guardians exist, promote another administrator first.'
              : 'You leave the family and your login is deleted. The family and its children are not affected.'}
          </Alert>
          <Button variant="danger" onClick={() => { setTyped(''); setOpen(true); }}><Trash2 className="h-4 w-4" />Delete my account</Button>
        </CardBody>
      </Card>
      <ConfirmDialog open={open} onClose={() => setOpen(false)} danger title="Delete your account?" description="This is permanent and cannot be undone." confirmLabel="Delete my account" loading={del.pending} disabled={typed.trim().toLowerCase() !== email.toLowerCase()} onConfirm={() => del.run(typed)}>
        <Field label={`Type your e-mail (${email}) to confirm`} htmlFor="da-email"><Input id="da-email" type="email" value={typed} onChange={(e) => setTyped(e.target.value)} autoComplete="off" /></Field>
      </ConfirmDialog>
    </div>
  );
}
