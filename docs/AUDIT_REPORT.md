# Guardian Flow — Integration Audit (2026-12-05)

Only things that were actually run or inspected are marked "verified". Nothing here has been tested on a physical Android or iOS device, and no authenticated page has been exercised against a live backend.

## 1. What exists
| Area | State |
|---|---|
| Supabase backend (6 migrations: schema, RLS, RPCs, plan seeds, function privileges, device connection) | Written; applied to a scratch PostgreSQL 16 only |
| Parent web dashboard (Next.js 15, 11 pages + auth/setup flows) | Written; builds |
| Shared TypeScript package (`packages/shared`: connection state, QR payload, sync status) | Written; 6 unit tests pass |
| **Parent mobile app** | **Not started** |
| **Child mobile app** (pairing, usage collection, enforcement, location, FCM) | **Not started** |
| Guardian AI, screen-time engine, native Android/iOS modules | Not started |

Web and mobile therefore do not yet "share a backend" in practice: only the web app talks to the backend today.

## 2. Verified (run in this audit)
- `tsc --noEmit` clean; `next build` succeeds; secret scan clean; new `lint:use-server` check passes.
- Database: **257 PASS** assertions in three suites (security/RBAC/isolation, device connection, web write paths). Every public table has RLS; no table or function is reachable by `anon`; every SECURITY DEFINER function pins `search_path`; `pairing_attempts` has RLS with no policy on purpose (no client access).
- Static cross-check: all 45 `select(...)` column lists in the web code exist in the schema; every `.from()` table and every `rpc()` exists and is granted to `authenticated`; every internal link/redirect target maps to a real route.
- Browser run (Chrome, 1280px and 390px): login, register and forgot-password render with no horizontal overflow and no console errors.
- Each write the dashboard issues (child, app rule upsert, web-filter upsert/insert, schedule, geofence, device command, preferences, profile, family) was replayed as SQL under RLS as a parent: all succeed; a child device and another family are refused.

## 3. Bugs found and fixed
1. **Sign-in and registration were broken at runtime** though the build passed: `actions/auth.ts` exported a non-function from a `"use server"` file, so the server rejected every auth action and the form showed "Network error". Fixed (schema moved to `lib/password.ts`); `npm run lint:use-server` now guards it and was shown to fail on the original bug.
2. **Misleading login error**: an unreachable auth service said "Incorrect e-mail or password". Now only a real credentials rejection says that.
3. Earlier: an internal purge function was executable by signed-in users (fixed in migration 0005); family deletion FK ordering.

## 4. Partial / not verified
- **Device connection**: database side done and tested (on-device confirmation with PIN, decline, expiry, heartbeat, last sync, offline detection, reconnection, plan limits). **The web UI does not show it yet** (no QR, pending state, last-sync, reconnect button) — `children-manager.tsx` still shows the old flow. `redeem_pairing_code` now creates a *pending* device, so the old "enter the code and it links" behaviour no longer exists, by design.
- Authenticated pages (dashboard, analytics, etc.) have been type-checked and built but never rendered with data.
- Realtime subscriptions, e-mail verification/recovery, invite flow, and session listing (`auth.sessions`) need a live Supabase project.
- Screen-time, app and website rules, schedules, geofences: stored and displayed; **nothing enforces them** until a child app exists. The UI says so.
- Notifications: in-app only. Device-offline detection exists as a SQL function and needs a scheduler (`pg_cron`).
- Subscription: only downgrade to Free works; prices are placeholders; no payment provider.

## 5. Security findings
- No CSP header yet. No CAPTCHA. Rate limiting relies on Supabase settings that must be configured.
- Anonymous child-device sign-ins must be enabled in Supabase; without captcha/rate limits they can be created in bulk.
- Password policy (12+ chars) is enforced by the app's action but `signUp` is a public endpoint: the same minimum must be set in the Supabase project.
- No automated end-to-end test of the Next.js server actions against a real Auth service.
- No favicon (one 404 on a page load was seen once; cause not confirmed).

## 6. Required configuration (current Supabase design)
`NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY`, `NEXT_PUBLIC_SITE_URL`; Supabase dashboard: confirm-email on, anonymous sign-ins on, redirect URLs, password length, email templates using `/auth/confirm`, SMTP, `pg_cron` for offline detection.

## 7. Requests received but NOT built
Screen-time engine and Android/iOS research, app/website management sync, location-consent and notification delivery, Guardian AI, parent/child mobile apps, device-connection UI. These are queued; see the Firebase plan before they proceed, because the backend decision affects all of them.
