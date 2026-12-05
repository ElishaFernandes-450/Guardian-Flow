import { Users } from 'lucide-react';
import { ChildSelect } from '@/components/child-select';
import { SchedulesManager } from '@/components/schedules-manager';
import { Card, EmptyState, PageHeader } from '@/components/ui';
import { getChildren, pickChild } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';
import type { Schedule } from '@/lib/types';

export const metadata = { title: 'Schedules' };

export default async function SchedulesPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  await requireStaff();
  const supabase = await createClient();
  const children = await getChildren(supabase);
  const child = pickChild(children, sp.child);
  if (!child) return (<><PageHeader title="Schedules" /><Card><EmptyState icon={Users} title="Add a child first" description="Schedules are set per child." /></Card></>);
  const { data } = await supabase.from('schedules').select('id,child_id,name,kind,days,start_time,end_time,enabled').eq('child_id', child.id).order('start_time');
  return (
    <>
      <PageHeader title="Schedules" description="Set bedtime, school and homework windows when a device should be locked." actions={<ChildSelect items={children} value={child.id} />} />
      <SchedulesManager key={child.id} childId={child.id} childName={child.name} schedules={(data ?? []) as Schedule[]} />
    </>
  );
}
