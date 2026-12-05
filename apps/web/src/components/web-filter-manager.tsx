'use client';
import { Globe, Plus, ShieldCheck, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { addWebRuleAction, removeWebRuleAction, saveWebSettingsAction } from '@/actions/rules';
import { Alert, Badge, Button, Card, CardBody, CardHeader, EmptyState, Field, Input, Select, Switch, Table, Td, Th, Tr, SegmentedControl } from '@/components/ui';
import { WEB_CATEGORIES } from '@/lib/web-categories';
import { useAction } from '@/lib/use-action';
import { parseDomain } from '@/lib/utils';

export interface WebSettingsView { mode: 'blocklist' | 'allowlist'; safeSearch: boolean; categories: string[] }
export interface WebRuleView { id: string; domain: string; action: 'allow' | 'block'; added: string }

export function WebFilterManager({ scopeId, scopeName, settings, rules }: { scopeId: string | null; scopeName: string; settings: WebSettingsView | null; rules: WebRuleView[] }) {
  return (
    <div className="space-y-6">
      <Alert tone="info" title="How website filtering is applied">
        Filters are saved here and enforced by the Guardian Flow child app on each device. Domain rules cover the domain and its sub-domains. Browsers that use their own encrypted DNS, and some in-app browsers, may bypass filtering — Android and iOS offer different levels of control, described in the platform notes.
      </Alert>
      {scopeId ? <SettingsCard key={scopeId} childId={scopeId} childName={scopeName} initial={settings} /> : (
        <Card><CardBody className="flex items-start gap-3 text-sm text-muted"><ShieldCheck className="mt-0.5 h-5 w-5 shrink-0 text-primary" /><p>Rules below apply to <strong className="text-fg">every child</strong> in the family. Filter mode and categories are set per child — choose a child above to change them.</p></CardBody></Card>
      )}
      <RulesCard scopeId={scopeId} scopeName={scopeName} rules={rules} />
    </div>
  );
}

function SettingsCard({ childId, childName, initial }: { childId: string; childName: string; initial: WebSettingsView | null }) {
  const [s, setS] = useState<WebSettingsView>(initial ?? { mode: 'blocklist', safeSearch: true, categories: [] });
  const dirty = JSON.stringify(s) !== JSON.stringify(initial ?? { mode: 'blocklist', safeSearch: true, categories: [] }) || !initial;
  const save = useAction(saveWebSettingsAction);
  useEffect(() => { if (initial) setS(initial); }, [initial]);
  const toggle = (k: string) => setS((v) => ({ ...v, categories: v.categories.includes(k) ? v.categories.filter((c) => c !== k) : [...v.categories, k] }));
  return (
    <Card>
      <CardHeader title={`Filtering for ${childName}`} description={!initial ? 'Defaults shown — save to apply them.' : undefined}
        action={<Button loading={save.pending} disabled={!dirty} onClick={() => save.run({ childId, mode: s.mode, safeSearch: s.safeSearch, categories: s.categories })}>Save changes</Button>} />
      <CardBody className="space-y-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div><p className="text-sm font-medium">Filter mode</p><p className="text-xs text-muted">{s.mode === 'blocklist' ? 'Everything is allowed except what you block.' : 'Only sites on your allow list can be opened.'}</p></div>
          <SegmentedControl label="Filter mode" value={s.mode} onChange={(mode) => setS({ ...s, mode })} options={[{ value: 'blocklist', label: 'Block list' }, { value: 'allowlist', label: 'Allow list only' }]} />
        </div>
        <div className="flex items-center justify-between gap-3 border-t border-border/60 pt-5">
          <div><p className="text-sm font-medium">Safe search</p><p className="text-xs text-muted">Ask search engines to hide explicit results.</p></div>
          <Switch label="Safe search" checked={s.safeSearch} onCheckedChange={(v) => setS({ ...s, safeSearch: v })} />
        </div>
        <div className="border-t border-border/60 pt-5">
          <p className="text-sm font-medium">Blocked categories</p><p className="mb-3 text-xs text-muted">{s.mode === 'allowlist' ? 'Not used in allow-list mode.' : 'Block whole kinds of sites.'}</p>
          <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
            {WEB_CATEGORIES.map((c) => {
              const on = s.categories.includes(c.key);
              return (
                <button key={c.key} type="button" role="checkbox" aria-checked={on} disabled={s.mode === 'allowlist'} onClick={() => toggle(c.key)}
                  className={`flex items-center justify-between rounded-xl border px-3.5 py-2.5 text-left text-sm transition disabled:opacity-50 ${on ? 'border-primary/50 bg-primary/10 font-medium' : 'border-border hover:bg-surface-2'}`}>
                  {c.label}<span className={`h-4 w-4 rounded-md border ${on ? 'border-primary bg-primary' : 'border-border'}`} />
                </button>
              );
            })}
          </div>
        </div>
      </CardBody>
    </Card>
  );
}

function RulesCard({ scopeId, scopeName, rules }: { scopeId: string | null; scopeName: string; rules: WebRuleView[] }) {
  const [domain, setDomain] = useState('');
  const [action, setAction] = useState<'block' | 'allow'>('block');
  const add = useAction(addWebRuleAction, { onSuccess: () => setDomain('') });
  const remove = useAction(removeWebRuleAction);
  const parsed = parseDomain(domain);
  return (
    <Card>
      <CardHeader title="Site rules" description={scopeId ? `Rules for ${scopeName} only.` : 'Rules for every child in the family.'} />
      <CardBody className="border-b border-border/60">
        <form className="flex flex-col gap-3 sm:flex-row sm:items-end" onSubmit={(e) => { e.preventDefault(); add.run({ childId: scopeId, domain, action }); }}>
          <div className="flex-1"><Field label="Website" htmlFor="wr-domain" error={domain && !parsed ? 'Enter a valid domain, e.g. example.com' : undefined}><Input id="wr-domain" value={domain} onChange={(e) => setDomain(e.target.value)} placeholder="example.com" autoCapitalize="none" spellCheck={false} inputMode="url" required /></Field></div>
          <div className="sm:w-40"><Field label="Action" htmlFor="wr-action"><Select id="wr-action" value={action} onChange={(e) => setAction(e.target.value as 'block' | 'allow')}><option value="block">Block</option><option value="allow">Allow</option></Select></Field></div>
          <Button type="submit" loading={add.pending} disabled={!parsed}><Plus className="h-4 w-4" />Add rule</Button>
        </form>
      </CardBody>
      {rules.length === 0 ? <EmptyState icon={Globe} title="No site rules yet" description="Add a domain above to block or always allow it." /> : (
        <Table>
          <thead><tr><Th>Website</Th><Th>Action</Th><Th>Added</Th><Th className="text-right"><span className="sr-only">Remove</span></Th></tr></thead>
          <tbody>{rules.map((r) => (
            <Tr key={r.id}><Td className="font-medium">{r.domain}</Td><Td><Badge tone={r.action === 'block' ? 'danger' : 'success'}>{r.action === 'block' ? 'Blocked' : 'Allowed'}</Badge></Td><Td className="text-muted">{r.added}</Td>
              <Td className="text-right"><Button variant="ghost" size="icon" aria-label={`Remove ${r.domain}`} onClick={() => remove.run(r.id)}><Trash2 className="h-4 w-4" /></Button></Td></Tr>
          ))}</tbody>
        </Table>
      )}
    </Card>
  );
}
