# Anti-uninstall and anti-deactivation: honest status (0.7.1)

Release status: NOT READY. A child can still remove supervision on an ordinary phone. Nothing here is tamper-proof.

## What Android officially supports
| Protection | Ordinary phone + Device admin | Device Owner (fully managed) |
|---|---|---|
| Stop uninstall (`setUninstallBlocked`, `DISALLOW_UNINSTALL_APPS`) | No. User can always press "Deactivate and uninstall". | Yes |
| Stop force-stop / clear data / change permissions (`DISALLOW_APPS_CONTROL`) | No | Yes |
| Lock the notification shade while locked (lock task / `DISALLOW_...`) | No | Yes (lock task mode) |
| Needs | Nothing | Factory reset, then provisioning (QR code at the setup screen, or adb). Android allows it only on a phone with no accounts set up. |

Device Owner needs a phone wipe and a setup step the guardian must do on first start. This phone-only workflow is not built yet. It needs the owner's decision (it wipes the child's phone, and some makers restrict it).

## What 0.7.1 does on an ordinary phone (deterrent only)
- Reads the open screen from Android's usage log and covers App info, Device admin apps, Uninstall and app-manager pages with "Settings are locked", unlocked only by a parent access code for 10 minutes.
- Guardian Flow's own "Turn on" buttons open settings for 2 minutes so setup can finish.
- Best-effort touch blocker over the status bar while locked.
- Parent is told when device admin or a required switch goes off (reported by the phone, not independently verified).

## Known bypasses (not blocked)
Another route to uninstall (Play Store, safe mode, other users, adb), a different settings app on some makers, a phone that never runs the Kids app, a factory reset, and the notification shade on versions where the touch blocker is ignored.

## Not yet done
Server-side "device went silent" alert, Device Owner provisioning, guardian-authorised unenrolment flow, test evidence on real phones.
