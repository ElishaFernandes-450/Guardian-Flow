'use client';
import { Check, CreditCard, Info } from 'lucide-react';
import { useState } from 'react';
import { switchToFreeAction } from '@/actions/billing';
import { Alert, Badge, Button, Card, CardBody, CardHeader, ConfirmDialog, ProgressBar } from '@/components/ui';
import type { Plan } from '@/lib/types';
import { useAction } from '@/lib/use-action';
import { cn, formatMoney } from '@/lib/utils';

export function SubscriptionView({ plans, currentId, status, usage, isAdmin }: { plans: Plan[]; currentId: string | null; status: string | null; usage: { children: number; devices: number; adults: number }; isAdmin: boolean }) {
  const [confirm, setConfirm] = useState(false);
  const down = useAction(switchToFreeAction, { onSuccess: () => setConfirm(false) });
  const current = plans.find((p) => p.id === currentId);
  const meters = current ? [
    { label: 'Children', used: usage.children, max: current.max_children },
    { label: 'Linked devices', used: usage.devices, max: current.max_devices },
    { label: 'Parents & guardians', used: usage.adults, max: current.max_adults },
  ] : [];

  return (
    <div className="space-y-6">
      <Card className="animate-fade-up">
        <CardHeader title="Your plan" description="Limits are enforced by the database, so they always match what you see here."
          action={current && <Badge tone={status === 'active' ? 'success' : 'warning'}>{current.name} · {status}</Badge>} />
        <CardBody className="grid gap-6 sm:grid-cols-3">
          {meters.map((m) => (
            <div key={m.label}>
              <div className="mb-2 flex items-baseline justify-between"><p className="text-sm font-medium">{m.label}</p><p className="text-sm tabular-nums text-muted">{m.used} / {m.max}</p></div>
              <ProgressBar value={m.used} max={m.max} />
            </div>
          ))}
        </CardBody>
      </Card>

      <Alert tone="info" title="Online payments are not enabled yet">
        Paid plans can’t be purchased from this dashboard until a payment provider is connected (see the project’s billing notes). You can always move back to the Free plan if your family fits within its limits.
      </Alert>
      {!isAdmin && <Alert tone="warning">Only the family administrator can change the plan.</Alert>}

      <div className="grid gap-5 md:grid-cols-3">
        {plans.map((p) => {
          const isCurrent = p.id === currentId;
          return (
            <Card key={p.id} className={cn('relative flex flex-col p-6 animate-fade-up', isCurrent && 'ring-2 ring-primary shadow-glow')}>
              {isCurrent && <Badge tone="primary" className="absolute right-5 top-5">Current</Badge>}
              <h3 className="text-lg font-semibold">{p.name}</h3>
              <p className="mt-1 min-h-[40px] text-sm text-muted">{p.description}</p>
              <p className="mt-4 text-3xl font-semibold tracking-tight">{formatMoney(p.price_monthly, p.currency)}{p.price_monthly ? <span className="text-sm font-normal text-muted"> / month</span> : null}</p>
              <ul className="my-5 flex-1 space-y-2.5 text-sm">
                {p.features.map((f) => <li key={f} className="flex items-start gap-2"><Check className="mt-0.5 h-4 w-4 shrink-0 text-primary" />{f}</li>)}
              </ul>
              {isCurrent ? <Button variant="secondary" disabled>Current plan</Button>
                : p.id === 'free' ? <Button variant="outline" disabled={!isAdmin} onClick={() => setConfirm(true)}>Switch to Free</Button>
                : <Button variant="outline" disabled title="Online payments are not enabled yet"><CreditCard className="h-4 w-4" />Payment not available</Button>}
            </Card>
          );
        })}
      </div>
      <p className="flex items-center gap-1.5 text-xs text-muted"><Info className="h-3.5 w-3.5" />Prices shown come from your configuration and may be placeholders until billing is set up.</p>

      <ConfirmDialog open={confirm} onClose={() => setConfirm(false)} danger title="Switch to the Free plan?" description="This only works if your family is within the Free plan’s limits for children, devices and guardians. Remove extras first if it fails." confirmLabel="Switch to Free" loading={down.pending} onConfirm={() => down.run()} />
    </div>
  );
}
