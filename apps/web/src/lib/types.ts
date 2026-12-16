// Row types mirroring supabase/migrations. Regenerate with `supabase gen types typescript` when the schema changes.
export type FamilyRole = 'admin' | 'parent' | 'child';

export interface MyContext {
  user_id: string;
  email: string | null;
  email_verified: boolean;
  is_anonymous: boolean;
  display_name: string | null;
  role: FamilyRole | null;
  family_id: string | null;
  family_name: string | null;
  child_id: string | null;
}
export interface Family { id: string; name: string; timezone: string; created_at: string }
export type NewAppPolicy = 'require_approval' | 'allow' | 'block_installs';
export interface Child {
  id: string; family_id: string; name: string; birth_date: string | null; color: string;
  location_sharing_enabled: boolean; daily_limit_minutes: number | null; created_at: string;
  new_app_policy: NewAppPolicy;
}
export interface Device {
  id: string; family_id: string; child_id: string; name: string; platform: 'android' | 'ios';
  model: string | null; os_version: string | null; app_version: string | null;
  status: 'pending' | 'active' | 'revoked'; battery_level: number | null; last_seen_at: string | null;
  linked_at: string; revoked_at: string | null;
  pairing_pin: string | null; approved_at: string | null; pending_expires_at: string | null; confirmed_at: string | null; inventory_finalized_at: string | null;
}
export interface DeviceCommand {
  id: string; device_id: string; child_id: string; command: 'lock' | 'unlock';
  status: 'pending' | 'delivered' | 'completed' | 'failed' | 'expired'; created_at: string;
}
export interface PairingCode { id: string; child_id: string; expires_at: string; redeemed_at: string | null; created_at: string }
export interface InstalledApp { id: string; child_id: string; device_id: string; package_id: string; name: string; category: string; last_seen_at: string; baseline: boolean; uninstalled_at: string | null }
export interface AppRule {
  id: string; child_id: string; package_id: string; app_name: string; category: string;
  rule: 'allow' | 'block' | 'limit'; daily_limit_minutes: number | null;
}
export interface UsageRow { child_id: string; device_id: string; usage_date: string; package_id: string; app_name: string; category: string; seconds: number }
export interface DailyScreenTime { child_id: string; usage_date: string; seconds: number }
export interface WebFilterSettings { child_id: string; mode: 'blocklist' | 'allowlist'; safe_search: boolean; blocked_categories: string[] }
export interface WebFilterRule { id: string; child_id: string | null; domain: string; action: 'allow' | 'block'; created_at: string }
export interface Schedule {
  id: string; child_id: string; name: string; kind: 'bedtime' | 'school' | 'homework' | 'custom';
  days: number[]; start_time: string; end_time: string; enabled: boolean;
}
export interface LocationPoint { id: number; child_id: string; device_id: string; lat: number; lng: number; accuracy_m: number | null; recorded_at: string }
export interface Geofence { id: string; child_id: string | null; name: string; lat: number; lng: number; radius_m: number; notify_on: 'enter' | 'exit' | 'both'; enabled: boolean }
export interface AppNotification {
  id: string; child_id: string | null; device_id: string | null; type: string;
  severity: 'info' | 'warning' | 'critical'; title: string; body: string | null; created_at: string;
}
export interface NotificationPrefs { limit_reached: boolean; blocked_attempt: boolean; geofence: boolean; device_offline: boolean; device_events: boolean }
export interface FamilyMember { user_id: string; role: FamilyRole; created_at: string }
export interface Profile { id: string; display_name: string; timezone: string }
export interface FamilyInvite { id: string; email: string; role: FamilyRole; expires_at: string; accepted_at: string | null; revoked_at: string | null; created_at: string }
export interface Plan {
  id: string; name: string; description: string | null; price_monthly: number | null; currency: string;
  max_children: number; max_devices: number; max_adults: number; features: string[]; sort_order: number;
}
export interface Subscription { family_id: string; plan_id: string; status: string; current_period_end: string | null; provider: string | null }
export interface AuditEntry { id: number; actor_id: string | null; action: string; entity: string | null; metadata: Record<string, unknown>; created_at: string }
export interface SessionRow { id: string; created_at: string; updated_at: string; user_agent: string | null; ip: string | null; is_current: boolean }
