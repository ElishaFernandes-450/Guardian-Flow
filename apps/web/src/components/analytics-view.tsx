'use client';
import { Download, Search } from 'lucide-react';
import { useMemo, useState } from 'react';
import { CategoryDonut, ScreenTimeBars } from '@/components/charts';
import { Badge, Button, Card, CardBody, CardHeader, EmptyState, Input, Table, Td, Th, Tr } from '@/components/ui';
import { BarChart3 } from 'lucide-react';
import { categoryLabel, formatDuration } from '@/lib/utils';

export interface AnalyticsProps {
  chartData: Record<string, string | number>[]; series: { key: string; name: string; color: string }[]; limitMinutes: number | null;
  categories: { name: string; minutes: number }[];
  apps: { package_id: string; app_name: string; category: string; seconds: number; activeDays: number }[];
  csv: { date: string; child: string; app: string; package: string; category: string; seconds: number }[];
  scopeLabel: string; hasData: boolean; days: number;
}

export function AnalyticsView(p: AnalyticsProps) {
  const [q, setQ] = useState('');
  const apps = useMemo(() => p.apps.filter((a) => a.app_name.toLowerCase().includes(q.toLowerCase()) || a.package_id.toLowerCase().includes(q.toLowerCase())), [p.apps, q]);
  const max = p.apps[0]?.seconds ?? 1;

  function exportCsv() {
    const esc = (v: string | number) => `"${String(v).replace(/"/g, '""')}"`;
    const lines = ['date,child,app,package,category,seconds', ...p.csv.map((r) => [r.date, r.child, r.app, r.package, r.category, r.seconds].map(esc).join(','))];
    const url = URL.createObjectURL(new Blob([lines.join('\n')], { type: 'text/csv;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url; a.download = `screen-time-${p.scopeLabel.replace(/\W+/g, '-').toLowerCase()}-${new Date().toISOString().slice(0, 10)}.csv`; a.click();
    URL.revokeObjectURL(url);
  }

  if (!p.hasData) return <Card><EmptyState icon={BarChart3} title="No usage data yet" description={`There is no screen time reported for ${p.scopeLabel} in the last ${p.days} days. Reports appear here after a linked device sends them.`} /></Card>;

  return (
    <div className="space-y-6">
      <div className="grid gap-6 xl:grid-cols-[1.6fr_1fr]">
        <Card className="animate-fade-up">
          <CardHeader title="Daily screen time" description={p.limitMinutes ? 'The dashed line is the daily limit.' : `Last ${p.days} days`} />
          <CardBody><ScreenTimeBars data={p.chartData} series={p.series} limitMinutes={p.limitMinutes} /></CardBody>
        </Card>
        <Card className="animate-fade-up">
          <CardHeader title="By category" />
          <CardBody>{p.categories.length ? <CategoryDonut data={p.categories} /> : <p className="text-sm text-muted">No categories reported.</p>}</CardBody>
        </Card>
      </div>
      <Card className="animate-fade-up">
        <CardHeader title="Apps" description="Time spent per app in the selected period."
          action={<div className="flex w-full flex-wrap items-center gap-2 sm:w-auto">
            <div className="relative flex-1 sm:w-56"><Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted" /><Input aria-label="Search apps" placeholder="Search apps" value={q} onChange={(e) => setQ(e.target.value)} className="pl-9" /></div>
            <Button variant="outline" onClick={exportCsv}><Download className="h-4 w-4" />Export CSV</Button></div>} />
        {apps.length === 0 ? <p className="p-5 text-sm text-muted">No apps match “{q}”.</p> : (
          <Table>
            <thead><tr><Th>App</Th><Th>Category</Th><Th className="text-right">Total</Th><Th className="text-right">Avg / active day</Th><Th className="w-[28%]">Share</Th></tr></thead>
            <tbody>
              {apps.map((a) => (
                <Tr key={a.package_id}>
                  <Td><p className="font-medium">{a.app_name}</p><p className="max-w-[240px] truncate text-xs text-muted">{a.package_id}</p></Td>
                  <Td><Badge>{categoryLabel(a.category)}</Badge></Td>
                  <Td className="text-right tabular-nums">{formatDuration(a.seconds)}</Td>
                  <Td className="text-right tabular-nums text-muted">{formatDuration(a.seconds / Math.max(1, a.activeDays))}</Td>
                  <Td><div className="h-2 overflow-hidden rounded-full bg-surface-2"><div className="h-full rounded-full bg-gradient-to-r from-primary to-accent transition-all duration-700" style={{ width: `${(a.seconds / max) * 100}%` }} /></div></Td>
                </Tr>
              ))}
            </tbody>
          </Table>
        )}
      </Card>
    </div>
  );
}
