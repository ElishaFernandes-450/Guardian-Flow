'use client';
import dynamic from 'next/dynamic';
import { ExternalLink, MapPin, MapPinOff, Plus, Trash2 } from 'lucide-react';
import { useRouter } from 'next/navigation';
import { useEffect, useRef, useState } from 'react';
import { addGeofenceAction, clearLocationHistoryAction, deleteGeofenceAction, toggleGeofenceAction } from '@/actions/location';
import { setLocationSharingAction } from '@/actions/children';
import type { MapChild, MapFence } from '@/components/location-map';
import { Alert, Avatar, Badge, Button, Card, CardBody, CardHeader, ConfirmDialog, EmptyState, Field, Input, Select, Skeleton, Switch, Table, Td, Th, Tr } from '@/components/ui';
import { LocalTime } from '@/components/local-time';
import { createClient } from '@/lib/supabase/client';
import { useAction } from '@/lib/use-action';

const LocationMap = dynamic(() => import('@/components/location-map'), { ssr: false, loading: () => <Skeleton className="h-[420px] w-full lg:h-[520px]" /> });

export interface KidView { id: string; name: string; color: string; sharing: boolean; last: { lat: number; lng: number; accuracy: number | null; when: string } | null }
export interface FenceView extends MapFence { childName: string | null; notifyOn: 'enter' | 'exit' | 'both' }
export interface HistoryRow { id: number; at: string; lat: number; lng: number; accuracy: number | null }

