import type { UsageRow } from '@/lib/types';

export const toMinutes = (s: number) => Math.round((s / 60) * 10) / 10;

export function totalsByDay(rows: { usage_date: string; seconds: number }[], dates: string[]) {
  const m = new Map<string, number>();
  for (const r of rows) m.set(r.usage_date, (m.get(r.usage_date) ?? 0) + r.seconds);
  return dates.map((d) => ({ date: d, seconds: m.get(d) ?? 0 }));
}

export function byCategory(rows: UsageRow[]) {
  const m = new Map<string, number>();
  for (const r of rows) m.set(r.category, (m.get(r.category) ?? 0) + r.seconds);
  return [...m.entries()].map(([category, seconds]) => ({ category, seconds })).sort((a, b) => b.seconds - a.seconds);
}

export function topApps(rows: UsageRow[]) {
  const m = new Map<string, { package_id: string; app_name: string; category: string; seconds: number; days: Set<string> }>();
  for (const r of rows) {
    const e = m.get(r.package_id) ?? { package_id: r.package_id, app_name: r.app_name, category: r.category, seconds: 0, days: new Set<string>() };
    e.seconds += r.seconds; e.days.add(r.usage_date); e.app_name = r.app_name; m.set(r.package_id, e);
  }
  return [...m.values()].map((e) => ({ package_id: e.package_id, app_name: e.app_name, category: e.category, seconds: e.seconds, activeDays: e.days.size })).sort((a, b) => b.seconds - a.seconds);
}

export const shortDate = (iso: string) => new Date(iso + 'T00:00:00').toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
export const weekday = (iso: string) => new Date(iso + 'T00:00:00').toLocaleDateString(undefined, { weekday: 'short' });
