import { Users } from 'lucide-react';
import { ChildSelect } from '@/components/child-select';
import { WebFilterManager, type WebRuleView, type WebSettingsView } from '@/components/web-filter-manager';
import { Card, EmptyState, PageHeader } from '@/components/ui';
import { getChildren } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';
import { relativeTime } from '@/lib/utils';

export const metadata = { title: 'Website filter' };

export default async function WebFilterPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  await requireStaff();
  const supabase = await createClient();
  const children = await getChildren(supabase);
  if (children.length === 0) return (<><PageHeader title="Website filter" /><Card><EmptyState icon={Users} title="Add a child first" description="Website filtering is configured per child, with optional family-wide rules." /></Card></>);

  const scope = sp.child === 'all' ? null : (children.find((c) => c.id === sp.child) ?? children[0]!);
  const [settings, rules] = await Promise.all([
    scope ? supabase.from('web_filter_settings').select('mode,safe_search,blocked_categories').eq('child_id', scope.id).maybeSingle() : Promise.resolve({ data: null }),
    scope ? supabase.from('web_filter_rules').select('id,domain,action,created_at').eq('child_id', scope.id).order('created_at', { ascending: false })
          : supabase.from('web_filter_rules').select('id,domain,action,created_at').is('child_id', null).order('created_at', { ascending: false }),
  ]);
  const s = settings.data as { mode: 'blocklist' | 'allowlist'; safe_search: boolean; blocked_categories: string[] } | null;
  const settingsView: WebSettingsView | null = s ? { mode: s.mode, safeSearch: s.safe_search, categories: s.blocked_categories } : null;
  const now = Date.now();
  const ruleViews: WebRuleView[] = ((rules.data ?? []) as { id: string; domain: string; action: 'allow' | 'block'; created_at: string }[]).map((r) => ({ id: r.id, domain: r.domain, action: r.action, added: relativeTime(r.created_at, now) }));

  return (
    <>
      <PageHeader title="Website filter" description="Block categories and individual sites, or limit a child to an approved list." actions={<ChildSelect items={children} value={scope?.id ?? 'all'} allLabel="Everyone (family-wide rules)" />} />
      <WebFilterManager scopeId={scope?.id ?? null} scopeName={scope?.name ?? 'Everyone'} settings={settingsView} rules={ruleViews} />
    </>
  );
}
