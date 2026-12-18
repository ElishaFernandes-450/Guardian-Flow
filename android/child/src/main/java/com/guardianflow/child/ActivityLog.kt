package com.guardianflow.child

import android.accessibilityservice.AccessibilityService
import android.content.SharedPreferences
import android.view.accessibility.AccessibilityEvent
import com.guardianflow.core.net.ApiResult
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * A silent, text-only log of which app was open and what its on-screen title said (such as a YouTube video title).
 * No picture is taken and no password or input field is ever read. Turned on once in Settings; after that it needs
 * no question from the app and shows nothing on the child's phone.
 */
class ActivityLogService : AccessibilityService() {
    private var curPkg: String? = null
    private var curTitle: String = ""
    private var curStart: Long = 0L

    // Apps whose on-screen text is never logged: this app itself, the keyboard, system settings and the lock screen.
    private val skip = setOf("com.guardianflow.child", "com.android.systemui", "com.android.inputmethod.latin")

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return

        // Closes the uninstall / "deactivate device admin" page the instant it opens, before anything can be
        // tapped on it. This runs the moment the page appears, not on the every-couple-of-seconds check in
        // Enforcement.kt (which stays on as a backup for phones where Activity log is off) — that gap in timing
        // is exactly what let a fast tap slip through before.
        if (SettingsGuard.isProtectedPage(pkg, e.className?.toString())) {
            val okUntil = try { ChildDeps.get(this).prefs.getLong("settings_ok_until", 0L) } catch (ex: Exception) { 0L }
            if (System.currentTimeMillis() > okUntil) {
                try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (ex: Exception) {}
            }
        }

        if (pkg in skip || pkg.contains("settings", true) || pkg.contains("permissioncontroller", true)) { closeCurrent(); return }
        val src = e.source
        if (src?.isPassword == true) { src.recycle(); return }
        src?.recycle()
        val title = e.text?.joinToString(" ") { it ?: "" }?.trim()?.take(140) ?: ""
        if (pkg == curPkg && title == curTitle) return
        closeCurrent()
        curPkg = pkg; curTitle = title; curStart = System.currentTimeMillis()
    }

    private fun closeCurrent() {
        val pkg = curPkg
        if (pkg != null && System.currentTimeMillis() - curStart >= 3000L) {
            ActivityLogBuffer.add(this, pkg, label(pkg), curTitle, curStart, System.currentTimeMillis())
        }
        curPkg = null; curTitle = ""; curStart = 0L
    }

    private fun label(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (ex: Exception) { pkg }

    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onInterrupt() { closeCurrent() }
    override fun onDestroy() { closeCurrent(); instance = null; super.onDestroy() }

    companion object {
        /** Set while this service is turned on, so live screen can use it instead of asking Android to share the screen. */
        @Volatile var instance: ActivityLogService? = null
    }
}

/** Holds finished entries on this phone until the next sync, about every 2 minutes, then clears what was sent. */
object ActivityLogBuffer {
    private const val KEY = "activity_buffer"
    private const val CAP = 150

    @Synchronized
    fun add(ctx: android.content.Context, pkg: String, app: String, title: String, start: Long, end: Long) {
        val prefs = ChildDeps.get(ctx).prefs
        val arr = read(prefs)
        arr.put(JSONObject().put("pkg", pkg).put("app", app).put("title", title).put("start", start).put("end", end))
        while (arr.length() > CAP) arr.remove(0)
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    @Synchronized
    fun drain(prefs: SharedPreferences): JSONArray {
        val arr = read(prefs)
        prefs.edit().remove(KEY).apply()
        return arr
    }

    private fun read(prefs: SharedPreferences): JSONArray = try { JSONArray(prefs.getString(KEY, null) ?: "[]") } catch (e: Exception) { JSONArray() }
}

/** Sends whatever is waiting to the family. Only text (app name and on-screen title) ever leaves the phone — never a picture. */
suspend fun ChildRepo.uploadActivityLog(familyId: String, childId: String, deviceId: String, prefs: SharedPreferences): ApiResult<Unit> {
    val rows = ActivityLogBuffer.drain(prefs)
    for (i in 0 until rows.length()) {
        val o = rows.optJSONObject(i) ?: continue
        val row = JSONObject()
            .put("family_id", familyId).put("child_id", childId).put("device_id", deviceId)
            .put("package_id", o.optString("pkg").take(200)).put("app_name", o.optString("app").take(120))
            .put("title", o.optString("title").take(140))
            .put("started_at", Instant.ofEpochMilli(o.optLong("start")).toString())
            .put("ended_at", Instant.ofEpochMilli(o.optLong("end")).toString())
        val r = client.insert("app_activity_log", row)
        if (r is ApiResult.Err) return r
    }
    return ApiResult.Ok(Unit)
}
