'use client';
import { AppWindow, Info, Plus, RotateCcw, Search } from 'lucide-react';
import { useEffect, useState } from 'react';
import { removeAppRuleAction, setAppRuleAction, setNewAppPolicyAction } from '@/actions/rules';
import { Alert, Badge, Button, Card, CardHeader, Dialog, EmptyState, Field, Input, Select, Table, Td, Th, Tr } from '@/components/ui';
import { useAction } from '@/lib/use-action';
import { categoryLabel, CATEGORY_LABELS, formatDuration } from '@/lib/utils';

export interface AppRow { package_id: string; name: string; category: string; rule: 'allow' | 'block' | 'limit' | null; ruleId: string | null; minutes: number | null; todaySeconds: number; weekSeconds: number; installed: boolean; protected: boolean; origin: 'pairing' | 'new' | null }

const POLICY_TEXT = {
  require_approval: 'A newly installed app cannot be used until you allow it. If the phone is offline it still applies this rule, using the setting last saved on the phone.',
  allow: 'A newly installed app is allowed, and appears here marked for review.',
  block_installs: 'A newly installed app is blocked until you allow it. Use this for the strictest setup.',
} as const;

/** What the parent should see for an app that has no rule yet. */
function pendingState(r: AppRow, policy: keyof typeof POLICY_TEXT): 'approval' | 'review' | null {
  if (r.rule || r.protected || !r.installed) return null;
  if (r.origin === 'pairing') return 'review';
  if (r.origin === 'new') return policy === 'allow' ? 'review' : 'approval';
  return null;
}

