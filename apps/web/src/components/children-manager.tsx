'use client';
import { Battery, Clock, Lock, Pencil, Plus, QrCode, RefreshCw, Smartphone, Tablet, Trash2, Unlock, Unplug, MapPin } from 'lucide-react';
import { useRouter } from 'next/navigation';
import { useEffect, useState } from 'react';
import { addChildAction, approveDevicePairingAction, cancelPairingRequestAction, createPairingCodeAction, deleteChildAction, renameDeviceAction, revokeDeviceAction, sendDeviceCommandAction, setLocationSharingAction, updateChildAction } from '@/actions/children';
import { Alert, Avatar, Badge, Button, Card, CardBody, ConfirmDialog, Dialog, EmptyState, Field, Input, Switch, Table, Td, Th, Tr } from '@/components/ui';
import { useAction } from '@/lib/use-action';
import { cn, formatDuration } from '@/lib/utils';
import { pairingSecondsLeft, type InventoryState } from '@gf/shared/device-connection';
import type { Child } from '@/lib/types';

export interface DeviceView {
  id: string; child_id: string; name: string; platform: 'android' | 'ios'; model: string | null; os_version: string | null;
  app_version: string | null; battery_level: number | null; lastSeen: string; online: boolean; pendingCommand: 'lock' | 'unlock' | null;
  /** 'pending' = the device has entered a code and must still confirm on its own screen. */
  status: 'pending' | 'active'; approved: boolean; pendingExpiresAt: string | null; inventory: InventoryState | null;
}
interface PairTarget { child: ChildView; replaces: DeviceView | null }
export interface ChildView extends Child { age: number | null; todaySeconds: number }

const COLORS = ['#14b8a6', '#22d3ee', '#3b82f6', '#8b5cf6', '#ec4899', '#f59e0b', '#10b981', '#64748b'];

export function ChildrenManager({ children, devices, isAdmin, childLimit }: { children: ChildView[]; devices: DeviceView[]; isAdmin: boolean; childLimit: { used: number; max: number | null } }) {
  const [editing, setEditing] = useState<ChildView | 'new' | null>(null);
  const [pairing, setPairing] = useState<PairTarget | null>(null);
  const router = useRouter();
  const waiting = devices.some((d) => d.status === 'pending');
  // While a request is waiting, or the code dialog is open, re-read the list so the parent sees the request appear and finish without reloading.
  useEffect(() => {
    if (!waiting && !pairing) return;
    const t = setInterval(() => router.refresh(), 4000);
    return () => clearInterval(t);
  }, [waiting, pairing, router]);
  const [deleting, setDeleting] = useState<ChildView | null>(null);
  const atLimit = childLimit.max !== null && childLimit.used >= childLimit.max;

  return (
    <>
      <div className="mb-6 flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-muted">{childLimit.used}{childLimit.max !== null ? ` of ${childLimit.max}` : ''} child profile{childLimit.used === 1 ? '' : 's'} on your plan</p>
        <Button onClick={() => setEditing('new')} disabled={atLimit}><Plus className="h-4 w-4" />Add child</Button>
      </div>
      {atLimit && <div className="mb-6"><Alert tone="warning" title="Child limit reached">Your current plan includes {childLimit.max} child profile{childLimit.max === 1 ? '' : 's'}. Upgrade in Subscription to add more.</Alert></div>}

      {children.length === 0 ? (
        <Card><EmptyState icon={Smartphone} title="No children yet" description="Create a profile for each child, then link their device with a one-time pairing code." action={<Button onClick={() => setEditing('new')}><Plus className="h-4 w-4" />Add your first child</Button>} /></Card>
      ) : (
        <div className="space-y-6">
          {children.map((c) => <ChildCard key={c.id} child={c} devices={devices.filter((d) => d.child_id === c.id)} isAdmin={isAdmin} onEdit={() => setEditing(c)} onPair={(replaces) => setPairing({ child: c, replaces: replaces ?? null })} onDelete={() => setDeleting(c)} />)}
        </div>
      )}

      <ChildFormDialog value={editing} onClose={() => setEditing(null)} />
      <PairDialog target={pairing} pending={pairing ? devices.filter((d) => d.child_id === pairing.child.id && d.status === 'pending') : []} onClose={() => setPairing(null)} />
      <DeleteChildDialog child={deleting} onClose={() => setDeleting(null)} />
    </>
  );
}

