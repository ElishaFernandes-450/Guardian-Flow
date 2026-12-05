import { Clock, Flame, TrendingUp, Trophy } from 'lucide-react';
import { AnalyticsView } from '@/components/analytics-view';
import { ChildSelect, RangeSelect } from '@/components/child-select';
import { SERIES_COLORS } from '@/components/charts';
import { PageHeader, StatCard, Card, EmptyState } from '@/components/ui';
import { getChildren, getFamily } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';
import { byCategory, toMinutes, topApps, totalsByDay, weekday, shortDate } from '@/lib/usage';
import type { UsageRow } from '@/lib/types';
import { categoryLabel, formatDuration, lastNDates } from '@/lib/utils';
import { Users } from 'lucide-react';

export const metadata = { title: 'Screen time' };

export default async function AnalyticsPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const [family, children] = await Promise.all([getFamily(supabase, ctx.family_id), getChildren(supabase)]);
  if (children.length === 0) return (<><PageHeader title="Screen time" /><Card><EmptyState icon={Users} title="Add a child first" description="Screen-time analytics are shown per child once a device is linked." /></Card></>);

  const tz = family?.timezone ?? 'UTC';
  const days = [7, 14, 30].includes(Number(sp.range)) ? Number(sp.range) : 7;
  const dates = lastNDates(tz, days);
  const scope = sp.child === 'all' || (children.length > 1 && !sp.child) ? 'all' : (children.find((c) => c.id === sp.child)?.id ?? children[0]!.id);
  const child = scope === 'all' ? null : children.find((c) => c.id === scope)!;

  let q = supabase.from('app_usage_daily').select('child_id,device_id,usage_date,package_id,app_name,category,seconds').gte('usage_date', dates[0]!).lte('usage_date', dates[dates.length - 1]!).limit(20000);
  if (child) q = q.eq('child_id', child.id);
  const { data } = await q;
  const rows = (data ?? []) as UsageRow[];

  const totals = totalsByDay(rows, dates);
  const total = totals.reduce((a, b) => a + b.seconds, 0);
  const busiest = [...totals].sort((a, b) => b.seconds - a.seconds)[0];
  const apps = topApps(rows);
  const overLimit = child?.daily_limit_minutes != null ? totals.filter((t) => t.seconds / 60 > child.daily_limit_minutes!).length : null;

  const series = child ? [{ key: 'm', name: child.name, color: child.color || SERIES_COLORS[0]! }] : children.map((c, i) => ({ key: c.id, name: c.name, color: c.color || SERIES_COLORS[i % SERIES_COLORS.length]! }));
  const chartData = dates.map((d) => {
    const row: Record<string, string | number> = { label: days > 14 ? shortDate(d) : weekday(d) };
    if (child) row.m = toMinutes(totals.find((t) => t.date === d)!.seconds);
    else for (const c of children) row[c.id] = toMinutes(rows.filter((r) => r.child_id === c.id && r.usage_date === d).reduce((a, r) => a + r.seconds, 0));
    return row;
  });
  const nameOf = new Map(children.map((c) => [c.id, c.name]));

  return (
    <>
      <PageHeader title="Screen time" description="See how much time each child spends on their devices and which apps take it."
        actions={<><ChildSelect items={children} value={scope} allLabel="All children" /><RangeSelect value={days} /></>} />
      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Total time" value={formatDuration(total)} hint={`Last ${days} days`} icon={Clock} />
        <StatCard label="Daily average" value={formatDuration(total / days)} hint={child ? child.name : 'per day, all children'} icon={TrendingUp} tone="accent" />
        <StatCard label="Busiest day" value={busiest && busiest.seconds > 0 ? weekday(busiest.date) : '—'} hint={busiest && busiest.seconds > 0 ? `${shortDate(busiest.date)} · ${formatDuration(busiest.seconds)}` : 'No usage yet'} icon={Flame} tone="warning" />
        <StatCard label={overLimit !== null ? 'Days over limit' : 'Top app'} value={overLimit !== null ? overLimit : (apps[0]?.app_name ?? '—')} hint={overLimit !== null ? `Limit ${formatDuration(child!.daily_limit_minutes! * 60)} / day` : apps[0] ? `${categoryLabel(apps[0].category)} · ${formatDuration(apps[0].seconds)}` : 'No usage yet'} icon={Trophy} tone={overLimit ? 'danger' : 'primary'} />
      </div>
      <AnalyticsView
        chartData={chartData} series={series} limitMinutes={child?.daily_limit_minutes ?? null}
        categories={byCategory(rows).map((c) => ({ name: categoryLabel(c.category), minutes: toMinutes(c.seconds) }))}
        apps={apps} hasData={total > 0} days={days} scopeLabel={child?.name ?? 'all children'}
        csv={rows.map((r) => ({ date: r.usage_date, child: nameOf.get(r.child_id) ?? '', app: r.app_name, package: r.package_id, category: r.category, seconds: r.seconds }))}
      />
    </>
  );
}
