package com.guardianflow.child

import android.accessibilityservice.AccessibilityService
import android.content.SharedPreferences
import android.view.accessibility.AccessibilityEvent
import com.guardianflow.core.net.ApiResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * A silent, text-only log of which app was open and what its on-screen title said (such as a YouTube video title).
 * On top of that (only when a parent has turned the relevant setting on for this child), it reads the on-screen
 * text of a handful of chat/social/AI apps - for the full message-text log and for free keyword-based Smart
 * Alerts - and the address bar of a few browsers, both for the parent's chosen website filter level and for the
 * same safety keywords/blocked-words list, which are checked on every browser no matter what that filter level
 * is set to. No picture is taken unless something actually gets flagged or a site gets blocked, and no password
 * or input field is ever read. Turned on once in Settings; after that it needs no
 * question from the app and shows nothing on the child's phone (beyond the one-time notice in
 * notifyContentAlertOnce).
 */
class ActivityLogService : AccessibilityService() {
    private var curPkg: String? = null
    private var curTitle: String = ""
    private var curStart: Long = 0L
    private val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lastContentScanMs = HashMap<String, Long>()
    private var lastBrowserCheckMs = 0L

    // Apps whose on-screen text is never logged: this app itself, the keyboard, system settings and the lock screen.
    private val skip = setOf("com.guardianflow.child", "com.android.systemui", "com.android.inputmethod.latin")

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return

        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Closes the uninstall / "deactivate device admin" page the instant it opens, before anything can be
            // tapped on it. This runs the moment the page appears, not on the every-couple-of-seconds check in
            // Enforcement.kt (which stays on as a backup for phones where Activity log is off) — that gap in timing
            // is exactly what let a fast tap slip through before.
            if (SettingsGuard.isProtectedPage(pkg, e.className?.toString())) {
                val prefs = try { ChildDeps.get(this).prefs } catch (ex: Exception) { null }
                val okUntil = try { prefs?.getLong("settings_ok_until", 0L) ?: 0L } catch (ex: Exception) { 0L }
                val cls = e.className?.toString() ?: ""
                val allowedClass = try { prefs?.getString("settings_ok_class", null) } catch (ex: Exception) { null }
                when {
                    System.currentTimeMillis() > okUntil -> {
                        try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (ex: Exception) {}
                    }
                    allowedClass == null -> {
                        // The first protected page seen inside the window is the one screen Guardian Flow itself
                        // just opened (the setup flow always opens exactly one). Remember which page that was so
                        // this same page can keep loading, dialogs included - but nothing else gets a free pass.
                        try { prefs?.edit()?.putString("settings_ok_class", cls)?.apply() } catch (ex: Exception) {}
                    }
                    cls == allowedClass -> { /* same intended page continuing to load - let it be */ }
                    else -> {
                        // A second, different protected page inside the same window - this is a hop to an
                        // unintended screen (e.g. Location settings onward to App Info), not a continuation of
                        // the first. Block it and close the window immediately so it can't be used again.
                        try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (ex: Exception) {}
                        try { prefs?.edit()?.putLong("settings_ok_until", 0L)?.remove("settings_ok_class")?.apply() } catch (ex: Exception) {}
                    }
                }
            }

