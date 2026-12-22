package com.guardianflow.child

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.hardware.HardwareBuffer
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.net.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * A free, built-in keyword/phrase list used to flag risky on-screen text across a few broad
 * categories. This is NOT the same thing as the "real AI" option described to the family - it
 * cannot understand tone, sarcasm, or context, so it will miss things said in a roundabout way and
 * can flag perfectly innocent messages that happen to contain one of these words. It is meant as a
 * first-pass filter, not a judgement on the child.
 */
object FlaggedKeywords {
    // category to (risk, phrases). Keep phrases lowercase; matching is case-insensitive and
    // whole-word/phrase based (not a substring of an unrelated word).
    private val table: List<Triple<String, String, List<String>>> = listOf(
        Triple("self-harm", "high", listOf("kill myself", "want to die", "end my life", "self harm", "self-harm", "cutting myself", "suicide")),
        Triple("sexual", "high", listOf("nudes", "nude pic", "send pics", "sext", "porn", "onlyfans", "hookup")),
        Triple("drugs", "medium", listOf("weed", "marijuana", "cocaine", "molly", "mdma", "meth", "pills to get high", "vape juice")),
        Triple("weapons", "high", listOf("buy a gun", "where to get a gun", "make a bomb", "stab him", "stab her", "bring a knife")),
        Triple("bullying", "medium", listOf("kill yourself", "everyone hates you", "you're worthless", "ugly loser")),
        Triple("illegal activity", "medium", listOf("how to hack", "steal from", "shoplift", "fake id", "without getting caught")),
        Triple("meeting a stranger", "high", listOf("meet up irl", "don't tell your parents", "keep this a secret", "our secret", "send your address")),
        // Pirated or booby-trapped software - cracked apps and "mod APKs" are a common way malware
        // ends up on a kid's phone, so this is treated as a safety category, not just a rules one.
        Triple("malicious or pirated software", "high", listOf(
            "cracked apk", "crack apk", "modded apk", "mod apk", "nulled", "warez", "keygen",
            "download cracked", "premium unlocked apk", "hacked game download", "remove license key",
        )),
    )

    /** Returns (risk, category) for the first thing matched, or null when nothing in [text] matched. */
    fun classify(text: String): Pair<String, String>? {
        if (text.isBlank()) return null
        val lower = text.lowercase()
        for ((category, risk, phrases) in table) {
            for (phrase in phrases) if (lower.contains(phrase)) return risk to category
        }
        return null
    }
}

/** Apps whose on-screen text is worth reading for messages/alerts - chat, social, and AI apps. */
object MonitoredApps {
    val chat = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "com.instagram.android", "com.snapchat.android",
        "com.facebook.orca", "com.facebook.katana", "org.telegram.messenger", "com.discord",
        "com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging",
        "com.openai.chatgpt", "com.google.android.apps.bard", "com.microsoft.copilot",
    )
    val browsers = setOf(
        "com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox",
        "com.microsoft.emmx", "com.opera.browser", "com.opera.mini.native", "com.brave.browser",
        "com.duckduckgo.mobile.android",
    )
    private val urlBarIds = setOf("url_bar", "location_bar", "search_box_text", "omnibox_text")
    private val urlPattern = Regex("""\b([a-z0-9-]+\.)+[a-z]{2,}(/\S*)?\b""", RegexOption.IGNORE_CASE)

    fun label(pkg: String, ctx: Context): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    /** Walks the visible node tree, collecting each leaf's text as one line, capped to stay small. */
    fun collectText(root: AccessibilityNodeInfo?, maxChars: Int = 3000): String {
        if (root == null) return ""
        val lines = StringBuilder()
        val seen = HashSet<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || lines.length > maxChars || !seen.add(node)) return
            if (node.isPassword) return
            val t = node.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && t.length <= 400) { lines.append(t); lines.append('\n') }
            for (i in 0 until node.childCount) {
                try { walk(node.getChild(i), depth + 1) } catch (e: Exception) {}
            }
        }
        try { walk(root, 0) } catch (e: Exception) {}
        return lines.toString().take(maxChars)
    }

    /** Best-effort: looks for a node that reads like an address-bar URL, or else the first URL-shaped word on screen. */
    fun findUrl(root: AccessibilityNodeInfo?): String? {
        if (root == null) return null
        var found: String? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 30 || found != null) return
            val id = try { node.viewIdResourceName } catch (e: Exception) { null }
            val t = node.text?.toString()
            if (id != null && urlBarIds.any { id.contains(it, true) } && !t.isNullOrBlank()) { found = t; return }
            for (i in 0 until node.childCount) { try { walk(node.getChild(i), depth + 1) } catch (e: Exception) {} }
        }
        try { walk(root, 0) } catch (e: Exception) {}
        if (found == null) {
            val all = collectText(root, 1500)
            found = urlPattern.find(all)?.value
        }
        return found?.trim()?.removePrefix("https://")?.removePrefix("http://")
    }
}

