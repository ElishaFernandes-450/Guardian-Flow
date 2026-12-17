package com.guardianflow.child

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/**
 * Lets the person turn on "Device administrator" for this app. It asks for no policies and reads nothing.
 * Android always lets someone turn this off in Settings, so the app tells the parent when that happens.
 */
class GfAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "If you turn this off, your parent is told and Guardian Flow Kids becomes easy to remove."

    override fun onDisabled(context: Context, intent: Intent) {
        // Tell the family right away (the report shows that Device administrator is off).
        try { WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<PermissionWatcher>().build()) } catch (e: Exception) { /* the 15-minute check will tell them */ }
    }
}
