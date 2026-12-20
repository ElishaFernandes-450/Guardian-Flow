package com.guardianflow.child

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.IBinder
import android.view.Display
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * An alternative way to share the screen live, for phones that can use it: it uses the Activity log's
 * Accessibility permission (already turned on once, in Settings) to take a still picture of the screen
 * every second or two. Because it never calls Android's screen-recording API, there is no "Start now" system
 * box and no screen-cast notification/icon — the child does not have to answer anything each time sharing starts.
 *
 * This only works when both are true: the phone is Android 11 or newer (this is a real Android API limit,
 * not a Guardian Flow choice), and the child has Activity log turned on in Settings. If either is not true,
 * Enforcement.kt falls back to the regular live screen (ScreenShareService), which does show Android's own
 * one-tap box every time.
 *
 * Android still requires an ongoing notification for any foreground service like this one (that rule is not
 * optional on Android 8+, and cannot be switched off by this app) — but nothing is drawn on the child's own
 * screen for it any more.
 */
object ScreenshotShare {
    /** True only when this phone and this child's settings can actually use the no-popup path right now. */
    fun available(): Boolean = Build.VERSION.SDK_INT >= 30 && ActivityLogService.instance != null
}

class ScreenshotShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var commandId = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (active) return START_NOT_STICKY
        commandId = intent?.getStringExtra("command_id") ?: ""
        val svc = ActivityLogService.instance
        if (Build.VERSION.SDK_INT < 30 || svc == null) { fail(); return START_NOT_STICKY }
        try { goForeground() } catch (e: Exception) { fail(); return START_NOT_STICKY }
        active = true; instance = this
        job = scope.launch { loop(svc) }
        return START_NOT_STICKY
    }

    private fun fail() {
        CoroutineScope(Dispatchers.IO).launch { setLiveCommand(applicationContext, commandId, "failed") }
        stopSelf()
    }

    private fun goForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen sharing", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 2, Intent(this, ScreenshotShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Your parent can see your screen")
            .setContentText("Tap Stop to end it any time.")
            .addAction(0, "Stop", stop)
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTIF_ID, n)
    }

    private suspend fun loop(svc: AccessibilityService) {
        val d = ChildDeps.get(applicationContext)
        val fam = d.prefs.getString("family_id", "") ?: ""
        val child = d.prefs.getString("child_id", "") ?: ""
        setLiveCommand(applicationContext, commandId, "delivered")
        val started = System.currentTimeMillis()
        // If this phone's Accessibility setup can't actually produce a picture (for example this build's
        // config was missing the screenshot capability), every attempt fails the same way, forever — without
        // this, the parent would just see "Live" with no picture for the full 10 minutes, with nothing telling
        // them it is never going to arrive. After enough misses in a row, say so plainly instead.
        var consecutiveMisses = 0
        while (scope.isActive && System.currentTimeMillis() - started < 10 * 60_000L) {
            var ok = false
            try {
                val bytes = captureOnce(svc)
                if (bytes != null) { d.client.uploadObject("live-view", "$fam/$child/frame.jpg", bytes, "image/jpeg"); ok = true }
            } catch (e: Exception) { /* skip this picture */ }
            consecutiveMisses = if (ok) 0 else consecutiveMisses + 1
            if (consecutiveMisses >= MISS_LIMIT) { setLiveCommand(applicationContext, commandId, "failed"); stopSelf(); return }
            delay(1500)
        }
        stopSelf()
    }

    private suspend fun captureOnce(svc: AccessibilityService): ByteArray? = suspendCancellableCoroutine { cont ->
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val bytes = try { toJpeg(result) } catch (e: Exception) { null }
                    if (cont.isActive) cont.resume(bytes)
                }
                override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
            })
        } catch (e: Exception) { if (cont.isActive) cont.resume(null) }
    }

    private fun toJpeg(result: AccessibilityService.ScreenshotResult): ByteArray? {
        val hb: HardwareBuffer = result.hardwareBuffer
        val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace) ?: run { hb.close(); return null }
        val software = hw.copy(Bitmap.Config.ARGB_8888, false)
        hw.recycle()
        hb.close()
        if (software == null) return null
        // 800px wide, quality 62: big enough and clear enough to read on-screen text, while still a reasonable
        // upload size for a picture sent every 1.5 seconds.
        val scale = (800f / software.width.coerceAtLeast(1)).coerceAtMost(1f)
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(software, (software.width * scale).toInt().coerceAtLeast(1), (software.height * scale).toInt().coerceAtLeast(1), true) else software
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 62, out)
        if (scaled !== software) scaled.recycle()
        software.recycle()
        return out.toByteArray()
    }

    override fun onDestroy() {
        val wasActive = active
        active = false; instance = null
        job?.cancel()
        if (wasActive) {
            val id = commandId; val ctx = applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val d = ChildDeps.get(ctx)
                    val fam = d.prefs.getString("family_id", "") ?: ""
                    val child = d.prefs.getString("child_id", "") ?: ""
                    d.client.deleteObject("live-view", "$fam/$child/frame.jpg")
                } catch (e: Exception) {}
                setLiveCommand(ctx, id, "completed")
            }
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "gf_share2"
        private const val NOTIF_ID = 2003
        /** About 15 seconds of back-to-back failed pictures before giving up and telling the parent. */
        private const val MISS_LIMIT = 10
        const val ACTION_STOP = "com.guardianflow.child.STOP_SHOT_SHARE"
        @Volatile var active = false
        @Volatile var instance: ScreenshotShareService? = null
        fun requestStop() { instance?.stopSelf() }
    }
}