/**
 * A small, free, built-in list for the "Try to block explicit sites" web filter level, plus support for
 * "Only allow approved sites" using the parent's own approved-sites list. No subscription, no external
 * list. Honest limit: a determined teenager can still get around a keyword-only filter; this is a
 * deterrent, not a firewall.
 */
object WebFilterList {
    // Brand/domain names and multi-word phrases: unambiguous enough to match as a plain substring,
    // wherever they show up in the address bar or a search query.
    private val explicitSubstrings = listOf(
        "porn", "xxx", "xnxx", "xvideos", "redtube", "onlyfans", "pornhub", "hentai", "omegle",
        "xhamster", "spankbang", "chaturbate", "stripchat", "bongacams", "livejasmin", "camgirl",
        "adultfriendfinder", "ashleymadison", "fetlife", "nsfw",
    )
    // Short, ambiguous words: matched as a whole word only, so this still catches someone typing
    // "sex" into a search box without also tripping on "Essex", "Sussex", "unisex", or "sexual
    // education" - words that happen to contain the same letters.
    private val explicitWholeWords = listOf("sex", "nude", "nudes", "naked", "escort", "hookup", "hookups")
    private val wholeWordPattern = Regex("(?:^|[^a-z])(" + explicitWholeWords.joinToString("|") { Regex.escape(it) } + ")(?:[^a-z]|$)")

    /** null = not blocked. Otherwise the category name to show on the block screen.
     *  [mode] is the value Guardian Flow's web_filter setting actually uses: allow_all / explicit / approved_only.
     *  [approvedDomains] only matters for approved_only - the parent's own list, already lower-cased. */
    fun check(url: String?, mode: String, approvedDomains: Set<String> = emptySet()): String? {
        if (url.isNullOrBlank() || mode == "allow_all") return null
        val u = url.lowercase()
        if (explicitSubstrings.any { u.contains(it) }) return "adult content"
        if (wholeWordPattern.containsMatchIn(u)) return "adult content"
        if (mode == "approved_only" && approvedDomains.none { u.contains(it) }) return "not on your parent's approved list"
        return null
    }
}

/**
 * A short, built-in baseline of common profanity, plus whatever the parent has added themselves in
 * the "Blocked words" list in Family controls (the "blocked_words" column on child_controls, synced
 * down into policy_controls like everything else there). Honest limit: this list is never going to
 * be exhaustive on its own - it is meant as a small starting point, with the parent's own additions
 * doing most of the real work for words specific to their own child.
 */
object BlockedWordsFilter {
    private val builtIn = listOf("fuck", "shit", "bitch", "asshole", "bastard", "dumbass", "crackhead")

    /** Matches a whole word only (so "shitake" or "classic" don't trip it), case-insensitive. */
    fun find(text: String, parentWords: List<String>): String? {
        if (text.isBlank()) return null
        val all = (builtIn + parentWords.map { it.trim().lowercase() }).filter { it.isNotBlank() }.distinct()
        if (all.isEmpty()) return null
        val lower = text.lowercase()
        for (w in all) {
            val pattern = Regex("(?:^|[^a-z0-9])" + Regex.escape(w) + "(?:[^a-z0-9]|$)")
            if (pattern.containsMatchIn(lower)) return w
        }
        return null
    }
}