            if (pkg in skip || pkg.contains("settings", true) || pkg.contains("permissioncontroller", true)) { closeCurrent(); return }
            val src = e.source
            if (src?.isPassword == true) { src.recycle(); return }
            src?.recycle()
            val title = e.text?.joinToString(" ") { it ?: "" }?.trim()?.take(140) ?: ""
            if (pkg != curPkg || title != curTitle) { closeCurrent(); curPkg = pkg; curTitle = title; curStart = System.currentTimeMillis() }
        }

        if (pkg in skip || pkg.contains("settings", true) || pkg.contains("permissioncontroller", true)) return
        scanContent(pkg)
    }

    /** Message-log / Smart Alerts text scan (chat & social apps) and the website filter check (browsers). Throttled per app so a
     *  busy chat screen is not re-read on every single character typed. */
    private fun scanContent(pkg: String) {
        val now = System.currentTimeMillis()
        val controls = try { JSONObject(ChildDeps.get(this).prefs.getString("policy_controls", "{}") ?: "{}") } catch (ex: Exception) { JSONObject() }
        val wantMessages = controls.optBoolean("monitor_messages_enabled", false)
        val wantAlerts = controls.optBoolean("smart_alerts_enabled", false)
        if (pkg in MonitoredApps.chat && (wantMessages || wantAlerts)) {
            val last = lastContentScanMs[pkg] ?: 0L
            if (now - last < 4000L) return
            lastContentScanMs[pkg] = now
            val root = try { rootInActiveWindow } catch (ex: Exception) { null }
            val text = try { MonitoredApps.collectText(root) } finally { try { root?.recycle() } catch (ex: Exception) {} }
            if (text.isBlank()) return
            val appName = label(pkg)
            if (wantMessages) MessageLogBuffer.add(this, pkg, appName, text)
            if (wantAlerts) {
                val hit = FlaggedKeywords.classify(text)
                if (hit != null && !ContentAlertBuffer.seenRecently(pkg, text)) {
                    val (risk, category) = hit
                    notifyContentAlertOnce(this)
                    monitorScope.launch {
                        val path = try { uploadAlertScreenshot() } catch (ex: Exception) { null }
                        ContentAlertBuffer.add(this@ActivityLogService, pkg, appName, risk, category, text, path)
                    }
                }
            }
        } else if (pkg in MonitoredApps.browsers) {
            val webFilterMode = controls.optString("web_filter", "allow_all")
            if (now - lastBrowserCheckMs < 2000L) return
            lastBrowserCheckMs = now
            val root = try { rootInActiveWindow } catch (ex: Exception) { null }
            val url = try { MonitoredApps.findUrl(root) } finally { try { root?.recycle() } catch (ex: Exception) {} }
            val appName = label(pkg)
            // The "background logging of web browsing" the family asked for - one line per site visited,
            // same message_log table and same toggle as chat/social messages, so there is one history to look at.
            if (wantMessages && !url.isNullOrBlank()) MessageLogBuffer.add(this, pkg, appName, "Visited: $url")

            // Three checks, run every time regardless of the web filter setting: the parent's own
            // filter level (adult content, or the approved-sites list), the same free keyword safety
            // net used for chat apps (self-harm, weapons, malicious/pirated software, and so on - a
            // safety floor, not a "sites style" preference), and the "Blocked words" list (a small
            // built-in baseline plus whatever the parent has added for this child).
            val approved = try {
                val arr = JSONArray(ChildDeps.get(this).prefs.getString("approved_domains", "[]") ?: "[]")
                (0 until arr.length()).mapNotNull { arr.optString(it) }.toSet()
            } catch (ex: Exception) { emptySet() }
            val parentWords = (controls.optJSONArray("blocked_words") ?: JSONArray()).let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it) } }
            val safetyHit = url?.let { FlaggedKeywords.classify(it) }
            val wordHit = if (safetyHit == null) url?.let { BlockedWordsFilter.find(it, parentWords) } else null
            val adultHit = if (safetyHit == null && wordHit == null && webFilterMode != "allow_all") WebFilterList.check(url, webFilterMode, approved) else null
            val category = safetyHit?.second ?: (if (wordHit != null) "blocked word" else adultHit)
            val risk = safetyHit?.first ?: (if (wordHit != null) "medium" else if (adultHit != null) "high" else null)
            ChildDeps.get(this).prefs.edit().putString("blocked_site_category", category ?: "").apply()
            if (category != null && !url.isNullOrBlank() && !ContentAlertBuffer.seenRecently(pkg, url)) {
                notifyContentAlertOnce(this)
                monitorScope.launch {
                    val path = try { uploadAlertScreenshot() } catch (ex: Exception) { null }
                    ContentAlertBuffer.add(this@ActivityLogService, pkg, appName, risk ?: "medium", category, "Tried to open: $url", path, kind = "site")
                }
            }
        }
    }

    private suspend fun uploadAlertScreenshot(): String? {
        val bytes = captureContentAlertJpeg(this) ?: return null
        val d = ChildDeps.get(applicationContext)
        val fam = d.prefs.getString("family_id", "") ?: ""
        val dev = d.prefs.getString("device_id", "") ?: ""
        if (fam.isBlank() || dev.isBlank()) return null
        val path = "$fam/$dev/alert_${System.currentTimeMillis()}.jpg"
        return if (d.client.uploadObject("content-alerts", path, bytes, "image/jpeg") is ApiResult.Ok) path else null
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
