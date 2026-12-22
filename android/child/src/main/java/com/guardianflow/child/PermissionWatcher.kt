package com.guardianflow.child

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.perm.Perm
import com.guardianflow.core.perm.PermissionChecks
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class SyncOutcome { Ok, NoSession, Unlinked, Failed, NotLinked }

/** One round of "tell the family I am fine": switches, battery, and (if allowed) app time. */
object Sync {
    suspend fun run(ctx: Context): SyncOutcome {
        val deps = ChildDeps.get(ctx)
        val prefs = deps.prefs
        if (!prefs.getBoolean("linked", false)) return SyncOutcome.NotLinked
        if (!deps.client.hasSession) return unlink(ctx, "Sign-in ended. Please link this phone again.")
        val admin = ComponentName(ctx, GfAdminReceiver::class.java)
        val perms = JSONObject()
        // Activity log is now a required permission (see Perm.ACTIVITY_LOG), so the loop below already reports
        // it as "activity_log" — no separate line needed.
        Perm.values().filter { it.required }.forEach { perms.put(it.name.lowercase(), PermissionChecks.isGranted(ctx, it, admin)) }
        EnforcementService.start(ctx)
        // Cheap, idempotent, and only ever does anything on a phone deliberately set up as Device
        // Owner - a belt-and-suspenders re-apply in case the one-time onEnabled() trigger was
        // somehow missed (e.g. a very old Android build where it fires differently).
        DeviceOwnerPolicy.applyIfOwner(ctx)
        perms.put("enforcement", EnforcementService.isRunning(prefs, 120_000L))
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val battery = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
        val hb = deps.repo.heartbeat(battery, perms, BuildConfig.VERSION_NAME, Build.VERSION.RELEASE ?: "", Build.MODEL ?: "")
        if (hb is ApiResult.Err) {
            // Was this phone unlinked by the parent? Its own row will then be gone or revoked.
            val st = deps.repo.pendingState()
            if (st is ApiResult.Ok && st.value == PendingState.Missing) return unlink(ctx, "Your parent unlinked this phone.")
            if (!deps.client.hasSession) return unlink(ctx, "Sign-in ended. Please link this phone again.")
            return SyncOutcome.Failed
        }
        prefs.edit().putLong("last_sync_ms", System.currentTimeMillis()).apply()
        // Cache the family's real timezone (when reachable) so Enforcement.kt and the home screen can use the
        // same "today" as the database and the parent's dashboard, even on a sync cycle where Usage access
        // happens to be off and this value wouldn't otherwise be fetched.
        val zone = deps.repo.timezone()?.also { cacheFamilyZone(prefs, it) } ?: cachedFamilyZone(prefs)
        if (PermissionChecks.isGranted(ctx, Perm.USAGE_ACCESS, admin)) {
            val rows = UsageCollector.collect(
                ctx, zone, prefs.getString("family_id", "") ?: "", prefs.getString("child_id", "") ?: "", prefs.getString("device_id", "") ?: "",
            )
            val up = deps.repo.uploadUsage(rows)
            if (up is ApiResult.Ok) prefs.edit().putLong("last_usage_ms", System.currentTimeMillis()).apply()
        }
        try { InventorySync.run(ctx) } catch (e: Exception) { /* try again next time */ }
        try { IconSync.run(ctx) } catch (e: Exception) { /* try again next time */ }
        return SyncOutcome.Ok
    }

    private fun unlink(ctx: Context, message: String): SyncOutcome {
        val deps = ChildDeps.get(ctx)
        deps.client.signOutLocal()
        deps.prefs.edit().remove("linked").remove("device_id").remove("child_id").remove("family_id")
            .remove("child_name").remove("family_name").remove("pending_device").remove("pending_pin").remove("pending_exp")
            .putString("notice", message).apply()
        PermissionWatcher.cancel(ctx)
        EnforcementService.stop(ctx)
        // The phone was unlinked or the child was deleted on the parent's side. There is nothing left here for
        // Guardian Flow to supervise, so give up Device Admin by itself — the one thing that otherwise still
        // stands between this phone and a normal uninstall. Without this, a parent who deletes the child first
        // is stuck going through Safe Mode just to remove the app, because Device Admin stays active until a
        // person turns it off by hand.
        releaseDeviceAdmin(ctx)
        return SyncOutcome.Unlinked
    }

    private fun releaseDeviceAdmin(ctx: Context) {
        // If this phone was set up as Device Owner (see DeviceOwnerPolicy), undo that first - it is
        // its own thing, separate from plain Device Admin, and removeActiveAdmin below does not touch it.
        DeviceOwnerPolicy.releaseIfOwner(ctx)
        try {
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
            val admin = ComponentName(ctx, GfAdminReceiver::class.java)
            if (dpm.isAdminActive(admin)) dpm.removeActiveAdmin(admin)
        } catch (e: Exception) { /* worst case, the parent can still turn it off by hand in Settings */ }
    }
}

/**
 * About every 15 minutes (Android's minimum): checks the switches, reports to the family, and warns on this phone
 * if a switch was turned off. Android may delay this on some phones; it is a helper, not a guarantee.
 */
class PermissionWatcher(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val missing = PermissionChecks.missingRequired(ctx, ComponentName(ctx, GfAdminReceiver::class.java))
        if (missing.isNotEmpty()) notify(ctx, missing.joinToString { it.title })
        EnforcementService.start(ctx)
        // This worker is scheduled as a PeriodicWorkRequest (every 15 minutes). Result.retry() is meant for
        // one-off work — WorkManager does not document reliable behaviour for retrying a periodic request, and
        // it can distort the timing of the next real run instead of cleanly falling back to it. A transient
        // failure here just waits for that next scheduled tick 15 minutes later.
        return try { Sync.run(ctx); Result.success() } catch (e: Exception) { Result.success() }
    }

    companion object {
        private const val CHANNEL = "gf_attention"
        private const val WORK_NAME = "gf_permission_watch"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<PermissionWatcher>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }

        private fun notify(ctx: Context, what: String) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Needs attention", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Guardian Flow Kids needs attention")
                .setContentText("Please switch back on: $what")
                .setContentIntent(open).setAutoCancel(true).build()
            nm.notify(1001, n)
        }
    }
}