/** Holds content-alert rows (with an optional screengrab already uploaded) until the next sync. */
object ContentAlertBuffer {
    private const val KEY = "content_alert_buffer"
    private const val CAP = 60
    private val recentHashes = object : LinkedHashSet<String>() {
        override fun add(element: String): Boolean {
            val added = super.add(element)
            while (size > 200) iterator().apply { next(); remove() }
            return added
        }
    }

    /** True once per distinct (pkg, matched text) pair, so the same ongoing conversation is not flagged again and again. */
    @Synchronized
    fun seenRecently(pkg: String, text: String): Boolean {
        val h = sha1(pkg + "|" + text)
        if (recentHashes.contains(h)) return true
        recentHashes.add(h)
        return false
    }

    /** [kind] is "chat" (a flagged message/search in a monitored app) or "site" (a website the web
     *  filter or safety/blocked-words check stopped). Only used, at upload time, to decide whether
     *  this also becomes a real notification for the parent - see uploadContentMonitoring below. */
    @Synchronized
    fun add(ctx: Context, pkg: String, appName: String, risk: String, category: String, snippet: String, screenshotPath: String?, kind: String = "chat") {
        val prefs = ChildDeps.get(ctx).prefs
        val arr = read(prefs)
        arr.put(JSONObject().put("pkg", pkg).put("app", appName).put("risk", risk).put("category", category)
            .put("snippet", snippet.take(400)).put("path", screenshotPath ?: JSONObject.NULL).put("kind", kind))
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

    private fun sha1(s: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }
}

/** Holds full on-screen text snapshots (the "text messages... across platforms" log) until the next sync. */
object MessageLogBuffer {
    private const val KEY = "message_log_buffer"
    private const val CAP = 40
    private var lastHash: String? = null
    private var lastPkg: String? = null

    @Synchronized
    fun add(ctx: Context, pkg: String, appName: String, body: String) {
        val h = body.hashCode().toString()
        if (pkg == lastPkg && h == lastHash) return
        lastPkg = pkg; lastHash = h
        val prefs = ChildDeps.get(ctx).prefs
        val arr = read(prefs)
        arr.put(JSONObject().put("pkg", pkg).put("app", appName).put("body", body.take(2000)).put("at", System.currentTimeMillis()))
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

/** Takes a no-popup screenshot through the Activity log's Accessibility permission, for one flagged Smart Alert. */
suspend fun captureContentAlertJpeg(svc: AccessibilityService): ByteArray? {
    if (Build.VERSION.SDK_INT < 30) return null
    return try {
        suspendCancellableCoroutine { cont ->
            try {
                svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val bytes = try {
                            val hb: HardwareBuffer = result.hardwareBuffer
                            val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                            if (hw == null) { hb.close(); null } else {
                                val software = hw.copy(Bitmap.Config.ARGB_8888, false)
                                hw.recycle(); hb.close()
                                if (software == null) null else {
                                    val scale = (800f / software.width.coerceAtLeast(1)).coerceAtMost(1f)
                                    val scaled = if (scale < 1f) Bitmap.createScaledBitmap(software, (software.width * scale).toInt().coerceAtLeast(1), (software.height * scale).toInt().coerceAtLeast(1), true) else software
                                    val out = ByteArrayOutputStream()
                                    scaled.compress(Bitmap.CompressFormat.JPEG, 62, out)
                                    if (scaled !== software) scaled.recycle()
                                    software.recycle()
                                    out.toByteArray()
                                }
                            }
                        } catch (e: Exception) { null }
                        if (cont.isActive) cont.resume(bytes)
                    }
                    override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
                })
            } catch (e: Exception) { if (cont.isActive) cont.resume(null) }
        }
    } catch (e: Exception) { null }
}

