package com.guardianflow.child

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.UserManager

/**
 * Only does anything on a phone that was deliberately set up as "Device Owner" - a one-time step the
 * parent does themselves (factory reset, then one adb command, before any account is added back). A
 * phone that just has ordinary "Device administrator" turned on (the normal setup flow in this app)
 * is not affected at all; isDeviceOwnerApp is false there, and every call below is a no-op.
 *
 * These are Android's own, public restrictions - not a trick, and every one of them is honest about
 * its trade-off:
 *  - DISALLOW_APPS_CONTROL: disables Force Stop, Disable and Uninstall for every app on the phone,
 *    not just this one, since there is no per-app version of it.
 *  - DISALLOW_CONFIG_LOCATION: the child cannot turn Location off, or change it, anywhere on the
 *    phone - this is the actual Android feature that stops what was asked for ("never let them turn
 *    off location"). It is device-wide, same reason as above.
 *  - DISALLOW_SAFE_BOOT: stops the phone booting into Safe Mode, which would otherwise turn off every
 *    app (including this one) and let someone remove it with no restrictions in place.
 *  - DISALLOW_FACTORY_RESET: stops wiping the phone from Settings, which would otherwise remove this
 *    app (and everything else) in one step.
 *  - DISALLOW_ADD_USER / DISALLOW_REMOVE_USER: stops creating a second profile on the phone to use it
 *    without this app, or removing the profile this app is running under.
 *  - DISALLOW_DEBUGGING_FEATURES: stops USB debugging (ADB), which a technical child could otherwise
 *    use from a computer to remove this app or undo these restrictions outside the phone's own UI.
 *
 * What this cannot do, and never will while the phone stays usable: fully block the Settings app
 * itself. Android has no such switch - blocking all of Settings would also block Wi-Fi, mobile data
 * and basic phone setup, which would make the phone unusable, not just Guardian Flow. What the list
 * above does instead is take away every specific Settings action that actually matters.
 */
object DeviceOwnerPolicy {
    private fun admin(ctx: Context) = ComponentName(ctx, GfAdminReceiver::class.java)
    private fun dpm(ctx: Context): DevicePolicyManager? = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager

    private val restrictions = listOf(
        UserManager.DISALLOW_APPS_CONTROL,
        UserManager.DISALLOW_CONFIG_LOCATION,
        UserManager.DISALLOW_SAFE_BOOT,
        UserManager.DISALLOW_FACTORY_RESET,
        UserManager.DISALLOW_ADD_USER,
        UserManager.DISALLOW_REMOVE_USER,
        UserManager.DISALLOW_DEBUGGING_FEATURES,
    )

    /** Safe to call often - re-applying an already-set restriction does nothing. */
    fun applyIfOwner(ctx: Context) {
        try {
            val d = dpm(ctx) ?: return
            if (!d.isDeviceOwnerApp(ctx.packageName)) return
            restrictions.forEach { r -> try { d.addUserRestriction(admin(ctx), r) } catch (e: Exception) {} }
        } catch (e: Exception) { /* the phone just keeps the normal Android behaviour */ }
    }

    /** Called when this phone is unlinked or the child is deleted - undoes every restriction and gives
     *  up Device Owner status itself, so nothing about this is a one-way door. */
    fun releaseIfOwner(ctx: Context) {
        try {
            val d = dpm(ctx) ?: return
            if (!d.isDeviceOwnerApp(ctx.packageName)) return
            restrictions.forEach { r -> try { d.clearUserRestriction(admin(ctx), r) } catch (e: Exception) {} }
            d.clearDeviceOwnerApp(ctx.packageName)
        } catch (e: Exception) { /* worst case, the parent clears this by hand - see the setup doc */ }
    }
}
