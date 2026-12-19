# Guardian Flow — iPhone apps (early skeleton)

This is a starting skeleton, not the finished iOS apps. It proves the pipeline works end to
end — real Swift code, real unit tests, a real CI build for the Simulator — but it is nowhere
near matching the Android apps yet.

## What's here
- `Packages/GFCore` — a Swift package with the same pure rules as Android's `core` module:
  pairing codes (`PairingRules`), friendly error text (`ErrorText`), and the two public server
  settings (`SupabaseConfig`). Has unit tests mirroring Android's `PairingRulesTest`.
- `GuardianFlowParent` — the parent app. Right now: one screen that shows whether it's
  connected to the server. No sign-in, no adding a child's phone, no controls yet.
- `GuardianFlowChild` — the kids app. Right now: one screen to type in a pairing code (no
  camera/QR scanning yet). Not actually wired up to the server yet.
- `project.yml` — read by [XcodeGen](https://github.com/yonaskolb/XcodeGen) to generate
  `Guardian-Flow.xcodeproj`. The generated project is not committed to git (same idea as not
  committing Android's Gradle build output) — CI regenerates it on every run.
- `../.github/workflows/ios-apps.yml` — builds both apps for the iOS **Simulator** and runs the
  GFCore tests. No code signing, no Apple Developer account needed for this.

## What's not here yet
Everything else: real sign-in, the actual pairing/add-a-phone flow talking to Supabase, the
parent control screens (bonus time, limits, schedules, location, live screen, etc.), and on the
Kids app side: QR scanning, enforcement, the lock screen, activity log. iOS has its own rules
for what a parental-control app is allowed to do (Apple's Screen Time / Family Controls
framework is the realistic path for a lot of this, separate from anything Android-specific),
so each of those needs its own look before being built, not a straight copy of the Android code.

## The one real blocker: getting a build onto an actual iPhone
A Simulator build (what CI does today) needs no Apple account at all. Getting a build running
on a real, physical iPhone does — one of:
- An Apple Developer account ($99/year), which lets CI sign builds for real devices and
  (eventually) TestFlight, or
- A Mac with Xcode, with the iPhone plugged in directly — free, but each install only lasts
  about 7 days before it needs reinstalling from that same Mac.

Nothing past this README depends on that decision — it only matters once there's a build
someone actually wants to run on a phone rather than just verify compiles.
