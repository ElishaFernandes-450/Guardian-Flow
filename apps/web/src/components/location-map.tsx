'use client';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { useEffect } from 'react';
import { Circle, MapContainer, Marker, Popup, TileLayer, useMap, useMapEvents } from 'react-leaflet';

export interface MapChild { id: string; name: string; color: string; lat: number; lng: number; accuracy: number | null; when: string }
export interface MapFence { id: string; name: string; lat: number; lng: number; radius: number; enabled: boolean }

const pin = (color: string, label: string) => L.divIcon({
  className: '',
  html: `<span class="gf-pulse" style="display:flex;align-items:center;justify-content:center;width:34px;height:34px;border-radius:50%;background:${color};border:3px solid #fff;color:#fff;font:600 13px system-ui;box-shadow:0 2px 8px rgba(0,0,0,.35)">${label}</span>`,
  iconSize: [34, 34], iconAnchor: [17, 17], popupAnchor: [0, -18],
});
const esc = (s: string) => s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]!));

function Fit({ points }: { points: [number, number][] }) {
  const map = useMap();
  const key = points.map((p) => p.join(',')).join('|');
  useEffect(() => {
    if (points.length === 0) return;
    if (points.length === 1) map.setView(points[0]!, 15, { animate: true });
    else map.fitBounds(L.latLngBounds(points), { padding: [48, 48], maxZoom: 16, animate: true });
  }, [key]); // eslint-disable-line react-hooks/exhaustive-deps
  return null;
}
function Picker({ onPick, active }: { onPick: (lat: number, lng: number) => void; active: boolean }) {
  useMapEvents({ click(e) { if (active) onPick(Number(e.latlng.lat.toFixed(6)), Number(e.latlng.lng.toFixed(6))); } });
  const map = useMap();
  useEffect(() => { map.getContainer().style.cursor = active ? 'crosshair' : ''; }, [active, map]);
  return null;
}

export default function LocationMap({ kids, fences, picked, radius, picking, onPick }: {
  kids: MapChild[]; fences: MapFence[]; picked: { lat: number; lng: number } | null; radius: number; picking: boolean; onPick: (lat: number, lng: number) => void;
}) {
  const pts: [number, number][] = [...kids.map((k) => [k.lat, k.lng] as [number, number])];
  if (pts.length === 0) fences.forEach((f) => pts.push([f.lat, f.lng]));
  return (
    <MapContainer center={pts[0] ?? [20, 0]} zoom={pts.length ? 14 : 2} scrollWheelZoom className="h-[420px] w-full rounded-2xl lg:h-[520px]" aria-label="Map of children’s last known locations">
      <TileLayer attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors' url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png" maxZoom={19} />
      <Fit points={pts} />
      <Picker onPick={onPick} active={picking} />
      {fences.map((f) => <Circle key={f.id} center={[f.lat, f.lng]} radius={f.radius} pathOptions={{ color: f.enabled ? '#14b8a6' : '#94a3b8', fillOpacity: 0.12, weight: 2, dashArray: f.enabled ? undefined : '6 6' }}><Popup>{esc(f.name)} · {f.radius} m</Popup></Circle>)}
      {picked && <Circle center={[picked.lat, picked.lng]} radius={radius} pathOptions={{ color: '#f59e0b', fillOpacity: 0.18, weight: 2, dashArray: '4 4' }} />}
      {kids.map((k) => (
        <span key={k.id}>
          {k.accuracy ? <Circle center={[k.lat, k.lng]} radius={k.accuracy} pathOptions={{ color: k.color, fillOpacity: 0.08, weight: 1 }} /> : null}
          <Marker position={[k.lat, k.lng]} icon={pin(k.color, esc(k.name.slice(0, 1).toUpperCase()))}><Popup><strong>{esc(k.name)}</strong><br />{esc(k.when)}{k.accuracy ? <><br />±{Math.round(k.accuracy)} m</> : null}</Popup></Marker>
        </span>
      ))}
    </MapContainer>
  );
}