export function LocationView({ familyId, kids, fences, history, selectedId, isAdmin }: { familyId: string; kids: KidView[]; fences: FenceView[]; history: HistoryRow[]; selectedId: string; isAdmin: boolean }) {
  const router = useRouter();
  const [picking, setPicking] = useState(false);
  const [picked, setPicked] = useState<{ lat: number; lng: number } | null>(null);
  const [form, setForm] = useState({ name: '', radius: '200', childId: 'all', notifyOn: 'both' as 'enter' | 'exit' | 'both', lat: '', lng: '' });
  const [clear, setClear] = useState(false);
  const share = useAction(setLocationSharingAction);
  const toggle = useAction(toggleGeofenceAction);
  const del = useAction(deleteGeofenceAction);
  const add = useAction(addGeofenceAction, { onSuccess: () => { setForm((f) => ({ ...f, name: '', lat: '', lng: '' })); setPicked(null); setPicking(false); } });
  const wipe = useAction(clearLocationHistoryAction, { onSuccess: () => setClear(false) });
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);

  useEffect(() => {
    const supabase = createClient();
    const ch = supabase.channel(`loc:${familyId}`).on('postgres_changes', { event: 'INSERT', schema: 'public', table: 'locations', filter: `family_id=eq.${familyId}` }, () => {
      clearTimeout(timer.current); timer.current = setTimeout(() => router.refresh(), 1500);
    }).subscribe();
    return () => { clearTimeout(timer.current); void supabase.removeChannel(ch); };
  }, [familyId, router]);

  const onPick = (lat: number, lng: number) => { setPicked({ lat, lng }); setForm((f) => ({ ...f, lat: String(lat), lng: String(lng) })); setPicking(false); };
  const mapKids: MapChild[] = kids.filter((k) => k.sharing && k.last).map((k) => ({ id: k.id, name: k.name, color: k.color, lat: k.last!.lat, lng: k.last!.lng, accuracy: k.last!.accuracy, when: k.last!.when }));
  const selected = kids.find((k) => k.id === selectedId);
  const latNum = Number(form.lat), lngNum = Number(form.lng);
  const validPoint = form.lat !== '' && form.lng !== '' && Number.isFinite(latNum) && Number.isFinite(lngNum);

  return (
    <div className="space-y-6">
      <Alert tone="info" title="Location is only collected when you turn it on">Sharing is off by default for every child. When it is on, the child app reports the device’s location to this dashboard. Location history is visible only to your family’s verified parents and guardians, and only the administrator can clear it.</Alert>
      <div className="grid gap-6 xl:grid-cols-[1.7fr_1fr]">
        <Card className="overflow-hidden animate-fade-up">
          <div className="relative">
            <LocationMap kids={mapKids} fences={fences} picked={picked} radius={Math.max(50, Number(form.radius) || 200)} picking={picking} onPick={onPick} />
            {mapKids.length === 0 && (
              <div className="pointer-events-none absolute inset-x-4 top-4 z-[500] rounded-xl border border-border bg-surface/95 px-4 py-3 text-sm shadow-card backdrop-blur">
                <p className="flex items-center gap-2 font-medium"><MapPinOff className="h-4 w-4 text-muted" />No locations to show yet</p>
                <p className="mt-0.5 text-muted">Turn sharing on for a child; their position appears once a linked device reports it.</p>
              </div>
            )}
          </div>
        </Card>

        <Card className="animate-fade-up">
          <CardHeader title="Children" />
          {kids.length === 0 ? <EmptyState icon={MapPin} title="No children" /> : (
            <ul className="divide-y divide-border/60">
              {kids.map((k) => (
                <li key={k.id} className="flex items-center gap-3 px-5 py-4">
                  <Avatar name={k.name} color={k.color} size={40} />
                  <div className="min-w-0 flex-1"><p className="font-medium">{k.name}</p><p className="truncate text-xs text-muted">{!k.sharing ? 'Sharing off' : k.last ? `Updated ${k.last.when}` : 'Waiting for the first location'}</p></div>
                  <Switch label={`Share ${k.name}’s location`} checked={k.sharing} disabled={share.pending} onCheckedChange={(v) => share.run(k.id, v)} />
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <div className="grid gap-6 xl:grid-cols-2">
        <Card className="animate-fade-up">
          <CardHeader title="Places" description="Get an alert when a child arrives at or leaves a place." />
          <CardBody className="border-b border-border/60">
            <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); add.run({ childId: form.childId === 'all' ? null : form.childId, name: form.name, lat: latNum, lng: lngNum, radius: Math.round(Number(form.radius)), notifyOn: form.notifyOn }); }}>
              <div className="grid gap-4 sm:grid-cols-2">
                <Field label="Name" htmlFor="g-name"><Input id="g-name" value={form.name} maxLength={60} onChange={(e) => setForm({ ...form, name: e.target.value })} placeholder="School" required /></Field>
                <Field label="Radius (metres)" htmlFor="g-r"><Input id="g-r" type="number" min={50} max={50000} value={form.radius} onChange={(e) => setForm({ ...form, radius: e.target.value })} required /></Field>
                <Field label="Applies to" htmlFor="g-c"><Select id="g-c" value={form.childId} onChange={(e) => setForm({ ...form, childId: e.target.value })}><option value="all">Every child</option>{kids.map((k) => <option key={k.id} value={k.id}>{k.name}</option>)}</Select></Field>
                <Field label="Alert on" htmlFor="g-n"><Select id="g-n" value={form.notifyOn} onChange={(e) => setForm({ ...form, notifyOn: e.target.value as typeof form.notifyOn })}><option value="both">Arrive and leave</option><option value="enter">Arrive only</option><option value="exit">Leave only</option></Select></Field>
                <Field label="Latitude" htmlFor="g-lat"><Input id="g-lat" inputMode="decimal" value={form.lat} onChange={(e) => { setForm({ ...form, lat: e.target.value }); }} placeholder="19.0760" required /></Field>
                <Field label="Longitude" htmlFor="g-lng"><Input id="g-lng" inputMode="decimal" value={form.lng} onChange={(e) => { setForm({ ...form, lng: e.target.value }); }} placeholder="72.8777" required /></Field>
              </div>
              <div className="flex flex-wrap items-center justify-between gap-2">
                <Button variant={picking ? 'primary' : 'outline'} onClick={() => setPicking((p) => !p)}><MapPin className="h-4 w-4" />{picking ? 'Click the map…' : 'Pick on map'}</Button>
                <Button type="submit" loading={add.pending} disabled={!validPoint || !form.name.trim()}><Plus className="h-4 w-4" />Add place</Button>
              </div>
            </form>
          </CardBody>
          {fences.length === 0 ? <p className="p-5 text-sm text-muted">No places yet.</p> : (
            <ul className="divide-y divide-border/60">
              {fences.map((f) => (
                <li key={f.id} className="flex items-center gap-3 px-5 py-3.5">
                  <div className="min-w-0 flex-1"><p className="font-medium">{f.name}</p><p className="text-xs text-muted">{f.radius} m · {f.childName ?? 'Every child'} · {f.notifyOn === 'both' ? 'arrive & leave' : f.notifyOn === 'enter' ? 'arrive' : 'leave'}</p></div>
                  <Switch label={`${f.name} alerts`} checked={f.enabled} disabled={toggle.pending} onCheckedChange={(v) => toggle.run(f.id, v)} />
                  <Button variant="ghost" size="icon" aria-label={`Delete ${f.name}`} className="text-danger" onClick={() => del.run(f.id)}><Trash2 className="h-4 w-4" /></Button>
                </li>
              ))}
            </ul>
          )}
        </Card>

        <Card className="animate-fade-up">
          <CardHeader title="Location history" description={selected ? `Recent points for ${selected.name}` : undefined}
            action={<div className="flex items-center gap-2"><Select aria-label="Child" value={selectedId} className="w-auto" onChange={(e) => router.replace(`/location?child=${e.target.value}`)}>{kids.map((k) => <option key={k.id} value={k.id}>{k.name}</option>)}</Select>
              {isAdmin && <Button variant="outline" size="sm" onClick={() => setClear(true)} disabled={history.length === 0}>Clear</Button>}</div>} />
          {history.length === 0 ? <EmptyState icon={MapPin} title="No history" description="Points appear here after the child’s device reports its location." /> : (
            <Table>
              <thead><tr><Th>When</Th><Th>Position</Th><Th>Accuracy</Th><Th><span className="sr-only">Open</span></Th></tr></thead>
              <tbody>{history.map((h) => (
                <Tr key={h.id}><Td className="whitespace-nowrap"><LocalTime iso={h.at} /></Td><Td className="tabular-nums text-muted">{h.lat.toFixed(5)}, {h.lng.toFixed(5)}</Td><Td>{h.accuracy ? <Badge>±{Math.round(h.accuracy)} m</Badge> : '—'}</Td>
                  <Td className="text-right"><a className="inline-flex text-primary" aria-label="Open in OpenStreetMap" target="_blank" rel="noopener noreferrer" href={`https://www.openstreetmap.org/?mlat=${h.lat}&mlon=${h.lng}#map=17/${h.lat}/${h.lng}`}><ExternalLink className="h-4 w-4" /></a></Td></Tr>
              ))}</tbody>
            </Table>
          )}
        </Card>
      </div>
      <ConfirmDialog open={clear} onClose={() => setClear(false)} danger title={`Clear ${selected?.name}’s location history?`} description="All stored location points for this child are deleted permanently." confirmLabel="Clear history" loading={wipe.pending} onConfirm={() => selected && wipe.run(selected.id)} />
    </div>
  );
}
