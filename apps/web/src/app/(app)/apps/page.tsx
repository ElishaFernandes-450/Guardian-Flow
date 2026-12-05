import { Users } from 'lucide-react';
import { AppsManager, type AppRow } from '@/components/apps-manager';
import { ChildSelect } from '@/components/child-select';
import { Card, EmptyState, PageHeader } from '@/components/ui';
import { getChildren, getFamily, pickChild } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';
import type { AppRule, InstalledApp } from '@/lib/types';
import { dateInTz, lastNDates } from '@/lib/utils';

export const metadata = { title: 'Apps' };

export default async function AppsPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const children = await getChildren(supabase);
  const child = pickChild(children, sp.child);
  if (!child) return (<><PageHeader title="Apps" /><Card><EmptyState icon={Users} title="Add a child first" description="App rules are set per child." /></Card></>);

  const family = await getFamily(supabase, ctx.family_id);
  const tz = family?.timezone ?? 'UTC';
  const dates = lastNDates(tz, 7);
  const today = dateInTz(tz);
  const [apps, rules, usage, reserved] = await Promise.all([
    supabase.from('installed_apps').select('id,child_id,device_id,package_id,name,category,last_seen_at,baseline,uninstalled_at').eq('child_id', child.id),
    supabase.from('app_rules').select('id,child_id,package_id,app_name,category,rule,daily_limit_minutes').eq('child_id', child.id),
    supabase.from('app_usage_daily').select('package_id,app_name,category,usage_date,seconds').eq('child_id', child.id).gte('usage_date', dates[0]!),
    supabase.from('reserved_packages').select('package_id'),
  ]);
  const protectedIds = new Set(((reserved.data ?? []) as { package_id: string }[]).map((r) => r.package_id));

  const map = new Map<string, AppRow>();
  const ensure = (id: string, name: string, category: string): AppRow => {
    let r = map.get(id);
    if (!r) { r = { package_id: id, name, category, rule: null, ruleId: null, minutes: null, todaySeconds: 0, weekSeconds: 0, installed: false, protected: protectedIds.has(id), origin: null }; map.set(id, r); }
    return r;
  };
  for (const a of (apps.data ?? []) as InstalledApp[]) {
    const r = ensure(a.package_id, a.name, a.category);
    if (!a.uninstalled_at) r.installed = true;
    r.origin = r.origin === 'new' || !a.baseline ? 'new' : 'pairing';
  }
  for (const u of (usage.data ?? []) as { package_id: string; app_name: string; category: string; usage_date: string; seconds: number }[]) {
    const r = ensure(u.package_id, u.app_name, u.category); r.weekSeconds += u.seconds; if (u.usage_date === today) r.todaySeconds += u.seconds;
  }
  for (const rule of (rules.data ?? []) as AppRule[]) { const r = ensure(rule.package_id, rule.app_name, rule.category); r.rule = rule.rule; r.ruleId = rule.id; r.minutes = rule.daily_limit_minutes; }
  const rows = [...map.values()].sort((a, b) => b.weekSeconds - a.weekSeconds || a.name.localeCompare(b.name));

  return (
    <>
      <PageHeader title="Apps" description="Allow, block or limit apps for each child." actions={<ChildSelect items={children} value={child.id} />} />
      <AppsManager key={child.id} childId={child.id} childName={child.name} rows={rows} newAppPolicy={child.new_app_policy ?? 'require_approval'} />
    </>
  );
}
