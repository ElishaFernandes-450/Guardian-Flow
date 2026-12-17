package com.guardianflow.child

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.guardianflow.core.net.ApiResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** Marks a parent's request as delivered, completed or failed, so the parent's screen can show what happened. */
internal suspend fun setLiveCommand(ctx: Context, id: String, status: String) {
    if (id.isBlank()) return
    try { ChildDeps.get(ctx).client.update("device_commands", "id=eq.$id", JSONObject().put("status", status)) } catch (e: Exception) { /* parent sees it expire */ }
}

/**
 * The question the child sees when a parent asks to watch the screen. Nothing is shared unless the child taps Allow and then
 * Android's own "Start now" box. The child can say no.
 */
class LiveViewConsentActivity : ComponentActivity() {
    private var commandId = ""

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            val i = Intent(this, ScreenShareService::class.java).putExtra("command_id", commandId).putExtra("code", res.resultCode).putExtra("data", data)
            try { ContextCompat.startForegroundService(this, i) } catch (e: Exception) { CoroutineScope(Dispatchers.IO).launch { setLiveCommand(applicationContext, commandId, "failed") } }
        } else CoroutineScope(Dispatchers.IO).launch { setLiveCommand(applicationContext, commandId, "failed") }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        commandId = intent.getStringExtra("command_id") ?: ""
        if (commandId.isBlank() || ScreenShareService.active) { finish(); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("Your parent wants to see your screen")
            .setMessage("If you allow, your parent can watch your screen live. A red bar stays on the screen the whole time, and you can stop it any time. Nothing is saved.")
            .setPositiveButton("Allow") { _, _ ->
                try {
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(mpm.createScreenCaptureIntent())
                } catch (e: Exception) { CoroutineScope(Dispatchers.IO).launch { setLiveCommand(applicationContext, commandId, "failed") }; finish() }
            }
            .setNegativeButton("No") { _, _ -> CoroutineScope(Dispatchers.IO).launch { setLiveCommand(applicationContext, commandId, "failed") }; finish() }
            .setOnCancelListener { CoroutineScope(Dispatchers.IO).launch { setLiveCommand(applicationContext, commandId, "failed") }; finish() }
            .show()
    }
}

/**
 * Sends a small picture of the screen to the parent about every 2 seconds, only while the child allowed it.
 * Only the newest picture is kept, and it is deleted when sharing stops. A red bar and a notification show the whole time.
 */
class ScreenShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var banner: View? = null
    private var commandId = ""
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (active) return START_NOT_STICKY
        commandId = intent?.getStringExtra("command_id") ?: ""
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) { fail(); return START_NOT_STICKY }
        try { goForeground() } catch (e: Exception) { fail(); return START_NOT_STICKY }
        try {
            val dm = resources.displayMetrics
            val scale = (540f / dm.widthPixels.coerceAtLeast(1)).coerceAtMost(1f)
            val w = (dm.widthPixels * scale).toInt().coerceAtLeast(120)
            val h = (dm.heightPixels * scale).toInt().coerceAtLeast(120)
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mpm.getMediaProjection(code, data)
            projection = mp
            mp.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, main)
            val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            reader = r
            display = mp.createVirtualDisplay("GuardianFlowShare", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
            active = true; instance = this
            showBanner()
            job = scope.launch { loop(r, w, h) }
        } catch (e: Exception) { fail() }
        return START_NOT_STICKY
    }

    private fun fail() {
        CoroutineScope(Dispatchers.IO).launch { setLiveCommand(applicationContext, commandId, "failed") }
        stopSelf()
    }

    private fun goForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen sharing", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Your parent can see your screen")
            .setContentText("Tap Stop to end it any time.")
            .addAction(0, "Stop", stop)
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(NOTIF_ID, n)
    }

    private fun showBanner() {
        main.post {
            if (!Settings.canDrawOverlays(this)) return@post
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(0xFFC62828.toInt()); setPadding(32, 14, 32, 14)
            }
            bar.addView(TextView(this).apply { text = "● Your parent can see your screen"; setTextColor(0xFFFFFFFF.toInt()); textSize = 14f },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            bar.addView(TextView(this).apply { text = "STOP"; setTextColor(0xFFFFFFFF.toInt()); textSize = 14f; setPadding(24, 8, 8, 8); setOnClickListener { stopSelf() } })
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP }
            try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(bar, lp); banner = bar } catch (e: Exception) { banner = null }
        }
    }

    private suspend fun loop(r: ImageReader, w: Int, h: Int) {
        val d = ChildDeps.get(applicationContext)
        val fam = d.prefs.getString("family_id", "") ?: ""
        val child = d.prefs.getString("child_id", "") ?: ""
        setLiveCommand(applicationContext, commandId, "delivered")
        val started = System.currentTimeMillis()
        while (scope.isActive && System.currentTimeMillis() - started < 10 * 60_000L) {
            try {
                val img = r.acquireLatestImage()
                if (img != null) {
                    val bytes = try { toJpeg(img, w, h) } finally { img.close() }
                    if (bytes != null) d.client.uploadObject("live-view", "$fam/$child/frame.jpg", bytes, "image/jpeg")
                }
            } catch (e: Exception) { /* skip this picture */ }
            delay(2000)
        }
        stopSelf()
    }

    private fun toJpeg(img: android.media.Image, w: Int, h: Int): ByteArray? {
        val plane = img.planes[0]
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val rowPadding = plane.rowStride - pixelStride * img.width
        val full = Bitmap.createBitmap(img.width + rowPadding / pixelStride, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(full, 0, 0, minOf(w, full.width), minOf(h, full.height))
        val out = ByteArrayOutputStream()
        cropped.compress(Bitmap.CompressFormat.JPEG, 45, out)
        if (cropped !== full) cropped.recycle()
        full.recycle()
        return out.toByteArray()
    }

    override fun onDestroy() {
        val wasActive = active
        active = false; instance = null
        job?.cancel()
        try { display?.release() } catch (e: Exception) {}
        try { reader?.close() } catch (e: Exception) {}
        try { projection?.stop() } catch (e: Exception) {}
        banner?.let { b -> try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(b) } catch (e: Exception) {} }
        banner = null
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
        private const val CHANNEL = "gf_share"
        private const val NOTIF_ID = 2002
        const val ACTION_STOP = "com.guardianflow.child.STOP_SHARE"
        @Volatile var active = false
        @Volatile var instance: ScreenShareService? = null
        fun requestStop() { instance?.stopSelf() }
    }
}