function ChildCard({ child, devices, isAdmin, onEdit, onPair, onDelete }: { child: ChildView; devices: DeviceView[]; isAdmin: boolean; onEdit: () => void; onPair: (replaces?: DeviceView) => void; onDelete: () => void }) {
  const share = useAction(setLocationSharingAction, { success: undefined });
  return (
    <Card className="overflow-hidden animate-fade-up">
      <div className="flex flex-wrap items-center gap-4 border-b border-border/70 p-5">
        <Avatar name={child.name} color={child.color} size={52} />
        <div className="min-w-0 flex-1">
          <h2 className="truncate text-lg font-semibold tracking-tight">{child.name}</h2>
          <p className="text-sm text-muted">
            {child.age !== null ? `${child.age} years old · ` : ''}Today {formatDuration(child.todaySeconds)}
            {child.daily_limit_minutes !== null ? ` of ${formatDuration(child.daily_limit_minutes * 60)}` : ' · no daily limit'}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Button variant="outline" size="sm" onClick={onEdit}><Pencil className="h-3.5 w-3.5" />Edit</Button>
          {isAdmin && <Button variant="ghost" size="sm" onClick={onDelete} className="text-danger hover:text-danger"><Trash2 className="h-3.5 w-3.5" />Delete</Button>}
        </div>
      </div>
      <CardBody className="flex flex-wrap items-center justify-between gap-4 border-b border-border/70 bg-surface-2/40 py-3.5">
        <div className="flex items-center gap-3">
          <MapPin className="h-4 w-4 text-primary" />
          <div><p className="text-sm font-medium">Location sharing</p><p className="text-xs text-muted">{child.location_sharing_enabled ? 'On — linked devices may report their location.' : 'Off — no location is collected.'}</p></div>
        </div>
        <Switch label={`Location sharing for ${child.name}`} checked={child.location_sharing_enabled} disabled={share.pending} onCheckedChange={(v) => share.run(child.id, v)} />
      </CardBody>
      <div>
        <div className="flex items-center justify-between px-5 pb-1 pt-4"><h3 className="text-sm font-semibold">Devices <span className="font-normal text-muted">({devices.filter((d) => d.status === 'active').length})</span></h3><Button size="sm" onClick={() => onPair()}><QrCode className="h-3.5 w-3.5" />Link a device</Button></div>
        {devices.filter((d) => d.status === 'pending').map((d) => <PendingRequest key={d.id} device={d} childName={child.name} />)}
        {devices.filter((d) => d.status === 'active').length === 0 ? (
          <p className="px-5 pb-5 pt-2 text-sm text-muted">No devices linked yet. Generate a pairing code and enter it in the Guardian Flow child app on {child.name}’s phone or tablet.</p>
        ) : (
          <Table>
            <thead><tr><Th>Device</Th><Th>Status</Th><Th>Battery</Th><Th>Last seen</Th><Th className="text-right">Actions</Th></tr></thead>
            <tbody>{devices.filter((d) => d.status === 'active').map((d) => <DeviceRow key={d.id} device={d} onReconnect={() => onPair(d)} />)}</tbody>
          </Table>
        )}
      </div>
    </Card>
  );
}

