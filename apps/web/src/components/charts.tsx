'use client';
import { Bar, BarChart, CartesianGrid, Cell, Pie, PieChart, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { formatDuration } from '@/lib/utils';

export const SERIES_COLORS = ['#14b8a6', '#22d3ee', '#3b82f6', '#8b5cf6', '#f59e0b', '#ec4899', '#10b981', '#64748b'];
const tick = { fill: 'rgb(var(--muted))', fontSize: 12 };

function TooltipBox({ active, payload, label }: { active?: boolean; payload?: { name: string; value: number; color?: string; fill?: string }[]; label?: string }) {
  if (!active || !payload?.length) return null;
  return (
    <div className="rounded-xl border border-border bg-surface px-3 py-2 text-xs shadow-card">
      {label && <p className="mb-1 font-medium">{label}</p>}
      {payload.map((p) => (
        <p key={p.name} className="flex items-center gap-2 text-muted"><span className="h-2 w-2 rounded-full" style={{ background: p.color ?? p.fill }} />{p.name}: <span className="font-semibold text-fg">{formatDuration(p.value * 60)}</span></p>
      ))}
    </div>
  );
}

/** Stacked daily screen time. `data` values are MINUTES. */
export function ScreenTimeBars({ data, series, limitMinutes, height = 280 }: { data: Record<string, string | number>[]; series: { key: string; name: string; color: string }[]; limitMinutes?: number | null; height?: number }) {
  return (
    <ResponsiveContainer width="100%" height={height}>
      <BarChart data={data} margin={{ top: 8, right: 8, left: -8, bottom: 0 }}>
        <CartesianGrid vertical={false} stroke="rgb(var(--border))" strokeDasharray="3 3" />
        <XAxis dataKey="label" tick={tick} tickLine={false} axisLine={false} />
        <YAxis tick={tick} tickLine={false} axisLine={false} tickFormatter={(v: number) => formatDuration(v * 60)} width={52} />
        <Tooltip content={<TooltipBox />} cursor={{ fill: 'rgb(var(--surface-2))' }} />
        {limitMinutes ? <ReferenceLine y={limitMinutes} stroke="rgb(var(--danger))" strokeDasharray="5 4" label={{ value: 'Daily limit', fill: 'rgb(var(--danger))', fontSize: 11, position: 'insideTopRight' }} /> : null}
        {series.map((s, i) => <Bar key={s.key} dataKey={s.key} name={s.name} stackId="a" fill={s.color} radius={i === series.length - 1 ? [6, 6, 0, 0] : 0} maxBarSize={44} animationDuration={700} />)}
      </BarChart>
    </ResponsiveContainer>
  );
}

export function CategoryDonut({ data }: { data: { name: string; minutes: number }[] }) {
  const total = data.reduce((a, b) => a + b.minutes, 0);
  return (
    <div className="flex flex-col items-center gap-4 sm:flex-row">
      <div className="relative h-[200px] w-[200px] shrink-0">
        <ResponsiveContainer width="100%" height="100%">
          <PieChart>
            <Pie data={data} dataKey="minutes" nameKey="name" innerRadius={62} outerRadius={92} paddingAngle={2} stroke="none" animationDuration={700}>
              {data.map((_, i) => <Cell key={i} fill={SERIES_COLORS[i % SERIES_COLORS.length]} />)}
            </Pie>
            <Tooltip content={<TooltipBox />} />
          </PieChart>
        </ResponsiveContainer>
        <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center"><span className="text-xl font-semibold tabular-nums">{formatDuration(total * 60)}</span><span className="text-xs text-muted">total</span></div>
      </div>
      <ul className="w-full space-y-2 text-sm">
        {data.map((d, i) => (
          <li key={d.name} className="flex items-center gap-2"><span className="h-2.5 w-2.5 rounded-full" style={{ background: SERIES_COLORS[i % SERIES_COLORS.length] }} /><span className="flex-1 truncate">{d.name}</span><span className="tabular-nums text-muted">{total ? Math.round((d.minutes / total) * 100) : 0}%</span></li>
        ))}
      </ul>
    </div>
  );
}
