'use client';
import { ScreenTimeBars } from '@/components/charts';

export function DashboardChart({ data, series }: { data: Record<string, string | number>[]; series: { key: string; name: string; color: string }[] }) {
  return <ScreenTimeBars data={data} series={series} height={260} />;
}