export function AppsManager({ childId, childName, rows, newAppPolicy }: { childId: string; childName: string; rows: AppRow[]; newAppPolicy: keyof typeof POLICY_TEXT }) {
  const [q, setQ] = useState('');
  const [status, setStatus] = useState<'all' | 'allow' | 'block' | 'limit'>('all');
  const [limitFor, setLimitFor] = useState<AppRow | null>(null);
  const [adding, setAdding] = useState(false);
  const set = useAction(setAppRuleAction);
  const remove = useAction(removeAppRuleAction);
  const policy = useAction(setNewAppPolicyAction);
  const needApproval = rows.filter((r) => pendingState(r, newAppPolicy) === 'approval').length;
  const needReview = rows.filter((r) => pendingState(r, newAppPolicy) === 'review').length;

  const shown = rows.filter((r) => (r.name + r.package_id).toLowerCase().includes(q.toLowerCase()) && (status === 'all' || (status === 'allow' ? r.rule === null || r.rule === 'allow' : r.rule === status)));
  const blocked = rows.filter((r) => r.rule === 'block').length;
  const limited = rows.filter((r) => r.rule === 'limit').length;

  function change(r: AppRow, v: string) {
    if (v === 'limit') return setLimitFor(r);
    set.run({ childId, packageId: r.package_id, appName: r.name, category: r.category, rule: v as 'allow' | 'block' });
  }

  return (
    <div className="space-y-6">
      <Alert tone="info" title="How app rules are applied">
        Rules are saved to {childName}’s profile and read by the Guardian Flow child app, which enforces them on the device. Android can block and limit individual apps; iOS only allows app controls through Apple’s Screen Time framework, so some iOS rules may be advisory. {blocked} blocked · {limited} limited.
      </Alert>
      <Card>
        <CardHeader title="New apps" description={`What happens when ${childName} installs an app after Guardian Flow was set up.`} />
        <div className="space-y-3 p-5 pt-0">
          <Select aria-label="New app setting" value={newAppPolicy} disabled={policy.pending} onChange={(e) => policy.run({ childId, policy: e.target.value as keyof typeof POLICY_TEXT })}>
            <option value="require_approval">Require my approval (recommended)</option><option value="allow">Allow, and mark for review</option><option value="block_installs">Block until I allow</option>
          </Select>
          <p className="text-sm text-muted">{POLICY_TEXT[newAppPolicy]} Apps already on the phone when it was linked stay allowed and are marked “Review”. {needApproval} waiting for approval · {needReview} to review.</p>
        </div>
      </Card>
      <Card>
        <CardHeader title="Applications" description={`Apps reported by ${childName}’s devices, plus any rules you add.`}
          action={<div className="flex w-full flex-wrap items-center gap-2 lg:w-auto">
            <div className="relative flex-1 sm:w-56"><Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted" /><Input aria-label="Search apps" placeholder="Search apps" value={q} onChange={(e) => setQ(e.target.value)} className="pl-9" /></div>
            <Select aria-label="Filter by status" value={status} onChange={(e) => setStatus(e.target.value as typeof status)} className="w-auto"><option value="all">All statuses</option><option value="allow">Allowed</option><option value="block">Blocked</option><option value="limit">Limited</option></Select>
            <Button onClick={() => setAdding(true)}><Plus className="h-4 w-4" />Add rule</Button></div>} />
        {rows.length === 0 ? (
          <EmptyState icon={AppWindow} title="No apps yet" description={`${childName}’s installed apps appear here once a linked device reports them. You can also add a rule for an app by its package id.`} action={<Button onClick={() => setAdding(true)}><Plus className="h-4 w-4" />Add a rule manually</Button>} />
        ) : shown.length === 0 ? <p className="p-5 text-sm text-muted">No apps match your filters.</p> : (
          <Table>
            <thead><tr><Th>App</Th><Th>Category</Th><Th className="text-right">Today</Th><Th className="text-right">7 days</Th><Th>Access</Th><Th className="text-right"><span className="sr-only">Reset</span></Th></tr></thead>
            <tbody>
              {shown.map((r) => (
                <Tr key={r.package_id}>
                  <Td><p className="font-medium">{r.name}</p><p className="max-w-[220px] truncate text-xs text-muted">{r.package_id}{!r.installed && ' · not reported by a device'}</p></Td>
                  <Td><Badge>{categoryLabel(r.category)}</Badge></Td>
                  <Td className="text-right tabular-nums">{formatDuration(r.todaySeconds)}</Td>
                  <Td className="text-right tabular-nums text-muted">{formatDuration(r.weekSeconds)}</Td>
                  <Td>
                    <div className="flex items-center gap-2">
                      <Select aria-label={`Access for ${r.name}`} className="h-9 w-[150px]" value={pendingState(r, newAppPolicy) === 'approval' ? 'pending' : (r.rule ?? 'allow')} disabled={set.pending || r.protected} onChange={(e) => change(r, e.target.value)}>
                        {pendingState(r, newAppPolicy) === 'approval' && <option value="pending" disabled>Needs approval</option>}
                        <option value="allow">Allowed</option><option value="block">Blocked</option><option value="limit">Limited…</option>
                      </Select>
                      {r.protected && <Badge>Always allowed</Badge>}
                      {pendingState(r, newAppPolicy) === 'approval' && <Badge tone="warning">Approve?</Badge>}
                      {pendingState(r, newAppPolicy) === 'review' && <Badge>Review</Badge>}
                      {r.rule === 'limit' && r.minutes && <Badge tone="warning">{r.minutes} min/day</Badge>}
                      {r.rule === 'block' && <Badge tone="danger">Blocked</Badge>}
                    </div>
                  </Td>
                  <Td className="text-right">{r.ruleId && <Button variant="ghost" size="icon" aria-label={`Remove rule for ${r.name}`} title="Remove rule" onClick={() => remove.run(r.ruleId!)}><RotateCcw className="h-4 w-4" /></Button>}</Td>
                </Tr>
              ))}
            </tbody>
          </Table>
        )}
      </Card>

      <LimitDialog row={limitFor} onClose={() => setLimitFor(null)} onSave={(m) => { if (limitFor) set.run({ childId, packageId: limitFor.package_id, appName: limitFor.name, category: limitFor.category, rule: 'limit', minutes: m }); setLimitFor(null); }} />
      <AddRuleDialog open={adding} onClose={() => setAdding(false)} childId={childId} />
    </div>
  );
}

