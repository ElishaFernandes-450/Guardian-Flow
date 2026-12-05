import type { NotificationPrefs } from '@/lib/types';

/** Which notification `type` values each preference toggle controls. */
export const PREF_TYPES: Record<keyof NotificationPrefs, string[]> = {
  limit_reached: ['limit_reached'],
  blocked_attempt: ['blocked_attempt'],
  geofence: ['geofence_enter', 'geofence_exit'],
  device_offline: ['device_offline'],
  device_events: ['device_event', 'device_linked'],
};
export const PREF_LABELS: Record<keyof NotificationPrefs, { title: string; description: string }> = {
  limit_reached: { title: 'Screen-time limit reached', description: 'A child has used up a daily or per-app limit.' },
  blocked_attempt: { title: 'Blocked app or site attempts', description: 'A child tried to open something you blocked.' },
  geofence: { title: 'Places (geofences)', description: 'A child arrived at or left a place you set up.' },
  device_offline: { title: 'Device offline', description: 'A linked device has stopped checking in.' },
  device_events: { title: 'Device events', description: 'New devices linked, battery warnings and other device news.' },
};
export const DEFAULT_PREFS: NotificationPrefs = { limit_reached: true, blocked_attempt: true, geofence: true, device_offline: true, device_events: true };

export function allowedTypes(prefs: NotificationPrefs): string[] {
  return (Object.keys(PREF_TYPES) as (keyof NotificationPrefs)[]).filter((k) => prefs[k]).flatMap((k) => PREF_TYPES[k]);
}
export const TYPE_LABELS: Record<string, string> = {
  limit_reached: 'Limit reached', blocked_attempt: 'Blocked attempt', geofence_enter: 'Arrived', geofence_exit: 'Left',
  device_offline: 'Device offline', device_event: 'Device', device_linked: 'Device linked',
};