function DeviceRow({ device, onReconnect }: { device: DeviceView; onReconnect: () => void }) {
  const [rename, setRename] = useState(false);
  const [name, setName] = useState(device.name);
  const [unlink, setUnlink] = useState(false);
  const renameA = useAction(renameDeviceAction, { onSuccess: () => setRename(false) });
  const cmd = useAction(sendDeviceCommandAction);
  const revoke = useAction(revokeDeviceAction, { onSuccess: () => setUnlink(false) });
  const Icon = device.model && /tab|ipad/i.test(device.model) ? Tablet : Smartphone;
  return (
    <Tr>
      <Td>
        <div className="flex items-center gap-3">
          <span className="inline-flex h-9 w-9 items-center justify-center rounded-xl bg-surface-2 text-muted"><Icon className="h-[18px] w-[18px]" /></span>
          <div className="min-w-0"><p className="truncate font-medium">{device.name}</p><p className="truncate text-xs text-muted">{device.platform === 'ios' ? 'iOS' : 'Android'}{device.os_version ? ` ${device.os_version}` : ''}{device.model ? ` · ${device.model}` : ''}</p></div>
        </div>
      </Td>
      <Td><div className="flex flex-wrap gap-1.5"><Badge tone={device.online ? 'success' : 'neutral'}><span className={cn('h-1.5 w-1.5 rounded-full', device.online ? 'bg-success' : 'bg-muted')} />{device.online ? 'Online' : 'Offline'}</Badge>{device.inventory === 'pending' && <Badge tone="info">Reading installed apps…</Badge>}{device.inventory === 'overdue' && <Badge tone="warning" title="The phone has not sent its list of installed apps. Until it does, apps already on the phone are treated as new.">App list missing</Badge>}{device.pendingCommand && <Badge tone="warning">{device.pendingCommand === 'lock' ? 'Lock' : 'Unlock'} pending</Badge>}</div></Td>
      <Td>{device.battery_level !== null ? <span className="inline-flex items-center gap-1.5 text-sm tabular-nums"><Battery className="h-4 w-4 text-muted" />{device.battery_level}%</span> : <span className="text-muted">—</span>}</Td>
      <Td className="whitespace-nowrap text-muted">{device.lastSeen}</Td>
      <Td>
        <div className="flex justify-end gap-1">
          <Button variant="ghost" size="icon" aria-label={`Lock ${device.name}`} title="Lock device" loading={cmd.pending} onClick={() => cmd.run(device.id, 'lock')}><Lock className="h-4 w-4" /></Button>
          <Button variant="ghost" size="icon" aria-label={`Unlock ${device.name}`} title="Unlock device" onClick={() => cmd.run(device.id, 'unlock')}><Unlock className="h-4 w-4" /></Button>
          <Button variant="ghost" size="icon" aria-label={`Reconnect ${device.name}`} title="Reconnect (phone was reset or the app was reinstalled)" onClick={onReconnect}><RefreshCw className="h-4 w-4" /></Button>
          <Button variant="ghost" size="icon" aria-label={`Rename ${device.name}`} title="Rename" onClick={() => setRename(true)}><Pencil className="h-4 w-4" /></Button>
          <Button variant="ghost" size="icon" aria-label={`Unlink ${device.name}`} title="Unlink device" className="text-danger" onClick={() => setUnlink(true)}><Unplug className="h-4 w-4" /></Button>
        </div>
        <Dialog open={rename} onClose={() => setRename(false)} title="Rename device">
          <form onSubmit={(e) => { e.preventDefault(); renameA.run(device.id, name); }} className="space-y-4">
            <Field label="Device name" htmlFor={`dn-${device.id}`}><Input id={`dn-${device.id}`} value={name} maxLength={60} onChange={(e) => setName(e.target.value)} required /></Field>
            <div className="flex justify-end gap-2"><Button variant="outline" onClick={() => setRename(false)}>Cancel</Button><Button type="submit" loading={renameA.pending}>Save</Button></div>
          </form>
        </Dialog>
        <ConfirmDialog open={unlink} onClose={() => setUnlink(false)} danger title={`Unlink ${device.name}?`} description="The device loses access to this family immediately and stops reporting. Existing history is kept. To use it again, link it with a new code." confirmLabel="Unlink device" loading={revoke.pending} onConfirm={() => revoke.run(device.id)} />
      </Td>
    </Tr>
  );
}

