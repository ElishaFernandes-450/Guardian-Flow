# GF Permission Check (test app)

A small TEST app for Guardian Flow. It is **not** the child app or the parent app and is not connected to any family, account or database.

What it does:
- Lists the Android permissions a guardian app would need (usage access, display over other apps, accessibility, notifications, unrestricted battery, device administrator) and whether each is ON or OFF right now.
- Gives a button to the matching Android setting for each.
- Shows whether it is installed as a "fully managed" (device owner) app, which is the only mode where Android lets an app block its own uninstall.
- Notices (when opened) if something was switched off or on since last time, and keeps a short log.
- "Copy results" puts a plain-text report on the clipboard.

What it does NOT do: it reads no screen content, no messages, no location, no contacts. Its accessibility service is empty on purpose. It sends nothing over the internet (it has no internet permission).

Build: GitHub Actions workflow `.github/workflows/android-permission-check.yml` (free on public repositories). Signed with Android's automatic debug key. Nothing here has been built or run on a phone yet; see the chat for the latest result.