function LimitDialog({ row, onClose, onSave }: { row: AppRow | null; onClose: () => void; onSave: (m: number) => void }) {
  const [m, setM] = useState('60');
  useEffect(() => setM(String(row?.minutes ?? 60)), [row]);
  return (
    <Dialog open={!!row} onClose={onClose} title={`Limit ${row?.name}`} description="Daily time allowed for this app.">
      <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); const n = Math.round(Number(m)); if (n >= 1 && n <= 1440) onSave(n); }}>
        <Field label="Minutes per day" htmlFor="lim-m"><Input id="lim-m" type="number" min={1} max={1440} inputMode="numeric" value={m} onChange={(e) => setM(e.target.value)} autoFocus required /></Field>
        <div className="flex flex-wrap gap-2">{[15, 30, 60, 120].map((x) => <Button key={x} variant="secondary" size="sm" onClick={() => setM(String(x))}>{x < 60 ? `${x} min` : `${x / 60} h`}</Button>)}</div>
        <div className="flex justify-end gap-2"><Button variant="outline" onClick={onClose}>Cancel</Button><Button type="submit">Save limit</Button></div>
      </form>
    </Dialog>
  );
}

function AddRuleDialog({ open, onClose, childId }: { open: boolean; onClose: () => void; childId: string }) {
  const [f, setF] = useState({ packageId: '', appName: '', category: 'other', rule: 'block' as 'allow' | 'block' | 'limit', minutes: '60' });
  const [err, setErr] = useState<string | null>(null);
  const { run, pending } = useAction(setAppRuleAction, { silent: false, onSuccess: () => { setF({ packageId: '', appName: '', category: 'other', rule: 'block', minutes: '60' }); setErr(null); onClose(); } });
  return (
    <Dialog open={open} onClose={onClose} title="Add an app rule" description="Use the app’s package name (Android) or bundle id (iOS), for example com.example.game.">
      <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); setErr(null); run({ childId, packageId: f.packageId, appName: f.appName, category: f.category, rule: f.rule, minutes: f.rule === 'limit' ? Math.round(Number(f.minutes)) : null }); }}>
        <Field label="App name" htmlFor="ar-n"><Input id="ar-n" value={f.appName} maxLength={120} onChange={(e) => setF({ ...f, appName: e.target.value })} required /></Field>
        <Field label="Package / bundle id" htmlFor="ar-p"><Input id="ar-p" value={f.packageId} maxLength={200} onChange={(e) => setF({ ...f, packageId: e.target.value.trim() })} placeholder="com.example.app" autoCapitalize="none" spellCheck={false} required /></Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Category" htmlFor="ar-c"><Select id="ar-c" value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })}>{Object.entries(CATEGORY_LABELS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</Select></Field>
          <Field label="Rule" htmlFor="ar-r"><Select id="ar-r" value={f.rule} onChange={(e) => setF({ ...f, rule: e.target.value as typeof f.rule })}><option value="block">Blocked</option><option value="limit">Limited</option><option value="allow">Allowed</option></Select></Field>
        </div>
        {f.rule === 'limit' && <Field label="Minutes per day" htmlFor="ar-m"><Input id="ar-m" type="number" min={1} max={1440} value={f.minutes} onChange={(e) => setF({ ...f, minutes: e.target.value })} required /></Field>}
        {err && <p role="alert" className="text-sm text-danger">{err}</p>}
        <div className="flex items-center justify-between gap-2 pt-1"><p className="flex items-center gap-1.5 text-xs text-muted"><Info className="h-3.5 w-3.5" />Applies to this child only.</p><div className="flex gap-2"><Button variant="outline" onClick={onClose}>Cancel</Button><Button type="submit" loading={pending}>Save rule</Button></div></div>
      </form>
    </Dialog>
  );
}
