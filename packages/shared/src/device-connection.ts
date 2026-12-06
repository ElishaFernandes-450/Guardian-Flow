/**
 * Device-connection rules shared by the web dashboard, the parent app and the child app.
 * Pure TypeScript, no dependencies. The SQL function public.device_connection_state()
 * uses the same thresholds; keep them in sync (covered by tests on both sides).
 */

/** Android WorkManager cannot run more often than every 15 min and iOS gives no guarantee. */
export const ONLINE_WITHIN_MS = 30 * 60_000;
export const DELAYED_WITHIN_MS = 6 * 3_600_000;
export const PAIRING_CODE_LENGTH = 10;
export const PAIRING_URI_PREFIX = 'guardianflow://pair';

export type DeviceStatus = 'pending' | 'active' | 'revoked';
export type ConnectionState = 'pending' | 'online' | 'delayed' | 'offline' | 'removed';

export function deriveConnectionState(status: DeviceStatus, lastSeenIso: string | null, now: number = Date.now()): ConnectionState {
  if (status === 'pending') return 'pending';
  if (status === 'revoked') return 'removed';
  if (!lastSeenIso) return 'offline';
  const age = now - new Date(lastSeenIso).getTime();
  if (Number.isNaN(age)) return 'offline';
  if (age <= ONLINE_WITHIN_MS) return 'online';
  if (age <= DELAYED_WITHIN_MS) return 'delayed';
  return 'offline';
}

/** Same normalisation as the database: strip separators, upper-case, O->0, I/L->1. */
export function normalizePairingCode(input: string): string {
  return input.replace(/[^A-Za-z0-9]/g, '').toUpperCase().replace(/O/g, '0').replace(/[IL]/g, '1');
}

export function formatPairingCode(code: string): string {
  return `${code.slice(0, 5)}-${code.slice(5)}`;
}

/** The text encoded in the QR code. It carries only the one-time code, nothing about the family. */
export function buildPairingUri(code: string): string {
  return `${PAIRING_URI_PREFIX}?code=${encodeURIComponent(normalizePairingCode(code))}`;
}

/** Accepts a scanned QR payload or a typed code. Returns the normalised code, or null if it cannot be one. */
export function parsePairingInput(input: string): string | null {
  const text = input.trim();
  let raw = text;
  if (/^[a-z][a-z0-9+.-]*:/i.test(text)) {
    if (!text.toLowerCase().startsWith(PAIRING_URI_PREFIX)) return null;
    const q = text.indexOf('?');
    if (q < 0) return null;
    const value = new URLSearchParams(text.slice(q + 1)).get('code');
    if (!value) return null;
    raw = value;
  }
  const code = normalizePairingCode(raw);
  return code.length === PAIRING_CODE_LENGTH ? code : null;
}

export type SettingsSync = 'applied' | 'behind' | 'unknown' | 'unreachable';

/**
 * Whether the device has confirmed it holds the parent's latest settings.
 * 'applied' is only ever returned when the device itself reported the current version.
 */
export function settingsSyncStatus(settingsVersion: number, appliedVersion: number | null, state: ConnectionState): SettingsSync {
  if (state === 'pending' || state === 'removed') return 'unknown';
  if (appliedVersion === null) return state === 'offline' ? 'unreachable' : 'unknown';
  if (appliedVersion >= settingsVersion) return 'applied';
  return state === 'offline' ? 'unreachable' : 'behind';
}

export const PERMISSION_LABELS: Record<string, string> = {
  usage_access: 'Usage access (needed to measure screen time)',
  accessibility: 'Accessibility service (needed to block apps on Android)',
  notifications: 'Notifications',
  location: 'Location',
  location_background: 'Background location',
  family_controls: 'Screen Time authorization (iOS)',
  vpn: 'Web-filter VPN',
};

/** Permissions the device itself reported as NOT granted. Missing keys are unknown, not denied. */
export function deniedPermissions(perms: Record<string, unknown> | null | undefined): string[] {
  if (!perms) return [];
  return Object.entries(perms).filter(([, v]) => v === false).map(([k]) => PERMISSION_LABELS[k] ?? k);
}

/** After a device is confirmed it has this long to send its initial app list (same value as the database). */
export const INVENTORY_WINDOW_MS = 10 * 60_000;
export type InventoryState = 'pending' | 'complete' | 'overdue';

/** Mirrors public.device_inventory_state(): complete once finalised, otherwise pending for 10 minutes after confirmation, then overdue. */
export function deriveInventoryState(confirmedIso: string | null, finalizedIso: string | null, now: number = Date.now()): InventoryState {
  if (finalizedIso) return 'complete';
  if (!confirmedIso) return 'pending';
  const confirmed = new Date(confirmedIso).getTime();
  if (Number.isNaN(confirmed)) return 'pending';
  return now <= confirmed + INVENTORY_WINDOW_MS ? 'pending' : 'overdue';
}

/** Seconds left on a pending pairing request (0 once expired or if the time is missing/invalid). */
export function pairingSecondsLeft(expiresIso: string | null, now: number = Date.now()): number {
  if (!expiresIso) return 0;
  const t = new Date(expiresIso).getTime();
  if (Number.isNaN(t)) return 0;
  return Math.max(0, Math.floor((t - now) / 1000));
}
