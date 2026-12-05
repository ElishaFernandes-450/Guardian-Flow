import { AlertTriangle, Bell, CheckCircle2, Circle, Clock, MapPin, ShieldAlert, Smartphone, Users } from 'lucide-react';
import Link from 'next/link';
import { DashboardChart } from '@/components/dashboard-chart';
import { Avatar, Badge, Card, CardBody, CardHeader, EmptyState, ProgressBar, StatCard } from '@/components/ui';
import { allowedTypes, TYPE_LABELS } from '@/lib/notification-types';
import { getChildren, getDevices, getFamily, getPlanUsage, getPrefs } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';
import { SERIES_COLORS } from '@/components/charts';
import { toMinutes, weekday } from '@/lib/usage';
import { dateInTz, formatDuration, lastNDates, relativeTime } from '@/lib/utils';

export const metadata = { title: 'Dashboard' };

export default async function DashboardPage() {
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const family = await getFamily(supabase, ctx.family_id);
  const tz = family?.timezone ?? 'UTC';
  const dates = lastNDates(tz, 7);
  const today = dateInTz(tz);
  const prefs = await getPrefs(supabase, ctx.user_id);
  const types = allowedTypes(prefs);

  const [children, devices, usage, notifs, reads, locs, plan] = await Promise.all([
    getChildren(supabase), getDevices(supabase),
    supabase.from('daily_screen_time').select('child_id,usage_date,seconds').gte('usage_date', dates[0]!),
    types.length ? supabase.from('notifications').select('id,child_id,type,severity,title,body,created_at').in('type', types).order('created_at', { ascending: false }).limit(6) : Promise.resolve({ data: [] }),
    supabase.from('notification_reads').select('notification_id').eq('user_id', ctx.user_id),
    supabase.from('latest_child_locations').select('child_id,recorded_at'),
    getPlanUsage(supabase, ctx.family_id),
  ]);
  const rows = (usage.data ?? []) as { child_id: string; usage_date: string; seconds: number }[];
  const readSet = new Set((reads.data ?? []).map((r) => r.notification_id as string));
  const notifications = (notifs.data ?? []) as { id: string; child_id: string | null; type: string; severity: 'info' | 'warning' | 'critical'; title: string; body: string | null; created_at: string }[];
  const unread = notifications.filter((n) => !readSet.has(n.id)).length;
  const now = Date.now();
  const onlineNow = devices.filter((d) => d.last_seen_at && now - new Date(d.last_seen_at).getTime() < 5 * 60_000).length;
  const todayTotal = rows.filter((r) => r.usage_date === today).reduce((a, r) => a + r.seconds, 0);
  const childName = new Map(children.map((c) => [c.id, c.name]));
  const lastLoc = new Map((locs.data ?? []).map((l) => [l.child_id as string, l.recorded_at as string]));

  const chartData = dates.map((d) => {
    const row: Record<string, string | number> = { label: weekday(d) };
    for (const c of children) row[c.id] = toMinutes(rows.filter((r) => r.child_id === c.id && r.usage_date === d).reduce((a, r) => a + r.seconds, 0));
    return row;
  });
  const series = children.map((c, i) => ({ key: c.id, name: c.name, color: c.color || SERIES_COLORS[i % SERIES_COLORS.length]! }));
  const hasUsage = rows.some((r) => r.seconds > 0);

  const steps = [
    { done: children.length > 0, label: 'Add a child profile', href: '/children' },
    { done: devices.length > 0, label: 'Link a child’s device with a pairing code', href: '/children' },
    { done: hasUsage, label: 'Receive the first screen-time report from a device', href: '/analytics' },
  ];

  return (
    <div className="space-y-6">
      <div className="animate-fade-up">
        <h1 className="text-2xl font-semibold tracking-tight sm:text-[28px]">Hello, {ctx.display_name?.split(' ')[0] ?? 'there'}</h1>
        <p className="mt-1 text-sm text-muted">Here’s how {family?.name ?? 'your family'} is doing today.</p>
      </div>

      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Children" value={children.length} hint={plan.plan ? `${children.length} of ${plan.plan.max_children} on ${plan.plan.name}` : undefined} icon={Users} />
        <StatCard label="Linked devices" value={devices.length} hint={`${onlineNow} online now`} icon={Smartphone} tone="accent" />
        <StatCard label="Screen time today" value={formatDuration(todayTotal)} hint={children.length ? `across ${children.length} child${children.length === 1 ? '' : 'ren'}` : 'No children yet'} icon={Clock} tone="warning" />
        <StatCard label="Unread alerts" value={unread} hint={unread ? 'Needs your attention' : 'All caught up'} icon={Bell} tone={unread ? 'danger' : 'primary'} />
      </div>

      {steps.some((s) => !s.done) && (
        <Card className="animate-fade-up">
          <CardHeader title="Getting started" description="Three steps until your dashboard fills with real data." />
          <CardBody className="space-y-1 py-3">
            {steps.map((s) => (
              <Link key={s.label} href={s.href} className="flex items-center gap-3 rounded-xl px-2 py-2.5 transition hover:bg-surface-2">
                {s.done ? <CheckCircle2 className="h-5 w-5 text-success" /> : <Circle className="h-5 w-5 text-muted" />}
                <span className={s.done ? 'text-muted line-through' : 'font-medium'}>{s.label}</span>
              </Link>
            ))}
          </CardBody>
        </Card>
      )}

      <div className="grid gap-6 xl:grid-cols-[1.6fr_1fr]">
        <Card className="animate-fade-up">
          <CardHeader title="Screen time — last 7 days" description="Hours per day, stacked by child." action={<Link href="/analytics" className="text-sm font-medium text-primary hover:underline">Full analytics</Link>} />
          <CardBody>
            {children.length === 0 ? <EmptyState icon={Users} title="Add a child to see their screen time" />
              : !hasUsage ? <EmptyState icon={Clock} title="No usage reported yet" description="Screen time appears here once a linked device sends its first report." />
              : <DashboardChart data={chartData} series={series} />}
          </CardBody>
        </Card>

        <Card className="animate-fade-up">
          <CardHeader title="Today by child" />
          <CardBody className="space-y-5">
            {children.length === 0 ? <p className="text-sm text-muted">No children yet.</p> : children.map((c) => {
              const secs = rows.filter((r) => r.child_id === c.id && r.usage_date === today).reduce((a, r) => a + r.seconds, 0);
              return (
                <div key={c.id}>
                  <div className="mb-2 flex items-center gap-3"><Avatar name={c.name} color={c.color} size={32} /><div className="flex-1"><p className="text-sm font-medium">{c.name}</p></div>
                    <p className="text-sm tabular-nums text-muted">{formatDuration(secs)}{c.daily_limit_minutes !== null ? ` / ${formatDuration(c.daily_limit_minutes * 60)}` : ''}</p></div>
                  {c.daily_limit_minutes !== null ? <ProgressBar value={secs / 60} max={c.daily_limit_minutes} /> : <p className="text-xs text-muted">No daily limit set</p>}
                  {c.location_sharing_enabled && lastLoc.get(c.id) && <p className="mt-1.5 flex items-center gap-1 text-xs text-muted"><MapPin className="h-3 w-3" />Location updated {relativeTime(lastLoc.get(c.id), now)}</p>}
                </div>
              );
            })}
          </CardBody>
        </Card>
      </div>

      <Card className="animate-fade-up">
        <CardHeader title="Recent alerts" action={<Link href="/notifications" className="text-sm font-medium text-primary hover:underline">View all</Link>} />
        {notifications.length === 0 ? <EmptyState icon={ShieldAlert} title="No alerts" description="You’ll see limit, location and device alerts here as they happen." /> : (
          <ul className="divide-y divide-border/60">
            {notifications.map((n) => (
              <li key={n.id} className="flex items-start gap-3 px-5 py-3.5">
                <span className={`mt-0.5 inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-xl ${n.severity === 'critical' ? 'bg-danger/12 text-danger' : n.severity === 'warning' ? 'bg-warning/15 text-warning' : 'bg-primary/12 text-primary'}`}><AlertTriangle className="h-4 w-4" /></span>
                <div className="min-w-0 flex-1"><p className={`text-sm ${readSet.has(n.id) ? '' : 'font-semibold'}`}>{n.title}</p>
                  <p className="mt-0.5 flex flex-wrap items-center gap-2 text-xs text-muted">{n.child_id && childName.get(n.child_id) ? <Badge>{childName.get(n.child_id)}</Badge> : null}<span>{TYPE_LABELS[n.type] ?? n.type}</span><span>· {relativeTime(n.created_at, now)}</span></p></div>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </div>
  );
}
