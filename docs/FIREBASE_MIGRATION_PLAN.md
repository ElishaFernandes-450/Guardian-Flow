# Firebase migration plan (proposal — nothing has been changed yet)

## 1. Finding: Supabase is fully integrated
Supabase is not incidental; it is the backend. Concretely: Postgres schema + RLS + 25 RPC functions + triggers (`supabase/migrations`), `@supabase/ssr` auth in the web app (middleware, server actions, realtime in 2 components), SQL test harness. **No Firebase code exists.** Nothing is deployed anywhere; there is no production data, so there is nothing to migrate in the data sense — this is a port, not a data move.

## 2. Verified facts that shape the design
- Cloudflare now treats the OpenNext adapter (`@opennextjs/cloudflare`, Workers runtime) as the preferred way to run Next.js on its platform, instead of Next on Pages (Cloudflare blog; Pages deploy guide points to the same adapter). Static-only Pages is not suitable for this app (Server Actions, middleware). Whether your existing "Pages" project can host it, or it must be a Workers project in the same Cloudflare account, is to be confirmed at setup.
- The Firebase Admin SDK depends on Node APIs that Workers lacks (community reports; not tested here). Firebase's own docs allow verifying ID tokens with a third-party JWT library, and a Workers-compatible library exists (`firebase-auth-cloudflare-workers`, uses jose). So: **verify tokens in Workers; do privileged writes in Firebase Cloud Functions**, not in the Worker.

## 3. Mapping
| Today (Supabase) | Firebase equivalent | Consequence |
|---|---|---|
| Auth, e-mail verification, recovery | Firebase Authentication | Equivalent. Roles/family as **custom claims** set by a Cloud Function |
| Anonymous child-device sessions | Firebase anonymous auth + custom claims after pairing | Equivalent |
| Postgres tables, FKs, unique, CHECK | Firestore collections under `families/{id}/…` | **No FKs/uniques/checks**: use doc-ID uniqueness, transactions, rules, Functions |
| RLS policies | Firestore Security Rules | Different model; field-level update limits possible; no column grants; cross-doc rules cost reads |
| SECURITY DEFINER RPCs (pairing, invites, limits, deletion) | Callable Cloud Functions (Admin SDK) | Rewrite; requires the **Blaze (pay-as-you-go) plan** |
| Triggers (audit, settings version, cleanup) | Firestore-triggered Functions | Rewrite |
| `daily_screen_time`, joins, views | Pre-aggregated docs or Firestore aggregation queries | Redesign reports |
| Realtime `postgres_changes` | `onSnapshot` | Simpler |
| `auth.sessions` listing | Not available (only revoke-all refresh tokens) | **Feature regression**: per-session sign-out becomes "sign out everywhere" |
| 257 SQL assertions | Rules tests with the Firebase Emulator (needs Java + firebase-tools) | Must be rewritten and re-run |
| — | **FCM** for push (web VAPID, Android, iOS via APNs key) | New; iOS needs an Apple Developer account |
| — | **Storage** | Not required by any current feature; add only if needed (e.g. data export) |
| — | **Cloudflare Worker** for Guardian AI `/api/guardian-ai` | AI key as a Worker secret; verifies Firebase ID token; enforces topic restriction server-side |

## 4. Risks (honest)
1. The tested SQL layer (the strongest asset) is discarded; security guarantees must be re-proven in a different model. Firestore rules are easier to get subtly wrong than RLS + constraints.
2. Billing shape changes: reads/writes are metered. Location and usage telemetry are write-heavy; needs TTL policies and batching.
3. Blaze plan required for Functions (and outbound calls).
4. Per-session management regression (above).
5. Two backends during transition increases complexity: keep Supabase untouched until parity.

## 5. Phased plan (each phase has an exit test; Supabase code stays until Phase 5)
0. **Decisions** (below). Create the Firebase project, Emulator suite, GitHub Actions, secrets policy.
1. **Data model + rules**: collections, composite-key doc IDs, rules, **rules unit tests re-implementing the isolation suite** (cross-family, child, unverified, pairing). Exit: equivalent assertions pass on the emulator.
2. **Functions**: pairing (request → on-device confirm → claims), heartbeat, invites, plan limits, deletion cascade, audit, offline detection (scheduled), FCM dispatch honouring preferences. Exit: emulator tests.
3. **Web port behind a backend adapter** (auth, data access, realtime); Worker token verification; OpenNext build on Cloudflare. Exit: same pages, build, browser smoke tests.
4. **Guardian AI Worker** and mobile apps target Firebase from day one.
5. Remove Supabase code only after Phase 3 parity is verified.

## 6. Secrets policy
Never in GitHub or frontend: Firebase service-account JSON, AI API key, Cloudflare API token. Web config values (`apiKey`, `projectId`, …) are public identifiers by design. Use `wrangler secret put`, Firebase Functions secrets, and GitHub Actions secrets; add secret scanning to CI (the existing `lint:secrets` pattern extends to service-account JSON).

## 7. Decisions needed from you before any change
1. Approve the **Blaze plan** (required for Cloud Functions).
2. Accept the **per-session sign-out regression**, or tell me it is a blocker.
3. Confirm **Workers (OpenNext) hosting** in the Cloudflare account, vs. insisting on Pages specifically.
4. Confirm **you want to discard the Supabase SQL layer** after parity, rather than keep Supabase for the database and use Firebase only for Auth/FCM (a hybrid is possible and cheaper to build, but splits identity and data across two vendors).
5. Apple Developer account availability (needed for iOS push and Screen Time entitlements).
