import { Users } from 'lucide-react';
import { LocationView, type FenceView, type HistoryRow, type KidView } from '@/components/location-view';
import { Card, EmptyState, PageHeader } from '@/components/ui';
import { getChildren, pickChild } from '@/lib/data';
import { requireStaff } from '@/lib/session';
import { createClient } from '@/lib/supabase/server';
import { relativeTime } from '@/lib/utils';

export const metadata = { title: 'Location' };

export default async function LocationPage({ searchParams }: { searchParams: Promise<Record<string, string | undefined>> }) {
  const sp = await searchParams;
  const { ctx } = await requireStaff();
  const supabase = await createClient();
  const children = await getChildren(supabase);
  const selected = pickChild(children, sp.child);
  if (!selected) return (<><PageHeader title="Location" /><Card><EmptyState icon={Users} title="Add a child first" description="Location sharing is switched on per child." /></Card></>);

  const [latest, fences, hist] = await Promise.all([
    supabase.from('latest_child_locations').select('child_id,lat,lng,accuracy_m,recorded_at'),
    supabase.from('geofences').select('id,child_id,name,lat,lng,radius_m,notify_on,enabled').order('created_at'),
    supabase.from('locations').select('id,lat,lng,accuracy_m,recorded_at').eq('child_id', selected.id).order('recorded_at', { ascending: false }).limit(50),
  ]);
  const now = Date.now();
  const last = new Map((latest.data ?? []).map((l) => [l.child_id as string, l]));
  const name = new Map(children.map((c) => [c.id, c.name]));
  const kids: KidView[] = children.map((c) => {
    const l = last.get(c.id);
    return { id: c.id, name: c.name, color: c.color, sharing: c.location_sharing_enabled, last: l ? { lat: l.lat as number, lng: l.lng as number, accuracy: (l.accuracy_m as number | null) ?? null, when: relativeTime(l.recorded_at as string, now) } : null };
  });
  const fenceViews: FenceView[] = (fences.data ?? []).map((f) => ({ id: f.id as string, name: f.name as string, lat: f.lat as number, lng: f.lng as number, radius: f.radius_m as number, enabled: f.enabled as boolean, notifyOn: f.notify_on as 'enter' | 'exit' | 'both', childName: f.child_id ? (name.get(f.child_id as string) ?? null) : null }));
  const history: HistoryRow[] = (hist.data ?? []).map((h) => ({ id: h.id as number, at: h.recorded_at as string, lat: h.lat as number, lng: h.lng as number, accuracy: (h.accuracy_m as number | null) ?? null }));

  return (
    <>
      <PageHeader title="Location" description="See where your children are — only when sharing is on — and set places to be alerted about." />
      <LocationView familyId={ctx.family_id} kids={kids} fences={fenceViews} history={history} selectedId={selected.id} isAdmin={ctx.role === 'admin'} />
    </>
  );
}
