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
 * DISALLOW_APPS_CONTROL is Android's own, public restriction - not a trick. Its honest trade-off:
 * it disables Force Stop, Disable and Uninstall for every app on the phone, not just this one, since
 * there is no per-app version of it.
 */
object DeviceOwnerPolicy {
    private fun admin(ctx: Context) = ComponentName(ctx, GfAdminReceiver::class.java)
    private fun dpm(ctx: Context): DevicePolicyManager? = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager

    /** Safe to call often - re-applying an already-set restriction does nothing. */
    fun applyIfOwner(ctx: Context) {
        try {
            val d = dpm(ctx) ?: return
            if (!d.isDeviceOwnerApp(ctx.packageName)) return
            d.addUserRestriction(admin(ctx), UserManager.DISALLOW_APPS_CONTROL)
        } catch (e: Exception) { /* the phone just keeps the normal Android behaviour */ }
    }

    /** Called when this phone is unlinked or the child is deleted - undoes the restriction and gives
     *  up Device Owner status itself, so nothing about this is a one-way door. */
    fun releaseIfOwner(ctx: Context) {
        try {
            val d = dpm(ctx) ?: return
            if (!d.isDeviceOwnerApp(ctx.packageName)) return
            try { d.clearUserRestriction(admin(ctx), UserManager.DISALLOW_APPS_CONTROL) } catch (e: Exception) {}
            d.clearDeviceOwnerApp(ctx.packageName)
        } catch (e: Exception) { /* worst case, the parent clears this by hand - see the setup doc */ }
    }
}
