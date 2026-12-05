'use client';
import { Check, Copy, LogOut, MailPlus, Trash2, UserMinus } from 'lucide-react';
import { useRouter } from 'next/navigation';
import { useMemo, useState } from 'react';
import { createInviteAction, deleteFamilyAction, leaveFamilyAction, removeMemberAction, revokeInviteAction, setMemberRoleAction, updateFamilyAction } from '@/actions/family';
import { LocalTime } from '@/components/local-time';
import { Alert, Avatar, Badge, Button, Card, CardBody, CardHeader, ConfirmDialog, EmptyState, Field, Input, Select, Table, Td, Th, Tr } from '@/components/ui';
import { useAction } from '@/lib/use-action';

export interface MemberView { userId: string; name: string; role: 'admin' | 'parent'; since: string; isMe: boolean }
export interface InviteView { id: string; email: string; role: 'admin' | 'parent'; expires: string }
export interface AuditView { id: number; action: string; actor: string; at: string; detail: string }

export function FamilyManager({ family, members, invites, audit, isAdmin, adultLimit }: {
  family: { name: string; timezone: string }; members: MemberView[]; invites: InviteView[]; audit: AuditView[]; isAdmin: boolean; adultLimit: { used: number; max: number | null };
}) {
  return (
    <div className="space-y-6">
      <FamilySettings family={family} isAdmin={isAdmin} />
      <Members members={members} isAdmin={isAdmin} />
      {isAdmin && <Invites invites={invites} adultLimit={adultLimit} />}
      {isAdmin && <Activity audit={audit} />}
      <DangerZone familyName={family.name} isAdmin={isAdmin} />
    </div>
  );
}

function FamilySettings({ family, isAdmin }: { family: { name: string; timezone: string }; isAdmin: boolean }) {
  const [name, setName] = useState(family.name);
  const [tz, setTz] = useState(family.timezone);
  const zones = useMemo(() => { try { return Intl.supportedValuesOf('timeZone'); } catch { return ['UTC']; } }, []);
  const save = useAction(updateFamilyAction);
  const dirty = name !== family.name || tz !== family.timezone;
  return (
    <Card className="animate-fade-up">
      <CardHeader title="Family settings" description={isAdmin ? 'Shown to every guardian in the family.' : 'Only the administrator can change these.'} />
      <CardBody>
        <form className="grid gap-4 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); save.run({ name, timezone: tz }); }}>
          <Field label="Family name" htmlFor="f-name"><Input id="f-name" value={name} maxLength={80} disabled={!isAdmin} onChange={(e) => setName(e.target.value)} required /></Field>
          <Field label="Time zone" htmlFor="f-tz" hint="Used for “today”, schedules and daily limits."><Select id="f-tz" value={tz} disabled={!isAdmin} onChange={(e) => setTz(e.target.value)}>{(zones.includes(tz) ? zones : [tz, ...zones]).map((z) => <option key={z} value={z}>{z.replace(/_/g, ' ')}</option>)}</Select></Field>
          {isAdmin && <div className="sm:col-span-2"><Button type="submit" loading={save.pending} disabled={!dirty}>Save settings</Button></div>}
        </form>
      </CardBody>
    </Card>
  );
}

function Members({ members, isAdmin }: { members: MemberView[]; isAdmin: boolean }) {
  const router = useRouter();
  const [removing, setRemoving] = useState<MemberView | null>(null);
  const [leaving, setLeaving] = useState(false);
  const role = useAction(setMemberRoleAction);
  const remove = useAction(removeMemberAction, { onSuccess: () => setRemoving(null) });
  const leave = useAction(leaveFamilyAction, { refresh: false, onSuccess: (d) => d && router.replace(d.redirect) });
  return (
    <Card className="animate-fade-up">
      <CardHeader title="Parents & guardians" description="Everyone here has a verified account and can see this family’s children." />
      <Table>
        <thead><tr><Th>Member</Th><Th>Role</Th><Th>Joined</Th><Th className="text-right"><span className="sr-only">Actions</span></Th></tr></thead>
        <tbody>
          {members.map((m) => (
            <Tr key={m.userId}>
              <Td><div className="flex items-center gap-3"><Avatar name={m.name} size={36} /><span className="font-medium">{m.name}{m.isMe && <Badge className="ml-2" tone="primary">You</Badge>}</span></div></Td>
              <Td>{isAdmin && !m.isMe ? (
                <Select aria-label={`Role for ${m.name}`} className="h-9 w-[190px]" value={m.role} disabled={role.pending} onChange={(e) => role.run(m.userId, e.target.value as 'admin' | 'parent')}><option value="parent">Parent</option><option value="admin">Family administrator</option></Select>
              ) : <Badge tone={m.role === 'admin' ? 'info' : 'neutral'}>{m.role === 'admin' ? 'Family administrator' : 'Parent'}</Badge>}</Td>
              <Td className="text-muted">{m.since}</Td>
              <Td className="text-right">
                {isAdmin && !m.isMe && <Button variant="ghost" size="sm" className="text-danger" onClick={() => setRemoving(m)}><UserMinus className="h-4 w-4" />Remove</Button>}
                {m.isMe && <Button variant="ghost" size="sm" onClick={() => setLeaving(true)}><LogOut className="h-4 w-4" />Leave</Button>}
              </Td>
            </Tr>
          ))}
        </tbody>
      </Table>
      <ConfirmDialog open={!!removing} onClose={() => setRemoving(null)} danger title={`Remove ${removing?.name}?`} description="They lose access to this family immediately. Their account is not deleted." confirmLabel="Remove" loading={remove.pending} onConfirm={() => removing && remove.run(removing.userId)} />
      <ConfirmDialog open={leaving} onClose={() => setLeaving(false)} danger title="Leave this family?" description="You will no longer see its children or data. If you are the only administrator, promote someone else first." confirmLabel="Leave family" loading={leave.pending} onConfirm={() => leave.run()} />
    </Card>
  );
}

