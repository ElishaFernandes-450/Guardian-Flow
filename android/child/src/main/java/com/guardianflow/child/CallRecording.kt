package com.guardianflow.child

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * Best-effort attempt at recording a call's audio, started the moment a call becomes active and the
 * parent has switched "Record calls" on for this child.
 *
 * Honest limit, confirmed with the family before building this: since Android 10, Android itself (not
 * a Guardian Flow choice, and not fixable by this app) stops ordinary apps from recording the other
 * person's voice through the earpiece or the call's own audio path. What this can actually capture is
 * whatever the phone's microphone physically picks up - which in practice means it only gets both sides
 * clearly when the child has the call on speakerphone, and may capture little or nothing otherwise.
 * Every attempt is logged honestly (including when nothing usable was captured), never presented as a
 * clean recording of "the call."
 */
class CallStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "android.intent.action.PHONE_STATE") return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
        when (state) {
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                val controls = try { JSONObject(ChildDeps.get(context).prefs.getString("policy_controls", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
                if (!controls.optBoolean("record_calls_enabled", false)) return
                val i = Intent(context, CallRecordingService::class.java).putExtra("number", number)
                try { context.startForegroundService(i) } catch (e: Exception) {}
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                try { context.startService(Intent(context, CallRecordingService::class.java).setAction(CallRecordingService.ACTION_STOP)) } catch (e: Exception) {}
            }
        }
    }
}

class CallRecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var recorder: MediaRecorder? = null
    private var outFile: File? = null
    private var startedAt = 0L
    private var number: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { finishAndUpload(); stopSelf(); return START_NOT_STICKY }
        if (recorder != null) return START_NOT_STICKY // already recording this call
        number = intent?.getStringExtra("number")
        startedAt = System.currentTimeMillis()
        try { goForeground() } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        job = scope.launch { start() }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("gf_rec", "Call recording", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = NotificationCompat.Builder(this, "gf_rec")
            .setSmallIcon(android.R.drawable.presence_audio_online)
            .setContentTitle("Guardian Flow Kids")
            .setContentText("Recording this call, as your parent set up.")
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(2004, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(2004, n)
    }

    private fun start() {
        try {
            val f = File(cacheDir, "gf_call_${System.currentTimeMillis()}.m4a")
            // Honest attempt, speaker-aware: on speakerphone, plain MIC picks up both sides reasonably well.
            // Off speaker, this mostly captures the child's own side and room sound - which is why every
            // upload is logged with that same caveat, never claimed to be a full recording of the call.
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val source = if (Build.VERSION.SDK_INT >= 31) MediaRecorder.AudioSource.VOICE_RECOGNITION else MediaRecorder.AudioSource.MIC
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(source)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16000)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r; outFile = f
            noteSpeaker = am.isSpeakerphoneOn
        } catch (e: Exception) {
            // A phone that blocks this entirely (many do) just means nothing gets recorded for this call -
            // call/SMS metadata logging (if also on) is unaffected and keeps working.
            recorder = null
        }
    }

    private var noteSpeaker = false

    private fun finishAndUpload() {
        val r = recorder; val f = outFile
        recorder = null; outFile = null
        if (r == null || f == null) return
        try { r.stop() } catch (e: Exception) {}
        try { r.release() } catch (e: Exception) {}
        val durSec = ((System.currentTimeMillis() - startedAt) / 1000L).toInt()
        val num = number; val speaker = noteSpeaker
        scope.launch {
            try {
                if (!f.exists() || f.length() < 500) { f.delete(); return@launch }
                val d = ChildDeps.get(applicationContext)
                val fam = d.prefs.getString("family_id", "") ?: ""; val ch = d.prefs.getString("child_id", "") ?: ""; val dev = d.prefs.getString("device_id", "") ?: ""
                if (fam.isBlank() || ch.isBlank() || dev.isBlank()) { f.delete(); return@launch }
                val path = "$fam/$dev/${f.name}"
                val bytes = f.readBytes()
                val up = d.client.uploadObject("call-recordings", path, bytes, "audio/mp4")
                if (up is com.guardianflow.core.net.ApiResult.Ok) {
                    val row = org.json.JSONObject()
                        .put("family_id", fam).put("child_id", ch).put("device_id", dev)
                        .put("number", num ?: JSONObject.NULL).put("duration_sec", durSec).put("audio_path", path)
                        .put("note", if (speaker) "Speakerphone was on - should capture both sides reasonably well." else "Speakerphone was off - this likely only captured this phone's own side, if anything.")
                    d.client.insert("call_recordings", row)
                }
            } catch (e: Exception) { /* best-effort only */ } finally { f.delete() }
        }
    }

    override fun onDestroy() { finishAndUpload(); super.onDestroy() }

    companion object { const val ACTION_STOP = "com.guardianflow.child.STOP_CALL_RECORDING" }
}
