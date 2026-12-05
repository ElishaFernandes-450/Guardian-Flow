'use client';
import { AlertTriangle, Bell, BellOff, Check, CheckCheck, Info, MapPin, ShieldAlert, Smartphone, Trash2, Undo2 } from 'lucide-react';
import { useState } from 'react';
import { deleteNotificationsAction, markAllReadAction, markReadAction, savePrefsAction } from '@/actions/notifications';
import { LocalTime } from '@/components/local-time';
import { Alert, Badge, Button, Card, CardBody, CardHeader, EmptyState, Select, SegmentedControl, Switch } from '@/components/ui';
import { PREF_LABELS, TYPE_LABELS } from '@/lib/notification-types';
import type { NotificationPrefs } from '@/lib/types';
import { useAction } from '@/lib/use-action';
import { cn } from '@/lib/utils';

export interface NotifView { id: string; type: string; severity: 'info' | 'warning' | 'critical'; title: string; body: string | null; at: string; childName: string | null; read: boolean }

const ICONS: Record<string, React.ComponentType<{ className?: string }>> = { limit_reached: ShieldAlert, blocked_attempt: ShieldAlert, geofence_enter: MapPin, geofence_exit: MapPin, device_offline: Smartphone, device_event: Smartphone, device_linked: Smartphone };

export function NotificationsView({ items, prefs }: { items: NotifView[]; prefs: NotificationPrefs }) {
  const [filter, setFilter] = useState<'all' | 'unread'>('all');
  const [type, setType] = useState('all');
  const read = useAction(markReadAction);
  const readAll = useAction(markAllReadAction);
  const del = useAction(deleteNotificationsAction);
  const unread = items.filter((i) => !i.read);
  const shown = items.filter((i) => (filter === 'all' || !i.read) && (type === 'all' || i.type === type));
  const types = [...new Set(items.map((i) => i.type))];
  const readOnes = items.filter((i) => i.read);

  return (
    <div className="grid gap-6 xl:grid-cols-[1.7fr_1fr]">
      <Card className="animate-fade-up">
        <CardHeader title="Inbox" description={unread.length ? `${unread.length} unread` : 'You’re all caught up'}
          action={<div className="flex flex-wrap items-center gap-2">
            <SegmentedControl label="Filter" value={filter} onChange={setFilter} options={[{ value: 'all', label: 'All' }, { value: 'unread', label: `Unread${unread.length ? ` (${unread.length})` : ''}` }]} />
            <Select aria-label="Type" value={type} onChange={(e) => setType(e.target.value)} className="h-9 w-auto"><option value="all">All types</option>{types.map((t) => <option key={t} value={t}>{TYPE_LABELS[t] ?? t}</option>)}</Select>
          </div>} />
        <div className="flex flex-wrap gap-2 border-b border-border/60 px-5 py-3">
          <Button size="sm" variant="outline" disabled={unread.length === 0} loading={readAll.pending} onClick={() => readAll.run()}><CheckCheck className="h-4 w-4" />Mark all read</Button>
          <Button size="sm" variant="outline" disabled={readOnes.length === 0} loading={del.pending} onClick={() => del.run(readOnes.slice(0, 200).map((r) => r.id))}><Trash2 className="h-4 w-4" />Delete read</Button>
        </div>
        {shown.length === 0 ? (
          <EmptyState icon={items.length === 0 ? Bell : BellOff} title={items.length === 0 ? 'No notifications yet' : 'Nothing matches'} description={items.length === 0 ? 'Alerts from your children’s devices — limits reached, places, device news — will show up here live.' : 'Try a different filter.'} />
        ) : (
          <ul className="divide-y divide-border/60">
            {shown.map((n) => {
              const Icon = ICONS[n.type] ?? (n.severity === 'info' ? Info : AlertTriangle);
              return (
                <li key={n.id} className={cn('flex items-start gap-3 px-5 py-4 transition-colors', !n.read && 'bg-primary/5')}>
                  <span className={cn('mt-0.5 inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl', n.severity === 'critical' ? 'bg-danger/12 text-danger' : n.severity === 'warning' ? 'bg-warning/15 text-warning' : 'bg-primary/12 text-primary')}><Icon className="h-[18px] w-[18px]" /></span>
                  <div className="min-w-0 flex-1">
                    <p className={cn('text-sm', !n.read && 'font-semibold')}>{n.title}</p>
                    {n.body && <p className="mt-0.5 text-sm text-muted">{n.body}</p>}
                    <p className="mt-1.5 flex flex-wrap items-center gap-2 text-xs text-muted">{n.childName && <Badge>{n.childName}</Badge>}<Badge tone={n.severity === 'critical' ? 'danger' : n.severity === 'warning' ? 'warning' : 'neutral'}>{TYPE_LABELS[n.type] ?? n.type}</Badge><LocalTime iso={n.at} /></p>
                  </div>
                  <div className="flex shrink-0 gap-0.5">
                    <Button variant="ghost" size="icon" aria-label={n.read ? 'Mark as unread' : 'Mark as read'} title={n.read ? 'Mark as unread' : 'Mark as read'} onClick={() => read.run([n.id], !n.read)}>{n.read ? <Undo2 className="h-4 w-4" /> : <Check className="h-4 w-4" />}</Button>
                    <Button variant="ghost" size="icon" aria-label="Delete notification" title="Delete" className="text-danger" onClick={() => del.run([n.id])}><Trash2 className="h-4 w-4" /></Button>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </Card>
      <PrefsCard prefs={prefs} />
    </div>
  );
}

function PrefsCard({ prefs }: { prefs: NotificationPrefs }) {
  const [p, setP] = useState(prefs);
  const save = useAction(savePrefsAction);
  const dirty = JSON.stringify(p) !== JSON.stringify(prefs);
  return (
    <Card className="h-fit animate-fade-up">
      <CardHeader title="Alert types" description="Choose which alerts appear in your inbox and unread count." />
      <CardBody className="space-y-5">
        {(Object.keys(PREF_LABELS) as (keyof NotificationPrefs)[]).map((k) => (
          <div key={k} className="flex items-start justify-between gap-4">
            <div><p className="text-sm font-medium">{PREF_LABELS[k].title}</p><p className="text-xs text-muted">{PREF_LABELS[k].description}</p></div>
            <Switch label={PREF_LABELS[k].title} checked={p[k]} onCheckedChange={(v) => setP({ ...p, [k]: v })} />
          </div>
        ))}
        <Button className="w-full" loading={save.pending} disabled={!dirty} onClick={() => save.run(p)}>Save preferences</Button>
        <Alert tone="info">These settings apply to your own inbox. E-mail and push notifications are not available yet.</Alert>
      </CardBody>
    </Card>
  );
}
