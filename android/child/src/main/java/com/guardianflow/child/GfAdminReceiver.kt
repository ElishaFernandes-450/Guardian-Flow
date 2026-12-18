package com.guardianflow.child

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Lets the person turn on "Device administrator" for this app. It asks for no policies and reads nothing.
 * Android always lets someone turn this off in Settings, so the app tells the parent when that happens.
 */
class GfAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "If you turn this off, your parent is told and Guardian Flow Kids becomes easy to remove."

    override fun onDisabled(context: Context, intent: Intent) {
        // Turning this off is normally the step right before uninstalling, so there may only be a moment left
        // before the app is gone. Try to tell the family straight away in this same call, not only through
        // WorkManager, which can be delayed by Android and might not get to run in time.
        val appCtx = context.applicationContext
        try {
            CoroutineScope(Dispatchers.IO).launch {
                try { Sync.run(appCtx) } catch (e: Exception) { /* the scheduled check below still tries */ }
            }
        } catch (e: Exception) {}
        try {
            val req = OneTimeWorkRequestBuilder<PermissionWatcher>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
            WorkManager.getInstance(appCtx).enqueue(req)
        } catch (e: Exception) { /* the 15-minute check will tell them */ }
    }
}