function ChildFormDialog({ value, onClose }: { value: ChildView | 'new' | null; onClose: () => void }) {
  const isNew = value === 'new';
  const child = value && value !== 'new' ? value : null;
  const [f, setF] = useState({ name: '', birthDate: '', color: COLORS[0]!, limit: '' });
  useEffect(() => {
    if (value) setF({ name: child?.name ?? '', birthDate: child?.birth_date ?? '', color: child?.color ?? COLORS[0]!, limit: child?.daily_limit_minutes != null ? String(child.daily_limit_minutes) : '' });
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const add = useAction(addChildAction, { onSuccess: onClose });
  const upd = useAction(updateChildAction, { onSuccess: onClose });
  const pending = add.pending || upd.pending;
  const limitNum = f.limit.trim() === '' ? null : Number(f.limit);
  return (
    <Dialog open={!!value} onClose={onClose} title={isNew ? 'Add a child' : `Edit ${child?.name}`} description="A profile holds this child’s devices, rules and history.">
      <form className="space-y-4" onSubmit={(e) => {
        e.preventDefault();
        const input = { name: f.name, birthDate: f.birthDate || null, color: f.color, dailyLimitMinutes: limitNum !== null && Number.isFinite(limitNum) ? Math.round(limitNum) : null };
        if (isNew) add.run(input); else if (child) upd.run(child.id, input);
      }}>
        <Field label="Name" htmlFor="c-name"><Input id="c-name" value={f.name} maxLength={60} onChange={(e) => setF({ ...f, name: e.target.value })} required autoFocus /></Field>
        <Field label="Date of birth" htmlFor="c-dob" hint="Optional."><Input id="c-dob" type="date" max={new Date().toISOString().slice(0, 10)} value={f.birthDate} onChange={(e) => setF({ ...f, birthDate: e.target.value })} /></Field>
        <Field label="Daily screen-time limit (minutes)" htmlFor="c-limit" hint="Leave empty for no overall limit."><Input id="c-limit" type="number" inputMode="numeric" min={0} max={1440} value={f.limit} onChange={(e) => setF({ ...f, limit: e.target.value })} /></Field>
        <Field label="Colour">
          <div className="flex flex-wrap gap-2" role="radiogroup" aria-label="Colour">
            {COLORS.map((c) => <button type="button" key={c} role="radio" aria-checked={f.color === c} aria-label={c} onClick={() => setF({ ...f, color: c })} className={cn('h-8 w-8 rounded-full transition-transform hover:scale-110', f.color === c && 'ring-2 ring-fg ring-offset-2 ring-offset-surface')} style={{ background: c }} />)}
          </div>
        </Field>
        <div className="flex justify-end gap-2 pt-2"><Button variant="outline" onClick={onClose}>Cancel</Button><Button type="submit" loading={pending}>{isNew ? 'Add child' : 'Save changes'}</Button></div>
      </form>
    </Dialog>
  );
}

function DeleteChildDialog({ child, onClose }: { child: ChildView | null; onClose: () => void }) {
  const [typed, setTyped] = useState('');
  useEffect(() => setTyped(''), [child]);
  const del = useAction(deleteChildAction, { onSuccess: onClose });
  return (
    <ConfirmDialog open={!!child} onClose={onClose} danger title={`Delete ${child?.name}?`} description="This permanently deletes the profile, every linked device, rules, schedules, history and locations. It cannot be undone."
      confirmLabel="Delete permanently" loading={del.pending} disabled={typed.trim().toLowerCase() !== child?.name.toLowerCase()} onConfirm={() => child && del.run(child.id, typed)}>
      <Field label={`Type “${child?.name}” to confirm`} htmlFor="del-name"><Input id="del-name" value={typed} onChange={(e) => setTyped(e.target.value)} autoComplete="off" /></Field>
    </ConfirmDialog>
  );
}

function Countdown({ expiresAt }: { expiresAt: string | null }) {
  const [left, setLeft] = useState(() => pairingSecondsLeft(expiresAt));
  useEffect(() => {
    const tick = () => setLeft(pairingSecondsLeft(expiresAt));
    tick(); const t = setInterval(tick, 1000); return () => clearInterval(t);
  }, [expiresAt]);
  return <span className={cn('tabular-nums', left === 0 && 'text-danger')}>{left === 0 ? 'expired' : `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')} left`}</span>;
}

/** The parent types the 6-digit PIN shown on the phone to approve it. Nothing joins until a parent approves AND the phone confirms. */
function ApproveBox({ device }: { device: DeviceView }) {
  const [pin, setPin] = useState('');
  const approve = useAction(approveDevicePairingAction, { onSuccess: () => setPin('') });
  const valid = /^\d{6}$/.test(pin);
  if (device.approved) return <p className="mt-3 text-sm font-medium text-success">Approved. Ask whoever holds the phone to tap <strong>Confirm</strong> on its screen.</p>;
  return (
    <form className="mt-3 flex flex-wrap items-end gap-2" onSubmit={(e) => { e.preventDefault(); if (valid) approve.run(device.id, pin); }}>
      <Field label="PIN shown on the phone">
        <Input inputMode="numeric" autoComplete="off" maxLength={6} value={pin} onChange={(e) => setPin(e.target.value.replace(/\D/g, ''))} placeholder="6 digits" aria-label="6-digit PIN shown on the phone" />
      </Field>
      <Button type="submit" size="sm" disabled={!valid} loading={approve.pending}>Approve phone</Button>
    </form>
  );
}

/** A phone has used a code and is waiting for a parent. The parent checks it is the right phone, types the PIN, and can cancel. */
function PendingRequest({ device, childName }: { device: DeviceView; childName: string }) {
  const cancel = useAction(cancelPairingRequestAction);
  return (
    <div className="mx-5 mb-4 mt-2 rounded-2xl border border-warning/40 bg-warning/8 p-4" role="status">
      <p className="flex items-center gap-2 text-sm font-semibold"><Clock className="h-4 w-4 text-warning" />{device.approved ? 'Approved: waiting for the phone to confirm' : 'A phone wants to join: your approval is needed'}</p>
      <p className="mt-1 text-sm text-muted">“{device.name}”{device.model ? ` (${device.model})` : ''} asked to link to {childName}. Only approve it if you are holding that phone and it is the right one. <Countdown expiresAt={device.pendingExpiresAt} /></p>
      <ApproveBox device={device} />
      <div className="mt-3 flex justify-end"><Button variant="outline" size="sm" loading={cancel.pending} onClick={() => cancel.run(device.id)}>Cancel request</Button></div>
    </div>
  );
}

function PairDialog({ target, pending, onClose }: { target: PairTarget | null; pending: DeviceView[]; onClose: () => void }) {
  const child = target?.child ?? null;
  const replaces = target?.replaces ?? null;
  const [code, setCode] = useState<{ code: string; expiresAt: string } | null>(null);
  const [left, setLeft] = useState(0);
  const gen = useAction(createPairingCodeAction, { silent: true, refresh: false, onSuccess: (d) => d && setCode(d) });
  useEffect(() => { setCode(null); if (child) gen.run(child.id, replaces?.id); }, [target]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    if (!code) return;
    const tick = () => setLeft(pairingSecondsLeft(code.expiresAt));
    tick(); const t = setInterval(tick, 1000); return () => clearInterval(t);
  }, [code]);
  const shown = code ? `${code.code.slice(0, 5)}-${code.code.slice(5)}` : '';
  const request = pending[0] ?? null;
  return (
    <Dialog open={!!child} onClose={onClose} title={replaces ? `Reconnect ${replaces.name}` : `Link a device to ${child?.name}`}
      description={request ? 'A phone has used the code. Approve it here, then finish on the phone.' : 'Enter this one-time code in the Guardian Flow child app on the device.'}>
      <div className="space-y-4 text-center">
        {request ? (
          <>
            <div className="rounded-2xl border border-warning/40 bg-warning/8 px-4 py-6 text-left">
              <p className="text-sm text-muted">“{request.name}”{request.model ? ` (${request.model})` : ''} is asking to link. Check it is the right phone, then type the 6-digit PIN it shows. <Countdown expiresAt={request.pendingExpiresAt} /></p>
              <ApproveBox device={request} />
            </div>
            <p className="text-left text-sm text-muted">If you do not recognise the phone, cancel the request.</p>
          </>
        ) : (
          <>
            <div className="rounded-2xl border border-dashed border-primary/40 bg-gradient-to-br from-primary/8 to-accent/8 px-4 py-7">
              {code ? <p className="select-all font-mono text-[34px] font-semibold tracking-[0.18em] tabular-nums sm:text-4xl" aria-live="polite">{shown}</p> : <p className="text-muted">Generating…</p>}
              {code && <p className={cn('mt-2 text-sm', left === 0 ? 'text-danger' : 'text-muted')}>{left === 0 ? 'Expired — generate a new code.' : `Expires in ${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`}</p>}
            </div>
            <ul className="space-y-1 text-left text-sm text-muted">
              <li>• The code works once and expires after 15 minutes.</li>
              <li>• After the code is entered, the phone shows a 6-digit PIN. You type it here to approve; then the person holding the phone taps Confirm. Nothing is linked until both happen.</li>
              <li>• Generating a new code cancels any earlier unused one.</li>
              {replaces && <li>• This replaces “{replaces.name}” once the new device is confirmed.</li>}
            </ul>
            <Alert tone="info" title="The child app is required">Linking happens inside the Guardian Flow child app on the device. That app is not available yet, so a code cannot be used today.</Alert>
          </>
        )}
        <div className="flex justify-end gap-2">
          {request ? <CancelInDialog id={request.id} /> : <Button variant="outline" loading={gen.pending} onClick={() => child && gen.run(child.id, replaces?.id)}>New code</Button>}
          <Button onClick={onClose}>Done</Button>
        </div>
      </div>
    </Dialog>
  );
}

function CancelInDialog({ id }: { id: string }) {
  const cancel = useAction(cancelPairingRequestAction);
  return <Button variant="outline" loading={cancel.pending} onClick={() => cancel.run(id)}>Cancel request</Button>;
}