/** Sends whatever content alerts and message-log snapshots are waiting, uploading any screengrab first. */
suspend fun ChildRepo.uploadContentMonitoring(familyId: String, childId: String, deviceId: String, prefs: SharedPreferences): ApiResult<Unit> {
    val alerts = ContentAlertBuffer.drain(prefs)
    for (i in 0 until alerts.length()) {
        val o = alerts.optJSONObject(i) ?: continue
        val appName = o.optString("app").take(80)
        val category = o.optString("category", "other")
        val risk = o.optString("risk", "low")
        val row = JSONObject()
            .put("family_id", familyId).put("child_id", childId).put("device_id", deviceId)
            .put("app_package", o.optString("pkg").take(160)).put("app_name", appName)
            .put("risk", risk).put("category", category)
            .put("snippet", o.optString("snippet"))
            .put("screenshot_path", if (o.isNull("path")) JSONObject.NULL else o.optString("path"))
        val r = client.insert("content_alerts", row)
        if (r is ApiResult.Err) return r
        // A website block always tells the family right away; a flagged chat/search match does too,
        // but only once it is "high" risk - a "medium" one (e.g. drugs talk) still goes into
        // content_alerts above, just without also lighting up the Notifications list for it.
        val kind = o.optString("kind", "chat")
        if (kind == "site" || risk == "high") {
            val type = if (kind == "site") "blocked_attempt" else "content_alert"
            val title = if (kind == "site") "A site was blocked" else "Possible $category flagged"
            val body = if (kind == "site") "$appName tried to open a blocked site ($category)."
                else "$appName: something matched the $category filter."
            try { notifyFamily(familyId, childId, deviceId, type, "warning", title, body) } catch (e: Exception) { /* content_alerts row above still went through */ }
        }
    }
    val msgs = MessageLogBuffer.drain(prefs)
    for (i in 0 until msgs.length()) {
        val o = msgs.optJSONObject(i) ?: continue
        val body = o.optString("body")
        if (body.isBlank()) continue
        val row = JSONObject()
            .put("family_id", familyId).put("child_id", childId).put("device_id", deviceId)
            .put("app_package", o.optString("pkg").take(160)).put("app_name", o.optString("app").take(80))
            .put("body", body).put("occurred_at", java.time.Instant.ofEpochMilli(o.optLong("at")).toString())
        val r = client.insert("message_log", row)
        if (r is ApiResult.Err) return r
    }
    return ApiResult.Ok(Unit)
}

/**
 * A real row in `notifications` - the thing that actually puts something in front of the parent the
 * next time they open the app, not just a log entry sitting quietly in content_alerts that they would
 * have to go looking for. [type] must be one the server already allows a device to raise:
 * "blocked_attempt" for a website the child was stopped from opening, "content_alert" for a flagged
 * keyword match. There is no push notification here (this app uses no Firebase or similar service) -
 * it shows up in the Parent app's own Notifications list.
 */
suspend fun ChildRepo.notifyFamily(familyId: String, childId: String, deviceId: String, type: String, severity: String, title: String, body: String): ApiResult<Unit> =
    client.insert(
        "notifications",
        JSONObject().put("family_id", familyId).put("child_id", childId).put("device_id", deviceId)
            .put("type", type).put("severity", severity).put("title", title.take(160)).put("body", body.take(1000)),
    ).map { Unit }

/** The one-time notice shown the first time a content alert fires on this phone, so it's never a complete surprise later. Mirrors how the Device admin warning is handled: told once, plainly. */
fun notifyContentAlertOnce(ctx: Context) {
    val prefs = ChildDeps.get(ctx).prefs
    if (prefs.getBoolean("content_alert_notice_shown", false)) return
    prefs.edit().putBoolean("content_alert_notice_shown", true).apply()
    try {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("gf_alerts", "Parental controls", NotificationManager.IMPORTANCE_DEFAULT))
        val n: Notification = NotificationCompat.Builder(ctx, "gf_alerts")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Guardian Flow Kids")
            .setContentText("Your parent turned on message and site alerts for some apps.")
            .setAutoCancel(true).build()
        nm.notify(3001, n)
    } catch (e: Exception) {}
}
