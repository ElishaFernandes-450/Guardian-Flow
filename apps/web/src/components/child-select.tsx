'use client';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { Select } from '@/components/ui';

/** Switches the child (or "everyone") via the ?child= query parameter so views stay linkable and server-rendered. */
export function ChildSelect({ items, value, allLabel, param = 'child' }: { items: { id: string; name: string }[]; value: string; allLabel?: string; param?: string }) {
  const router = useRouter();
  const pathname = usePathname();
  const sp = useSearchParams();
  return (
    <Select aria-label="Choose child" value={value} className="w-full min-w-[170px] sm:w-auto" onChange={(e) => {
      const next = new URLSearchParams(sp.toString());
      next.set(param, e.target.value);
      router.replace(`${pathname}?${next.toString()}`);
    }}>
      {allLabel && <option value="all">{allLabel}</option>}
      {items.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
    </Select>
  );
}

export function RangeSelect({ value }: { value: number }) {
  const router = useRouter();
  const pathname = usePathname();
  const sp = useSearchParams();
  return (
    <Select aria-label="Date range" value={String(value)} className="w-full sm:w-auto" onChange={(e) => {
      const next = new URLSearchParams(sp.toString());
      next.set('range', e.target.value);
      router.replace(`${pathname}?${next.toString()}`);
    }}>
      <option value="7">Last 7 days</option><option value="14">Last 14 days</option><option value="30">Last 30 days</option>
    </Select>
  );
}
