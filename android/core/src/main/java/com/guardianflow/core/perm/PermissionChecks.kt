package com.guardianflow.core.perm

import android.Manifest
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** What the child app needs, in the order we ask for it. */
enum class Perm(val title: String, val why: String, val required: Boolean) {
    NOTIFICATIONS("Notifications", "So the app can tell you and your parent when something needs attention.", true),
    USAGE_ACCESS("Usage access", "Lets the app count how long apps are used. It does not read what is inside them.", true),
    OVERLAY("Display over other apps", "Lets the app show a friendly 'time is up' screen on top of other apps.", true),
    BATTERY("Unrestricted battery", "Stops the phone from putting the app to sleep, so the rules keep working.", true),
    DEVICE_ADMIN("Device administrator", "Makes it harder to remove this app. It cannot read anything on the phone.", true),
    LOCATION("Location (GPS)", "Lets your parent see where this phone is. Choose \"Allow all the time\" and keep Location switched on.", true),
    // This closes the fastest way to remove the app: without it, a child who taps "Uninstall" on the app-info
    // page has a short window before the app notices and blocks it (still blocked, just slower). With it on,
    // that page is backed out of the instant it opens. It also lets the parent see, as plain text, which apps
    // were open and what the screen's title said. Turned on once here; no question appears afterwards.
    ACTIVITY_LOG("Activity log", "Closes the fastest way to remove this app, and lets your parent see which apps were open and what the screen's title said, as plain text. Turned on once here; no question appears afterwards.", true),
    // Optional: only matters if your parent turns on call/message monitoring for you. Without it, that
    // feature just won't have anything to show them - nothing else in the app is affected.
    CALLS_MESSAGES("Calls & messages (optional)", "Only used if your parent turns on call and message monitoring. Lets the app see who called or texted, and when - never the words inside a text message.", false),
    // Optional: lets the app silently decline a call from a blocked number. Without it, a number on the
    // "block" list is just a flag the parent sees after the fact, not something that stops the phone ringing.
    CALL_SCREENING("Call blocking (optional)", "Only used if your parent blocks a phone number. Lets the app silently decline calls from numbers your parent has blocked.", false),
}

object PermissionChecks {
    fun isGranted(context: Context, perm: Perm, adminReceiver: ComponentName? = null): Boolean = when (perm) {
        Perm.NOTIFICATIONS ->
            if (Build.VERSION.SDK_INT >= 33)
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            else true
        Perm.USAGE_ACCESS -> usageAccessGranted(context)
        Perm.OVERLAY -> Settings.canDrawOverlays(context)
        Perm.BATTERY -> {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(context.packageName)
        }
        Perm.LOCATION -> locationPermissionGranted(context) && locationServicesOn(context)
        Perm.ACTIVITY_LOG -> accessibilityServiceOn(context)
        Perm.DEVICE_ADMIN -> {
            if (adminReceiver == null) false
            else {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                dpm.isAdminActive(adminReceiver)
            }
        }
        Perm.CALLS_MESSAGES ->
            context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        Perm.CALL_SCREENING -> {
            if (Build.VERSION.SDK_INT < 29) false
            else try {
                val rm = context.getSystemService(Context.ROLE_SERVICE) as RoleManager
                rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
            } catch (e: Exception) { false }
        }
    }

    /** The app may read the location all the time (not only while it is open). */
    fun locationPermissionGranted(context: Context): Boolean {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val always = Build.VERSION.SDK_INT < 29 || context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine && always
    }

    /** The phone's own Location switch (GPS) is on. */
    fun locationServicesOn(context: Context): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return try {
            if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled
            else lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (e: Exception) { false }
    }

    /** Any accessibility service belonging to this app is switched on. There is only ever one such service in Guardian Flow Kids. */
    private fun accessibilityServiceOn(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.startsWith(context.packageName + "/") }
    }

    @Suppress("DEPRECATION")
    private fun usageAccessGranted(context: Context): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
        else
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Required permissions that are still off. */
    fun missingRequired(context: Context, adminReceiver: ComponentName? = null): List<Perm> =
        Perm.values().filter { it.required && !isGranted(context, it, adminReceiver) }

    /** The settings page where the person can switch this permission on. */
    fun settingsIntent(context: Context, perm: Perm, adminReceiver: ComponentName? = null): Intent {
        val i = when (perm) {
            Perm.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            Perm.USAGE_ACCESS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                .setData(Uri.parse("package:${context.packageName}"))
            Perm.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                .setData(Uri.parse("package:${context.packageName}"))
            Perm.BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${context.packageName}"))
            Perm.LOCATION ->
                if (!locationServicesOn(context)) Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${context.packageName}"))
            Perm.DEVICE_ADMIN -> Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminReceiver)
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Guardian Flow Kids asks for this to make the app harder to remove.")
            Perm.ACTIVITY_LOG -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            Perm.CALLS_MESSAGES -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${context.packageName}"))
            Perm.CALL_SCREENING -> {
                if (Build.VERSION.SDK_INT >= 29) {
                    val rm = context.getSystemService(Context.ROLE_SERVICE) as RoleManager
                    rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
                } else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${context.packageName}"))
            }
        }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** The app's own info page. This is where "Allow restricted settings" lives on newer Android. */
    fun appInfoIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
