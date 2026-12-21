# Guardian Flow — iPhone apps

Real Swift code, real unit tests, a real CI build for the Simulator, matching the Android apps
closely on the parent side. Not released anywhere — see "The one real blocker" below.

## What's here

- `Packages/GFCore` — a Swift package mirroring Android's `core` + parent-side `Backend.kt`
  logic: pairing rules, the Supabase client (sessions, refresh-on-401, error text), child
  pairing/redeem, app-lock PIN rules (weak-PIN/lockout/PBKDF2 hashing), a family data export
  builder, and the full parent-side feature set below. 98 unit tests against a scripted
  fake network — no real network calls in tests.
- `GuardianFlowParent` — the parent app. A compulsory first-run setup wizard right after sign-in
  (app PIN, Face ID/Touch ID where the phone has it, choosing the lock timeout, and an honest
  note on what the iPhone Kids app can and can't do yet) — mirrors Android's own setup wizard, so
  nobody can skip securing the app. Then: account creation, sign-in, forgot password, two-step
  login (TOTP), change password, family/children, adding a phone (code + QR + PIN approval),
  deleting a child (and their phone/records), and per-child: lock/bonus time/daily limit/location
  sharing, rename or remove a phone, screen time (chart + per-app), the activity log, per-app
  rules (block/limit/allow), the full weekly schedule/downtime/school-hours/web-filter/emergency
  contacts, lock screen settings (emergency-calling-only vs unlimited apps), a child's last known
  location (with Open in Maps), live screen (watch the child's screen), a parent access code for a
  one-off unlock, family members/invites (invite a parent or admin, see the invite code to send
  on Share/Copy, admin-only invite/remove/role-change), naming a new family or joining one with
  an invite code, an Alerts bell with the family's notices, signed-in sessions
  (with sign-out-everywhere), and phone-unlock (TOTP) recovery setup. Also:
  a Security settings screen (automatic lock timeout, lock-on-leave, Face ID/Touch ID, app PIN),
  an app-lock screen gating the whole app when it's backgrounded or left idle, a one-time welcome
  carousel, a boot screen and a not-connected notice (for a misconfigured build), downloading a
  copy of the family's data, and deleting the account. A device-watch check (`DeviceWatch.swift`)
  looks for a child's phone going quiet or reporting a switch turned off and raises a local
  notification, the same two warning signs Android's `DeviceWatchWorker` checks — but **unlike
  Android, iOS gives this no fixed schedule**: it runs reliably when the app is opened, and only
  at iOS's own discretion (often much less often than every 15 minutes, sometimes not at all)
  while the app is closed, since that needs a paid Apple Developer account and push notifications
  to do properly, which is out of scope for now (see "The one real blocker" below).
- `GuardianFlowChild` — the kids app. Pairing only so far: type the code, or scan the QR code
  shown on the parent's screen (falls back to typing if there's no camera or the permission is
  declined), wait for parent approval, and an honest privacy notice. Once linked, it resumes
  straight back to its "you're all set" screen on relaunch instead of asking to re-link, and sends
  a heartbeat (battery level, app/OS version, no permission switches yet) so the parent's device
  list can show Online/Last seen/battery for an iOS Kids phone — reliably while the app is open,
  best-effort in the background (same honest limit as the Parent app's device-watch check, below).
  No enforcement yet — see below.
- `project.yml` — read by [XcodeGen](https://github.com/yonaskolb/XcodeGen) to generate
  `Guardian-Flow.xcodeproj`. The generated project is not committed to git (same idea as not
  committing Android's Gradle build output) — CI regenerates it on every run.
- `../.github/workflows/ios-apps.yml` — builds both apps for the iOS **Simulator** and runs the
  GFCore tests. No code signing, no Apple Developer account needed for this.

## What's on hold: Kids-app enforcement

The Kids app does not lock the phone, block or limit apps, or collect the activity log yet.
Android does this with its own Accessibility Service; iOS has no equivalent — the only real path
is Apple's **Family Controls** system (Screen Time API: FamilyControls, ManagedSettings,
DeviceActivity), and that has two requirements that are outside what code alone can solve:

1. The child's iPhone has to be in the parent's **Apple Family Sharing** group, with Apple's own
   parent/guardian approval flow on the child's device — Guardian Flow's own QR/PIN pairing
   doesn't satisfy this part; it's a separate, Apple-controlled link.
2. **Publishing** the app (even privately, not just a Simulator build) needs a request to Apple
   for the `com.apple.developer.family-controls` (Distribution) entitlement. Approval time
   varies from days to over a month and isn't guaranteed.

Decision (2026-12-19): hold off on building this until there's a plan for Family Sharing +
the Apple approval request. Everything else keeps being built in the meantime.

## The one real blocker for a real device: getting a build onto an actual iPhone

A Simulator build (what CI does today) needs no Apple account at all. Getting a build running
on a real, physical iPhone does — one of:
- An Apple Developer account ($99/year), which lets CI sign builds for real devices and
  (eventually) TestFlight, or
- A Mac with Xcode, with the iPhone plugged in directly — free, but each install only lasts
  about 7 days before it needs reinstalling from that same Mac.

Nothing past this README depends on that decision — it only matters once there's a build
someone actually wants to run on a phone rather than just verify compiles.
