# Guardian Flow – Morning report (16 Dec 2026)

## Release status: NOT READY
These are **DEMO apps with pretend data**. They are for trying the look and the flow. They are not safe for real families yet.

## What was built (all on GitHub, folder `android/`)
- **Guardian Flow Kids** (child app) – friendly 3-page welcome, connect with QR or typed code, parent-approval number, permission steps with "Allow restricted settings" help, "All set / Needs attention" home screen, and a background check (about every 15 minutes) that shows a notice if a switch is turned off.
- **Guardian Flow** (parent app) – 3-page welcome, demo sign-in, family list, add a child (QR + short code + 15-minute countdown), approve a phone by typing the 6-digit number (5 wrong tries cancels), child detail, alerts, settings.
- Light, modern look using your logo's colours. Your logo is the app icon and welcome picture.
- Both apps show a yellow **DEMO MODE** bar all the time.

## Checked by the computer (VERIFIED, GitHub build 49839191081)
- 14 unit tests for the pairing rules passed (code format, look-alike letters, QR text, 6-digit number, 5-try lock, countdown).
- Both apps compiled into installable APKs. Android lint ran (report saved, not yet reviewed line by line).
- No keys, passwords or signing files in the code. Both apps: backups off, no unencrypted web traffic.

## NOT checked (honest list)
- **How it looks on a phone.** I cannot run an emulator here, so nobody has seen these screens yet. Expect small layout fixes after your first look.
- QR scanning, notification, permission buttons and the 15-minute check on a real phone.
- Nothing connects to Supabase. Hosted Supabase and Cloudflare were not touched. Migration 0009 is still blocked. 0010 is not applied online.
- Website: 2 "high" warnings in a dependency check (`next`'s PostCSS, and `zod`). Fixing needs big upgrades I did not do without testing. Not urgent for the demo; to do before going live.

## How to try it
1. Open the build page: https://github.com/ElishaFernandes-450/Guardian-Flow/actions/runs/49839191081
2. Scroll to **Artifacts**. Download `gf-kids-demo-apk` on the child phone and `gf-parent-demo-apk` on the parent phone (each is a zip with one APK; open it in Files).
3. If Android blocks a switch, use "Show me the fix" inside the Kids app.
4. Each new build has a different debug signature, so uninstall the old one first.

## Decisions waiting for you
1. Check the screens and tell me what looks wrong (screenshots are best).
2. Connect to real Supabase? Needs your yes and steps; it can go live online, so I will ask first.
3. Extra protection (authenticator app) for the parent who approves phones – I recommend yes (free).
4. Make the GitHub repo private – I recommend yes.
5. A stable signing key so updates install over the old app (you create it; I never see it).
