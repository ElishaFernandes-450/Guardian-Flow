package com.guardianflow.child

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.guardianflow.core.perm.PermissionChecks
import java.util.concurrent.TimeUnit

/**
 * Every ~15 minutes (Android's minimum), checks that the needed permissions are still on.
 * If one was switched off, it shows a notice on this phone. In demo mode nothing is sent anywhere.
 * Note: Android may delay this on some phones; it is a helper, not a guarantee.
 */
class PermissionWatcher(private val ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val missing = PermissionChecks.missingRequired(ctx, ComponentName(ctx, GfAdminReceiver::class.java))
        if (missing.isNotEmpty()) notify(ctx, missing.joinToString { it.title })
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "gf_attention"
        private const val WORK_NAME = "gf_permission_watch"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<PermissionWatcher>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }

        private fun notify(ctx: Context, what: String) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Needs attention", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Guardian Flow Kids needs attention")
                .setContentText("Please switch back on: $what")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(1001, n)
        }
    }
}