function Invites({ invites, adultLimit }: { invites: InviteView[]; adultLimit: { used: number; max: number | null } }) {
  const [email, setEmail] = useState('');
  const [role, setRole] = useState<'parent' | 'admin'>('parent');
  const [created, setCreated] = useState<{ link: string; email: string } | null>(null);
  const [copied, setCopied] = useState(false);
  const create = useAction(createInviteAction, { onSuccess: (d) => { if (d) { setCreated({ link: d.link, email: d.email }); setEmail(''); } } });
  const revoke = useAction(revokeInviteAction);
  async function copy() { if (!created) return; try { await navigator.clipboard.writeText(created.link); setCopied(true); setTimeout(() => setCopied(false), 2000); } catch { /* clipboard unavailable */ } }
  return (
    <Card className="animate-fade-up">
      <CardHeader title="Invite a parent or guardian" description={adultLimit.max !== null ? `${adultLimit.used} of ${adultLimit.max} guardian seats used.` : undefined} />
      <CardBody className="space-y-4">
        <form className="flex flex-col gap-3 sm:flex-row sm:items-end" onSubmit={(e) => { e.preventDefault(); setCreated(null); create.run({ email, role }); }}>
          <div className="flex-1"><Field label="E-mail address" htmlFor="inv-email"><Input id="inv-email" type="email" inputMode="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="partner@example.com" required /></Field></div>
          <div className="sm:w-52"><Field label="Role" htmlFor="inv-role"><Select id="inv-role" value={role} onChange={(e) => setRole(e.target.value as 'parent' | 'admin')}><option value="parent">Parent</option><option value="admin">Family administrator</option></Select></Field></div>
          <Button type="submit" loading={create.pending}><MailPlus className="h-4 w-4" />Create invitation</Button>
        </form>
        {created && (
          <Alert tone="success" title={`Invitation ready for ${created.email}`}>
            <p className="mb-2">E-mail delivery is not automated yet — copy this link and send it to them yourself. It only works after they verify <strong>{created.email}</strong>, is single-use, and expires in 7 days.</p>
            <div className="flex items-center gap-2"><Input readOnly value={created.link} aria-label="Invitation link" onFocus={(e) => e.currentTarget.select()} className="h-9 font-mono text-xs" /><Button size="sm" variant="outline" onClick={copy}>{copied ? <Check className="h-4 w-4" /> : <Copy className="h-4 w-4" />}{copied ? 'Copied' : 'Copy'}</Button></div>
          </Alert>
        )}
      </CardBody>
      {invites.length > 0 && (
        <Table>
          <thead><tr><Th>Pending invitations</Th><Th>Role</Th><Th>Expires</Th><Th className="text-right"><span className="sr-only">Revoke</span></Th></tr></thead>
          <tbody>{invites.map((i) => (
            <Tr key={i.id}><Td className="font-medium">{i.email}</Td><Td><Badge>{i.role === 'admin' ? 'Administrator' : 'Parent'}</Badge></Td><Td className="text-muted">{i.expires}</Td>
              <Td className="text-right"><Button variant="ghost" size="sm" className="text-danger" loading={revoke.pending} onClick={() => revoke.run(i.id)}>Revoke</Button></Td></Tr>
          ))}</tbody>
        </Table>
      )}
    </Card>
  );
}

function Activity({ audit }: { audit: AuditView[] }) {
  return (
    <Card className="animate-fade-up">
      <CardHeader title="Recent activity" description="Security-relevant changes to this family (administrator only)." />
      {audit.length === 0 ? <EmptyState icon={Trash2} title="No activity yet" /> : (
        <ul className="divide-y divide-border/60">{audit.map((a) => (
          <li key={a.id} className="flex flex-wrap items-baseline justify-between gap-2 px-5 py-3 text-sm"><span><span className="font-medium">{a.actor}</span> <span className="text-muted">{a.action}{a.detail ? ` · ${a.detail}` : ''}</span></span><span className="text-xs text-muted"><LocalTime iso={a.at} /></span></li>
        ))}</ul>
      )}
    </Card>
  );
}

function DangerZone({ familyName, isAdmin }: { familyName: string; isAdmin: boolean }) {
  const router = useRouter();
  const [open, setOpen] = useState(false);
  const [typed, setTyped] = useState('');
  const del = useAction(deleteFamilyAction, { refresh: false, onSuccess: (d) => d && router.replace(d.redirect) });
  if (!isAdmin) return null;
  return (
    <Card className="border-danger/30 animate-fade-up">
      <CardHeader title="Danger zone" />
      <CardBody className="flex flex-wrap items-center justify-between gap-4">
        <div><p className="text-sm font-medium">Delete this family</p><p className="text-sm text-muted">Permanently deletes all children, devices, rules, schedules, locations and history. Other guardians keep their accounts but lose access.</p></div>
        <Button variant="danger" onClick={() => { setTyped(''); setOpen(true); }}><Trash2 className="h-4 w-4" />Delete family</Button>
      </CardBody>
      <ConfirmDialog open={open} onClose={() => setOpen(false)} danger title="Delete this family?" description="This cannot be undone. Every linked child device is signed out and unlinked." confirmLabel="Delete family forever" loading={del.pending} disabled={typed.trim().toLowerCase() !== familyName.toLowerCase()} onConfirm={() => del.run(typed)}>
        <Field label={`Type “${familyName}” to confirm`} htmlFor="df-name"><Input id="df-name" value={typed} onChange={(e) => setTyped(e.target.value)} autoComplete="off" /></Field>
      </ConfirmDialog>
    </Card>
  );
}
