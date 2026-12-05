# Guardian Flow — Architecture

Status legend: **BUILT** (in this repo, tested as noted) · **PLANNED** (designed, not built).

## 1. System overview
| Component | Tech | Status |
|---|---|---|
| Shared backend | Supabase: Auth, Postgres + RLS, Realtime; all logic in SQL/RPC | BUILT, 166-assertion SQL suite passes on PG16 |
| Parent web dashboard | Next.js 15 (App Router, Server Actions), TS strict | BUILT, builds; not exercised against a live Supabase project |
| Parent mobile app | React Native (Expo) | PLANNED |
| Child mobile app | React Native + native modules | PLANNED |
| Billing / email / push | Edge Functions + provider | PLANNED |

No service-role key exists anywhere in the web app. Privileged operations are SECURITY DEFINER RPCs with `search_path=''`, an explicit EXECUTE allow-list (migration 0005), and RLS on every table. `npm run lint:secrets` guards the repo.

## 2. Database schema (supabase/migrations)
0001 tables · 0002 helpers, triggers, RLS · 0003 RPCs · 0004 plan seeds · 0005 function privileges.
Core: profiles, families, family_members (admin|parent|child), children, devices, device_pairing_codes (hashed), pairing_attempts, family_invites (hashed), installed_apps, app_rules, app_usage_daily, web_filter_settings/rules, schedules, locations, geofences, notifications (+reads, prefs), device_commands, subscription_plans, subscriptions, audit_log.
Tenant integrity uses composite FKs (child_id, family_id) and (device_id, family_id, child_id); family_id is immutable.

## 3. Auth & roles
- Adults: email+password, confirmation required (`is_verified_user()` gates all RLS), recovery via `/auth/confirm`.
- One family per user. Admin: everything incl. members, billing, deletion. Parent: manage children/rules; no members/billing. Child: a paired device only.
- Child devices use Supabase anonymous sessions bound to a `devices` row; they read only their own child's config and write only their own telemetry; location only if sharing is enabled.
- Sessions: `list_my_sessions` / `revoke_my_session`, signOut scopes. Account deletion: `delete_my_account`, `delete_family`.

## 4. API structure
Web uses Server Actions (zod-validated) → Supabase RPC/table calls under the user's JWT. RPCs: create_pairing_code, redeem_pairing_code, revoke_device, create_my_family, create/revoke/accept_family_invite, set_member_role, remove_member, leave_family, list/revoke sessions, delete_my_account, delete_family, switch_to_free_plan, mark_all_notifications_read, get_my_context.

## 5. Parent ↔ child communication
1. Parent generates a 10-char code (15 min, single-use, hashed, brute-force limited).
2. Child app signs in anonymously and calls `redeem_pairing_code` → device row + child membership.
3. Parent → child: rows (app_rules, schedules, web filters, geofences) the child app reads and subscribes to; immediate actions via `device_commands` (lock/unlock) over Realtime.
4. Child → parent: usage, installed apps, locations, battery, notifications inserted under RLS; the dashboard receives them via Realtime.
**Not yet functional end-to-end until the child app exists.**

### 5a. App-restriction rules in the database (migration 0007)
- **Commands expire**: each lock/unlock gets `expires_at` (10 minutes by default, 1 hour at most). A phone cannot see or start an expired pending command; one it already took may still be reported on for 1 hour after expiry. A sweep marks them expired (every minute if `pg_cron` is on).
- **Usage cannot go backwards or run ahead of real time**: totals never fall, growth is limited to elapsed time (+60 s) and to the time since local midnight (+60 s); new rows must be dated within the last 14 days in the family timezone, using the server clock.
- **New apps**: `children.new_app_policy` (`require_approval` default, `allow`, `block_installs`). The phone sends its full app list once (`submit_initial_inventory`, with a fingerprint, within 10 minutes of pairing); the server locks it. Apps in it are "present at pairing" (allowed, flagged for review). An app reported later is new, and the server sets its first-seen time. `app_effective_policy()` reports the result.
- **Protected apps**: `reserved_packages` (36 entries: emergency, telephony, Guardian Flow apps, system core). Block/Limit on them is refused (`package_protected`). This list is a minimum: the phone must also exempt its home screen, default dialer, keyboard and accessibility services, because Android's public API cannot list role holders.
- **Settings version** also rises for timezone, new-app policy and family-wide web rules. Devices cannot delete installed-app rows; they mark an app uninstalled.
- Rollback: `supabase/rollback/0007_rollback.sql` (loses data stored only by 0007). None of this is enforced on a phone until the child app exists and is tested on a real device.

## 6. Android / iOS limitations
- Android: usage via UsageStatsManager (special access), blocking via Accessibility/overlay or VPN-based filtering, device admin for lock; Play policy review for accessibility and background location.
- iOS: no arbitrary app monitoring; requires Screen Time APIs (FamilyControls/DeviceActivity/ManagedSettings) with Apple's entitlement approval; per-app usage detail is privacy-limited; background location is throttled; web filtering via Screen Time or a Network Extension.
- Rules and filters are stored and shown by the dashboard but only enforced once the child apps implement them.

## 7. Required Supabase project settings
Confirm email ON; Anonymous sign-ins ON (with captcha); minimum password length ≥12 + complexity (signUp is public); redirect URLs and Site URL; email templates linking to `/auth/confirm?token_hash={{ .TokenHash }}&type=…`; rate limits; custom SMTP.

## 8. Known gaps / hardening
Email and push delivery not implemented (invite links copied manually); payments not wired (plan prices are placeholders; only downgrade to Free works); no CSP yet; Supabase types not generated; realtime and email flows untested live; no E2E tests.

## 9. Roadmap
1. Apply migrations to a Supabase project, enable settings, run E2E tests on the dashboard.
2. Child app (Android first): pairing, usage sync, rule enforcement, location.
3. Parent mobile app (shared TS packages).
4. Edge Functions: email/push notifications, billing webhook.
5. iOS child app with Screen Time entitlements; CSP, audits, store review.
