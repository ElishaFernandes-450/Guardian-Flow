package com.guardianflow.parent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.net.PrefsSessionStore
import com.guardianflow.core.net.SupabaseClient
import com.guardianflow.core.net.SupabaseConfig
import java.util.concurrent.TimeUnit

/**
 * Guardian Flow has no push-message service (no Firebase), so there is no way to tell the parent the instant
 * something happens on a child's phone while this app is closed. This is the closest to that: about every 15
 * minutes (Android's own minimum for background work like this), it quietly checks each child's phone, and if
 * one looks like a switch was turned off, or it has gone quiet for longer than it should (which is what happens
 * once a phone is uninstalled — there is nothing left on it to report that), it shows a notification.
 */
class DeviceWatchWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try {
            val prefs = ctx.getSharedPreferences("gf_parent", Context.MODE_PRIVATE)
            val cfg = SupabaseConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY)
            val client = SupabaseClient(cfg, PrefsSessionStore(ctx, "gf_parent_session"))
            if (!client.hasSession) return Result.success()
            val repo = ParentRepo(client)
            val r = repo.devices()
            // This is a PeriodicWorkRequest (runs every 15 minutes). Result.retry() is meant for one-off work —
            // WorkManager does not document reliable behaviour for retrying a periodic request, and it can
            // distort the timing of the next real run instead of cleanly falling back to it. A transient
            // failure here just waits for that next scheduled tick 15 minutes later.
            if (r !is ApiResult.Ok) return Result.success()
            val now = System.currentTimeMillis()
            val state = ctx.getSharedPreferences("gf_parent_watch", Context.MODE_PRIVATE)
            val editor = state.edit()
            for (d in r.value) {
                if (d.isPending) continue
                val silentForMs = d.lastSeen?.let { now - it.toEpochMilli() } ?: Long.MAX_VALUE
                // A phone that is working normally checks in every few minutes. 40 minutes of silence is long
                // enough that it is very unlikely to just be a slow network — on an uninstalled phone, nothing
                // is left to ever check in again, so this is the only way to notice that from here.
                val looksGone = silentForMs > 40 * 60_000L
                val switchesOff = d.switchesOk == false
                val concerning = looksGone || switchesOff
                val wasConcerning = state.getBoolean("bad_${d.id}", false)
                if (concerning && !wasConcerning) {
                    val why = if (looksGone) "has gone quiet — it may have been turned off or uninstalled" else "has a switch turned off"
                    notify(d.name, why)
                }
                editor.putBoolean("bad_${d.id}", concerning)
            }
            editor.apply()
        } catch (e: Exception) { return Result.success() }
        return Result.success()
    }

    private fun notify(deviceName: String, why: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Device alerts", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("$deviceName needs attention")
            .setContentText("$deviceName $why.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open).setAutoCancel(true).build()
        nm.notify(deviceName.hashCode(), n)
    }

    companion object {
        private const val CHANNEL = "gf_device_alerts"
        private const val WORK_NAME = "gf_device_watch"

        /** Safe to call every time the app opens — WorkManager keeps the one already scheduled. */
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<DeviceWatchWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
