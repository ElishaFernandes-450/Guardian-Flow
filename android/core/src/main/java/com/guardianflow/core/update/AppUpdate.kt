package com.guardianflow.core.update

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Checks a small public JSON file on Cloudflare for a newer build of this app, and if one exists,
 * downloads and installs it with Android's own PackageInstaller - the same mechanism the Play Store
 * itself uses to update apps, just pointed at a different source. This only exists because Guardian
 * Flow is not on the Play Store, so nothing else would ever offer an update.
 *
 * Safe if Cloudflare auto-updates were never set up for this build (see the GitHub Actions workflow):
 * the manifest fetch just fails quietly and nothing happens - the app works exactly as before.
 *
 * On a phone set up as Device Owner, the update installs with no tap at all. On an ordinary phone, Android
 * shows its own "Install update?" confirmation once - that still works with no uninstall needed, because
 * every build from this CI is now signed with the same key (see build.gradle.kts in each app module).
 */
object AppUpdate {
    private const val MANIFEST_URL = "https://guardianflow-updates.pages.dev/update.json"
    const val ACTION_INSTALL_RESULT = "com.guardianflow.core.update.INSTALL_RESULT"

    private data class Manifest(val versionCode: Int, val apkUrl: String, val sha256: String)

    /** Does the whole thing: check, download, verify the file matches what the manifest promised, then
     *  install. Safe to call from a background worker; never throws. apkUrlKey/sha256Key let one shared
     *  function serve both apps ("kidsApkUrl"/"kidsSha256" or "parentApkUrl"/"parentSha256"). Returns true
     *  only if an install was actually started. */
    fun checkAndInstall(ctx: Context, currentVersionCode: Int, apkUrlKey: String, sha256Key: String): Boolean {
        val manifest = fetchManifest(apkUrlKey, sha256Key) ?: return false
        if (manifest.versionCode <= currentVersionCode) return false
        val bytes = download(manifest.apkUrl) ?: return false
        if (bytes.isEmpty()) return false
        val actualSha = sha256(bytes)
        if (!actualSha.equals(manifest.sha256, ignoreCase = true)) return false
        return install(ctx, bytes)
    }

    private fun fetchManifest(apkUrlKey: String, sha256Key: String): Manifest? = try {
        val conn = URL(MANIFEST_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val o = org.json.JSONObject(text)
        Manifest(o.getInt("versionCode"), o.getString(apkUrlKey), o.getString(sha256Key))
    } catch (e: Exception) { null }

    private fun download(url: String): ByteArray? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        val out = ByteArrayOutputStream()
        conn.inputStream.use { it.copyTo(out) }
        conn.disconnect()
        out.toByteArray()
    } catch (e: Exception) { null }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun install(ctx: Context, apkBytes: ByteArray): Boolean = try {
        val installer = ctx.packageManager.packageInstaller
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val isOwner = try { dpm?.isDeviceOwnerApp(ctx.packageName) == true } catch (e: Exception) { false }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (isOwner && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Only takes effect for the device owner app - Android ignores this and still asks for
            // confirmation for every other app, exactly as it should.
            try { params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) } catch (e: Exception) {}
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        session.openWrite("gf_update", 0, apkBytes.size.toLong()).use { out ->
            out.write(apkBytes)
            session.fsync(out)
        }
        val intent = Intent(ctx, InstallResultReceiver::class.java).setAction(ACTION_INSTALL_RESULT).setPackage(ctx.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(ctx, 1, intent, flags)
        session.commit(pi.intentSender)
        session.close()
        true
    } catch (e: Exception) { false }
}

/** Only fires for the install this app itself started (see the PendingIntent above). If Android needs the
 *  person to confirm the install (every phone that is not set up as Device Owner), this opens that
 *  confirmation screen; otherwise there is nothing left to do here. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { confirm?.let { context.startActivity(it) } } catch (e: Exception) { /* they can still open the app and it will ask again next check */ }
        }
    }
}
