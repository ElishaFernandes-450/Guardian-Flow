'use client';
import { CalendarClock, Moon, Pencil, Plus, School, BookOpen, Clock, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { deleteScheduleAction, saveScheduleAction, toggleScheduleAction } from '@/actions/rules';
import { Alert, Badge, Button, Card, CardBody, CardHeader, ConfirmDialog, Dialog, EmptyState, Field, Input, Select, Switch } from '@/components/ui';
import { useAction } from '@/lib/use-action';
import { cn, DAY_LABELS } from '@/lib/utils';
import type { Schedule } from '@/lib/types';

const KINDS = {
  bedtime: { label: 'Bedtime', icon: Moon, color: '#6366f1', start: '21:00', end: '07:00', days: [0, 1, 2, 3, 4, 5, 6] },
  school: { label: 'School hours', icon: School, color: '#14b8a6', start: '08:00', end: '15:00', days: [1, 2, 3, 4, 5] },
  homework: { label: 'Homework', icon: BookOpen, color: '#f59e0b', start: '16:00', end: '18:00', days: [1, 2, 3, 4, 5] },
  custom: { label: 'Custom', icon: Clock, color: '#22d3ee', start: '12:00', end: '13:00', days: [0, 1, 2, 3, 4, 5, 6] },
} as const;
const ORDER = [1, 2, 3, 4, 5, 6, 0];
const hhmm = (t: string) => t.slice(0, 5);
const mins = (t: string) => { const [h, m] = hhmm(t).split(':').map(Number); return (h ?? 0) * 60 + (m ?? 0); };
const fmt = (t: string) => { const [h, m] = hhmm(t).split(':').map(Number); const hh = (h ?? 0) % 12 || 12; return `${hh}:${String(m ?? 0).padStart(2, '0')} ${(h ?? 0) < 12 ? 'AM' : 'PM'}`; };

function segments(schedules: Schedule[]) {
  const per: Record<number, { s: Schedule; from: number; to: number }[]> = { 0: [], 1: [], 2: [], 3: [], 4: [], 5: [], 6: [] };
  for (const s of schedules.filter((x) => x.enabled)) {
    const a = mins(s.start_time), b = mins(s.end_time);
    for (const d of s.days) {
      if (a < b) per[d]!.push({ s, from: a, to: b });
      else { per[d]!.push({ s, from: a, to: 1440 }); per[(d + 1) % 7]!.push({ s, from: 0, to: b }); }
    }
  }
  return per;
}

export function SchedulesManager({ childId, childName, schedules }: { childId: string; childName: string; schedules: Schedule[] }) {
  const [editing, setEditing] = useState<Schedule | 'new' | null>(null);
  const [deleting, setDeleting] = useState<Schedule | null>(null);
  const toggle = useAction(toggleScheduleAction);
  const del = useAction(deleteScheduleAction, { onSuccess: () => setDeleting(null) });
  const seg = segments(schedules);

  return (
    <div className="space-y-6">
      <Alert tone="info" title="How schedules are applied">Schedules are saved to {childName}’s profile and enforced by the Guardian Flow child app, which locks the device during these windows. Times use your family’s time zone.</Alert>

      <Card className="animate-fade-up">
        <CardHeader title="Week at a glance" description="Shaded blocks are times when the device is restricted." action={<Button onClick={() => setEditing('new')}><Plus className="h-4 w-4" />Add schedule</Button>} />
        <CardBody>
          <div className="space-y-2.5" role="img" aria-label="Weekly schedule overview">
            {ORDER.map((d) => (
              <div key={d} className="flex items-center gap-3">
                <span className="w-9 shrink-0 text-xs font-medium text-muted">{DAY_LABELS[d]}</span>
                <div className="relative h-6 flex-1 overflow-hidden rounded-lg bg-surface-2">
                  {seg[d]!.map((x, i) => <span key={i} title={`${x.s.name}: ${fmt(x.s.start_time)} – ${fmt(x.s.end_time)}`} className="absolute inset-y-0 transition-all duration-500" style={{ left: `${(x.from / 1440) * 100}%`, width: `${((x.to - x.from) / 1440) * 100}%`, background: KINDS[x.s.kind].color, opacity: 0.9 }} />)}
                </div>
              </div>
            ))}
            <div className="flex pl-12 text-[10px] text-muted">{['12 AM', '6 AM', '12 PM', '6 PM', '12 AM'].map((l, i) => <span key={i} className={cn('flex-1', i === 4 && 'flex-none text-right')} >{l}</span>)}</div>
          </div>
          <div className="mt-4 flex flex-wrap gap-3 text-xs text-muted">{Object.values(KINDS).map((k) => <span key={k.label} className="inline-flex items-center gap-1.5"><span className="h-2.5 w-2.5 rounded-sm" style={{ background: k.color }} />{k.label}</span>)}</div>
        </CardBody>
      </Card>

      <Card className="animate-fade-up">
        <CardHeader title={`${childName}’s schedules`} />
        {schedules.length === 0 ? <EmptyState icon={CalendarClock} title="No schedules yet" description="Create bedtime, school or homework windows when the device should be locked." action={<Button onClick={() => setEditing('new')}><Plus className="h-4 w-4" />Add a schedule</Button>} /> : (
          <ul className="divide-y divide-border/60">
            {schedules.map((s) => {
              const K = KINDS[s.kind]; const Icon = K.icon;
              return (
                <li key={s.id} className="flex flex-wrap items-center gap-4 px-5 py-4">
                  <span className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl text-white" style={{ background: K.color, opacity: s.enabled ? 1 : 0.45 }}><Icon className="h-5 w-5" /></span>
                  <div className={cn('min-w-0 flex-1', !s.enabled && 'opacity-60')}>
                    <p className="font-medium">{s.name} {!s.enabled && <Badge className="ml-1">Off</Badge>}</p>
                    <p className="text-sm text-muted">{fmt(s.start_time)} – {fmt(s.end_time)}{mins(s.end_time) < mins(s.start_time) ? ' (next day)' : ''}</p>
                    <div className="mt-1.5 flex flex-wrap gap-1">{ORDER.map((d) => <span key={d} className={cn('rounded-md px-1.5 py-0.5 text-[11px] font-medium', s.days.includes(d) ? 'bg-primary/12 text-primary' : 'bg-surface-2 text-muted/60')}>{DAY_LABELS[d]}</span>)}</div>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <Switch label={`${s.name} enabled`} checked={s.enabled} disabled={toggle.pending} onCheckedChange={(v) => toggle.run(s.id, v)} />
                    <Button variant="ghost" size="icon" aria-label={`Edit ${s.name}`} onClick={() => setEditing(s)}><Pencil className="h-4 w-4" /></Button>
                    <Button variant="ghost" size="icon" aria-label={`Delete ${s.name}`} className="text-danger" onClick={() => setDeleting(s)}><Trash2 className="h-4 w-4" /></Button>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </Card>

      <ScheduleDialog childId={childId} value={editing} onClose={() => setEditing(null)} />
      <ConfirmDialog open={!!deleting} onClose={() => setDeleting(null)} danger title={`Delete “${deleting?.name}”?`} description="The device will no longer be locked during this window." confirmLabel="Delete schedule" loading={del.pending} onConfirm={() => deleting && del.run(deleting.id)} />
    </div>
  );
}

function ScheduleDialog({ childId, value, onClose }: { childId: string; value: Schedule | 'new' | null; onClose: () => void }) {
  const existing = value && value !== 'new' ? value : null;
  const [f, setF] = useState({ name: 'Bedtime', kind: 'bedtime' as keyof typeof KINDS, days: [...KINDS.bedtime.days] as number[], start: '21:00', end: '07:00' });
  const [err, setErr] = useState<string | null>(null);
  useEffect(() => {
    if (!value) return;
    setErr(null);
    setF(existing ? { name: existing.name, kind: existing.kind, days: existing.days, start: hhmm(existing.start_time), end: hhmm(existing.end_time) } : { name: 'Bedtime', kind: 'bedtime', days: [...KINDS.bedtime.days], start: '21:00', end: '07:00' });
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(saveScheduleAction, { silent: true, onSuccess: onClose, onError: (e) => setErr(e) });
  const pickKind = (k: keyof typeof KINDS) => setF((s) => existing ? { ...s, kind: k } : { ...s, kind: k, name: KINDS[k].label, start: KINDS[k].start, end: KINDS[k].end, days: [...KINDS[k].days] });
  const toggleDay = (d: number) => setF((s) => ({ ...s, days: s.days.includes(d) ? s.days.filter((x) => x !== d) : [...s.days, d] }));
  return (
    <Dialog open={!!value} onClose={onClose} title={existing ? 'Edit schedule' : 'Add a schedule'} description="The device is restricted between the start and end time on the days you choose.">
      <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); setErr(null); save.run({ id: existing?.id, childId, name: f.name, kind: f.kind, days: f.days, start: f.start, end: f.end, enabled: existing?.enabled ?? true }); }}>
        <Field label="Type" htmlFor="s-kind"><Select id="s-kind" value={f.kind} onChange={(e) => pickKind(e.target.value as keyof typeof KINDS)}>{Object.entries(KINDS).map(([k, v]) => <option key={k} value={k}>{v.label}</option>)}</Select></Field>
        <Field label="Name" htmlFor="s-name"><Input id="s-name" value={f.name} maxLength={60} onChange={(e) => setF({ ...f, name: e.target.value })} required /></Field>
        <Field label="Days">
          <div className="flex flex-wrap gap-1.5" role="group" aria-label="Days">
            {ORDER.map((d) => <button key={d} type="button" aria-pressed={f.days.includes(d)} onClick={() => toggleDay(d)} className={cn('h-9 min-w-[48px] rounded-xl border px-3 text-sm font-medium transition', f.days.includes(d) ? 'border-transparent bg-gradient-to-br from-primary to-accent text-primary-fg' : 'border-border text-muted hover:bg-surface-2')}>{DAY_LABELS[d]}</button>)}
          </div>
        </Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="From" htmlFor="s-start"><Input id="s-start" type="time" value={f.start} onChange={(e) => setF({ ...f, start: e.target.value })} required /></Field>
          <Field label="Until" htmlFor="s-end" hint={f.end && f.start && f.end < f.start ? 'Ends the next day.' : undefined}><Input id="s-end" type="time" value={f.end} onChange={(e) => setF({ ...f, end: e.target.value })} required /></Field>
        </div>
        {err && <p role="alert" className="text-sm text-danger">{err}</p>}
        <div className="flex justify-end gap-2 pt-1"><Button variant="outline" onClick={onClose}>Cancel</Button><Button type="submit" loading={save.pending}>{existing ? 'Save changes' : 'Create schedule'}</Button></div>
      </form>
    </Dialog>
  );
}
