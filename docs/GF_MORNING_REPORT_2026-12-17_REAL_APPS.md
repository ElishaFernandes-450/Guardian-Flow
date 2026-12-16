# Morning report: both apps made real (overnight 16 to 17 Dec)

Release statement: NOT READY (eight gates still not passed).

## What changed
- All demo data, demo banner, fake PIN, "pretend approved" button, pretend numbers and "start the demo over" are removed.
- Parent app: sign up and sign in, confirm email, create family, add child, one-time code + QR with countdown, notices when a phone asks to join, approve by typing the 6-digit number, unlink phone, daily limit (saved only), usage today and 7-day chart from the database, alerts, sign out.
- Kids app: redeem code (anonymous sign-in), show 6-digit number, wait for approval, consent screen, confirm, permission wizard, status home, report about every 15 minutes (battery, switches, app time), notices when unlinked.
- Both apps show "not connected" until the two GitHub variables are set (see GF_SETUP_REAL_APPS_2026-12-17.md).

## Tested
- Build on GitHub Actions: success (run 49855056367). Unit tests for the shared code passed (pairing rules, config and error text).
- Earlier: database tests 535 pass (unchanged).

## NOT tested
- Nothing has run against a live Supabase project. I could not create one (needs your account and keys).
- No phone testing of the new screens, pairing, usage upload, or the "unlinked" handling.
- Whether the "switch is off" detection works on real phones is still unconfirmed.

## Not built / honest limits
- Screen-time limits are saved but NOT enforced. No lock. No live screen.
- Login tokens are kept in app-private storage, not hardware-encrypted. Backups are off.
- Hosted database: migration 0010 not applied anywhere; 0009 stays blocked.
- Web app npm audit findings (next, zod) still open.
- Debug-signed APKs: uninstall old versions before installing.

## Decisions waiting for you
Live screen ("Now using" only vs full), 2-step check for approving parents, making the repo private, a stable signing key.
