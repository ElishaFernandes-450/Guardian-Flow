package com.guardianflow.child

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.Manifest
import com.guardianflow.core.net.map
import com.guardianflow.core.perm.Perm
import com.guardianflow.core.perm.PermissionChecks
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.text.InputFilter
import android.text.InputType
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.policy.Policy
import com.guardianflow.core.policy.PolicyEngine
import com.guardianflow.core.policy.Reason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Reads the rules the parent saved. The last copy is kept on the phone so the rules still work with no internet. */
object PolicyStore {
    private fun mins(t: String?, fallback: Int): Int =
        try { LocalTime.parse((t ?: "").take(5)).let { it.hour * 60 + it.minute } } catch (e: Exception) { fallback }

    fun parse(controls: JSONObject, rules: JSONArray, locationSharing: Boolean = false, appCategories: Map<String, String> = emptyMap()): Policy {
        val keys = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        val w = controls.optJSONObject("weekly_limits")
        val days = controls.optJSONArray("school_days")
        val schoolDays = if (days == null) setOf(1, 2, 3, 4, 5) else (0 until days.length()).mapNotNull { i -> keys.indexOf(days.optString(i)).takeIf { it >= 0 }?.plus(1) }.toSet()
        val bonus = if (controls.isNull("bonus_until")) 0L else try { java.time.OffsetDateTime.parse(controls.getString("bonus_until")).toInstant().toEpochMilli() } catch (e: Exception) { 0L }
        val blocked = HashSet<String>(); val unlimited = HashSet<String>(); val limits = HashMap<String, Int>()
        for (i in 0 until rules.length()) {
            val r = rules.optJSONObject(i) ?: continue
            val pkg = r.optString("package_id", "")
            when (r.optString("rule", "")) {
                "block" -> blocked.add(pkg); "allow" -> unlimited.add(pkg)
                "limit" -> if (!r.isNull("daily_limit_minutes")) limits[pkg] = r.optInt("daily_limit_minutes")
            }
        }
        // A whole category the parent blocked (Games, Social, etc.) blocks every app in it, except one the
        // parent explicitly allowed or gave its own limit to - that explicit, per-app choice always wins.
        val blockedCats = (controls.optJSONArray("blocked_categories") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
        if (blockedCats.isNotEmpty()) {
            for ((pkg, cat) in appCategories) {
                if (cat in blockedCats && pkg !in unlimited && pkg !in limits) blocked.add(pkg)
            }
        }
        return Policy(
            version = controls.optString("updated_at", ""),
            locked = !controls.isNull("locked_at"),
            lockAllowsUnlimitedApps = controls.optString("lock_mode", "emergency_only") == "unlimited_apps",
            bonusUntilMs = bonus,
            dailyEnabled = controls.optBoolean("daily_limit_enabled", false),
            weeklyMinutes = keys.map { w?.optInt(it, 120) ?: 120 },
            todayMinutes = if (controls.isNull("today_limit_minutes")) null else controls.optInt("today_limit_minutes"),
            todayDate = if (controls.isNull("today_limit_date")) null else controls.optString("today_limit_date"),
            downtimeEnabled = controls.optBoolean("downtime_enabled", false),
            downtimeStartMin = mins(controls.optString("downtime_start"), 21 * 60), downtimeEndMin = mins(controls.optString("downtime_end"), 7 * 60),
            schoolEnabled = controls.optBoolean("school_enabled", false),
            schoolStartMin = mins(controls.optString("school_start"), 8 * 60), schoolEndMin = mins(controls.optString("school_end"), 15 * 60),
            schoolDays = schoolDays, blocked = blocked, appLimitMinutes = limits, unlimited = unlimited,
            locationSharing = locationSharing,
            emergencyContacts = (controls.optJSONArray("emergency_contacts") ?: JSONArray()).let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("name", "") to it.optString("number", "") }.filter { it.second.isNotBlank() }
            },
        )
    }

    private fun categoryMap(prefs: SharedPreferences): Map<String, String> = try {
        val a = JSONArray(prefs.getString("policy_categories", "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.associate { it.optString("package_id") to it.optString("category", "other") }
    } catch (e: Exception) { emptyMap() }

    fun cached(prefs: SharedPreferences): Policy? {
        val c = prefs.getString("policy_controls", null) ?: return null
        return try { parse(JSONObject(c), JSONArray(prefs.getString("policy_rules", "[]")), prefs.getBoolean("policy_loc", false), categoryMap(prefs)) } catch (e: Exception) { null }
    }

    /** Asks the server. Returns null when there is no internet; the caller then keeps the last copy. */
    suspend fun fetch(ctx: Context): Policy? {
        val deps = ChildDeps.get(ctx)
        val childId = deps.prefs.getString("child_id", "") ?: ""
        if (childId.isBlank()) return null
        val c = (deps.client.select("child_controls", "select=*&child_id=eq.$childId") as? ApiResult.Ok)?.value?.optJSONObject(0) ?: return null
        val rules = (deps.client.select("app_rules", "select=package_id,rule,daily_limit_minutes&child_id=eq.$childId") as? ApiResult.Ok)?.value ?: JSONArray()
        val loc = (deps.client.select("children", "select=location_sharing_enabled&id=eq.$childId") as? ApiResult.Ok)?.value?.optJSONObject(0)?.optBoolean("location_sharing_enabled", false)
            ?: deps.prefs.getBoolean("policy_loc", false)
        deps.prefs.edit().putString("policy_controls", c.toString()).putString("policy_rules", rules.toString()).putBoolean("policy_loc", loc)
            .putLong("policy_fetched_ms", System.currentTimeMillis()).apply()
        // Cached separately (not part of Policy) so the call-screening service, which must answer in an instant
        // and cannot wait on the network, always has the latest "block" list ready on the phone.
        val numberRules = (deps.client.select("call_number_rules", "select=number,action&child_id=eq.$childId") as? ApiResult.Ok)?.value
        if (numberRules != null) {
            val blocked = JSONArray()
            for (i in 0 until numberRules.length()) {
                val r = numberRules.optJSONObject(i) ?: continue
                if (r.optString("action") == "block") blocked.put(normalizePhoneNumber(r.optString("number")))
            }
            deps.prefs.edit().putString("blocked_numbers", blocked.toString()).apply()
        }
        // The parent's own "approved sites" list, for the "Only allow approved sites" web filter level.
        val webRules = (deps.client.select("web_filter_rules", "select=domain,action&child_id=eq.$childId") as? ApiResult.Ok)?.value
        if (webRules != null) {
            val approved = JSONArray()
            for (i in 0 until webRules.length()) {
                val r = webRules.optJSONObject(i) ?: continue
                if (r.optString("action") == "allow") approved.put(r.optString("domain").lowercase())
            }
            deps.prefs.edit().putString("approved_domains", approved.toString()).apply()
        }
        // Package -> category, so a whole-category block (Games, Social, ...) can be applied on-device with no
        // extra network round-trip at enforcement time.
        val installed = (deps.client.select("installed_apps", "select=package_id,category&child_id=eq.$childId&uninstalled_at=is.null") as? ApiResult.Ok)?.value
        if (installed != null) deps.prefs.edit().putString("policy_categories", installed.toString()).apply()
        // Safe zones the parent set up for this child (or the whole family). Cached so a missed check-in still
        // has the latest zones ready next tick.
        val geo = (deps.client.select("geofences", "select=id,name,lat,lng,radius_m,notify_on&enabled=eq.true&or=(child_id.eq.$childId,child_id.is.null)") as? ApiResult.Ok)?.value
        if (geo != null) deps.prefs.edit().putString("policy_geofences", geo.toString()).apply()
        return parse(c, rules, loc, categoryMap(deps.prefs))
    }
}

/**
 * How long each app was on screen today, worked out from Android's app-switch events. Needs "Usage access".
 * It only reads the new events each time, so it stays light on the battery.
 */
class UsageTracker(private val ctx: Context) {
    class Result(val perApp: Map<String, Int>, val total: Int, val foreground: String?, val foregroundClass: String? = null)

    private val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private var day: java.time.LocalDate? = null
    private var lastEnd = 0L
    private val per = HashMap<String, Long>()
    private val resumed = HashMap<String, Long>()
    private var fg: String? = null
    private var fgClass: String? = null

    @Suppress("DEPRECATION")
    fun update(zone: ZoneId, ignore: Set<String>): Result {
        val now = System.currentTimeMillis()
        val today = java.time.LocalDate.now(zone)
        if (day != today) {
            day = today; per.clear(); resumed.clear(); fg = null
            lastEnd = today.atStartOfDay(zone).toInstant().toEpochMilli()
        }
        val events = usm.queryEvents(lastEnd, now)
        if (events != null) {
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                val pkg = e.packageName ?: continue
                when (e.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                        // Only one app can really be in the foreground at a time. If another package is still
                        // sitting in `resumed` here, its MOVE_TO_BACKGROUND event never arrived — the process
                        // was killed, crashed, or otherwise dropped without it. Fold its elapsed time into `per`
                        // now, using this event's own timestamp as the moment it stopped being foreground,
                        // instead of leaving it in `resumed` to keep accumulating time forever against an app
                        // that is no longer actually in front (it would otherwise inflate that app's, and the
                        // day's, usage total on every tick until the day rolls over).
                        if (resumed.isNotEmpty()) {
                            resumed.keys.toList().forEach { stuckPkg ->
                                val s = resumed.remove(stuckPkg) ?: return@forEach
                                per[stuckPkg] = (per[stuckPkg] ?: 0L) + (e.timeStamp - s).coerceAtLeast(0L)
                            }
                        }
                        resumed[pkg] = e.timeStamp; fg = pkg; fgClass = e.className
                    }
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                        val s = resumed.remove(pkg)
                        if (s != null) per[pkg] = (per[pkg] ?: 0L) + (e.timeStamp - s).coerceAtLeast(0L)
                        if (fg == pkg) { fg = null; fgClass = null }
                    }
                }
            }
            lastEnd = now
        }
        val awake = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        val total = HashMap<String, Long>(per)
        if (awake) resumed.forEach { (pkg, s) -> total[pkg] = (total[pkg] ?: 0L) + (now - s).coerceAtLeast(0L) }
        val sec = total.filterKeys { it !in ignore }.mapValues { (it.value / 1000L).toInt() }
        return Result(sec, sec.values.sum(), if (awake) fg else null, if (awake) fgClass else null)
    }
}

/**
 * The full-screen message shown when the phone is locked, in bedtime, school time, or when one app must stop.
 * Like the Family Link lock screen: a lock, a title, one line, then PARENT ACCESS and EMERGENCY.
 */
class LockOverlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var shownFor: String? = null

    fun show(
        reason: Reason, appName: String, contacts: List<Pair<String, String>> = emptyList(),
        onAsk: () -> Unit = {}, onCode: ((String, (String) -> Unit) -> Unit)? = null,
    ) {
        main.post {
            if (!Settings.canDrawOverlays(ctx)) return@post
            val key = reason.name + appName + contacts.joinToString { it.second }
            if (view != null && shownFor == key) return@post
            hideNow()
            val light = 0xFFE8EAF0.toInt(); val dim = 0xFFB4B8C5.toInt()
            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(0xFF1F2128.toInt()); setPadding(64, 96, 64, 64)
            }
            fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
                text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, 12, 0, 12)
            }
            fun link(s: String, onClick: () -> Unit) = TextView(ctx).apply {
                text = s.uppercase(); textSize = 15f; setTextColor(light); gravity = Gravity.CENTER; letterSpacing = 0.08f
                setPadding(0, 36, 0, 36); setOnClickListener { onClick() }
            }
            val top = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            top.addView(label("\uD83D\uDD12", 54f, light))
            top.addView(label(reason.title, 32f, light))
            top.addView(label(reason.line, 16f, dim))
            if (appName.isNotBlank()) top.addView(label(appName, 13f, dim))
            root.addView(top, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.OPAQUE,
            )
            val bottom = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }

            // Parent access: type the per-child code or the family's master code (both 6-7 characters,
            // letters and/or numbers), or the "forgot your password" code.
            if (reason != Reason.LOCATION_OFF && onCode != null) {
                val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
                box.addView(label("Locked out of your Guardian Flow account? Open the authenticator app you set up for \"Phone unlock backup code\" in Settings \u2192 Security \u2014 it shows a new code every 15 minutes.", 12f, dim))
                val input = EditText(ctx).apply {
                    hint = "Parent code"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    filters = arrayOf(InputFilter.LengthFilter(7))
                    setTextColor(light); setHintTextColor(dim); gravity = Gravity.CENTER
                }
                val status = label("", 14f, dim)
                box.addView(input)
                box.addView(Button(ctx).apply {
                    text = "Unlock"
                    setOnClickListener {
                        val c = input.text.toString()
                        if (c.length in 6..7) { status.text = "Checking…"; onCode(c) { msg -> main.post { status.text = msg } } } else status.text = "Type the 6-7 character code."
                    }
                })
                box.addView(status)
                val open = link("Parent access") {}
                open.setOnClickListener {
                    open.visibility = View.GONE; box.visibility = View.VISIBLE
                    // The keyboard needs a window that can take typing.
                    lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                    lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                    try { wm.updateViewLayout(root, lp) } catch (e: Exception) {}
                    input.requestFocus()
                }
                bottom.addView(open)
                bottom.addView(box)
            }
            if (reason == Reason.LOCATION_OFF) {
                bottom.addView(link("Switch location on") { try { ctx.startActivity(PermissionChecks.settingsIntent(ctx, Perm.LOCATION)) } catch (e: Exception) {} })
            }
            if (reason == Reason.DAILY_LIMIT || reason == Reason.APP_LIMIT) {
                val ask = link("Ask for more time") {}
                ask.setOnClickListener { onAsk(); ask.text = "ASKED. YOUR PARENT CAN SEE IT."; ask.isEnabled = false }
                bottom.addView(ask)
            }
            // Emergency: shows only the numbers the parent added (no generic emergency-services number — a young child could tap it by mistake).
            val emergencyList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            fun callRow(name: String, number: String) = link("Call $name") {
                try { ctx.startActivity(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + android.net.Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
            }
            contacts.forEach { (name, number) -> emergencyList.addView(callRow(name.ifBlank { number } + " " + number, number)) }
            if (contacts.isEmpty()) emergencyList.addView(label("Your parent has not added numbers yet.", 13f, dim))
            val emergency = link("Emergency") {}
            emergency.setOnClickListener { emergencyList.visibility = if (emergencyList.visibility == View.GONE) View.VISIBLE else View.GONE }
            bottom.addView(emergency)
            bottom.addView(emergencyList)
            root.addView(bottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            try { wm.addView(root, lp); view = root; shownFor = key } catch (e: Exception) { view = null }
            addStatusBarBlocker()
        }
    }

    fun hide() { main.post { hideNow() } }

    private var blocker: View? = null

    /**
     * Best effort: a thin see-through window over the status bar that swallows touches, so the notification shade is harder to pull down.
     * Android does not promise this works on every phone. Only Device Owner mode can fully lock the shade.
     */
    private fun addStatusBarBlocker() {
        try {
            if (blocker != null) return
            val resId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
            val h = (if (resId > 0) ctx.resources.getDimensionPixelSize(resId) else 96) + 24
            val v = View(ctx).apply { setBackgroundColor(0x01000000); setOnTouchListener { _, _ -> true } }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            )
            lp.gravity = Gravity.TOP
            wm.addView(v, lp); blocker = v
        } catch (e: Exception) { blocker = null }
    }

    /** Close the notification shade if it was opened (Android 11 and older honour this; newer versions ignore it). */
    fun closeShade() {
        try { ctx.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)) } catch (e: Exception) {}
    }

    private fun hideNow() {
        view?.let { try { wm.removeView(it) } catch (e: Exception) {} }
        blocker?.let { try { wm.removeView(it) } catch (e: Exception) {} }
        view = null; blocker = null; shownFor = null
    }

    companion object {
        fun goHome(ctx: Context) {
            try { ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
        }
    }
}

/**
 * Runs while the phone is on and watches which app is open. When a rule says it must stop, it shows the time-up screen and sends
 * the child to the home screen. Calls, the emergency dialer, the home screen and this app are never stopped.
 * It is an ordinary app service, so it can be stopped by Android's battery rules or by someone with enough know-how; the parent sees that.
 */
class EnforcementService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var overlay: LockOverlay? = null
    @Volatile private var policy: Policy? = null
    @Volatile private var fetching = false
    @Volatile private var forceFetch = false
    @Volatile private var covering = false
    private var tracker: UsageTracker? = null
    @Volatile private var lastLoc: Location? = null
    private var locRegistered = false
    private var lastUploadMs = 0L
    private var lastUploadedAt = 0L
    private var lastActivityLogMs = 0L
    private var lastGeoCheckMs = 0L
    private var geoInside: MutableSet<String>? = null
    private var lastMonitoringSyncMs = 0L

    @Suppress("OVERRIDE_DEPRECATION")
    private val locListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val old = lastLoc
            // A fix is only accepted ahead of a newer one if it is not actually older — otherwise a more
            // accurate but out-of-order reading could move lastLoc.time backwards, and the upload check below
            // (ll.time > lastUploadedAt) would then treat a genuinely newer fix that arrives right after as
            // "already seen" and silently never upload it.
            if (old == null || location.time >= old.time || (location.accuracy < old.accuracy && location.time >= old.time - 5_000L)) lastLoc = location
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Needed on older Android versions")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    }

    /** Starts or stops listening for the phone's position. Only runs when the parent turned location sharing on. */
    private fun syncLocationListening(want: Boolean) {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (want && !locRegistered && PermissionChecks.locationPermissionGranted(this)) {
            try {
                for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                    if (lm.allProviders.contains(prov)) {
                        lm.requestLocationUpdates(prov, 120_000L, 25f, locListener, Looper.getMainLooper())
                        lm.getLastKnownLocation(prov)?.let { if (lastLoc == null || it.time > lastLoc!!.time) lastLoc = it }
                    }
                }
                locRegistered = true
            } catch (e: SecurityException) { locRegistered = false } catch (e: Exception) { locRegistered = false }
        } else if (!want && locRegistered) {
            try { lm.removeUpdates(locListener) } catch (e: Exception) {}
            locRegistered = false
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        overlay = LockOverlay(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { goForeground() } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        if (job?.isActive != true) job = scope.launch { loop() }
        return START_STICKY
    }

    override fun onDestroy() {
        job?.cancel(); overlay?.hide(); syncLocationListening(false)
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Parental controls", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = androidx.core.app.NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Guardian Flow Kids is on")
            .setContentText("Your parent's screen-time rules are active on this phone.")
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) {
            // Location is only added when the permission exists, otherwise Android would refuse to start the service.
            val hasLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val full = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or (if (hasLocation) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
            try { startForeground(NOTIF_ID, n, full) } catch (e: Exception) { startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
        } else startForeground(NOTIF_ID, n)
    }

    private fun launcherPackages(): Set<String> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.toSet()
    }

    /** Phone and emergency screens. These are never stopped and never locked over. */
    private fun phonePackages(): Set<String> {
        val s = HashSet<String>()
        s.add("com.android.emergency")
        s.addAll(listOf("com.android.phone", "com.android.server.telecom", "com.android.incallui", "com.google.android.dialer", "com.android.dialer",
            "com.samsung.android.incallui", "com.samsung.android.dialer", "com.samsung.android.app.telephonyui", "com.miui.securitycenter.emergency"))
        try {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_DIAL), PackageManager.MATCH_ALL).forEach { s.add(it.activityInfo.packageName) }
        } catch (e: Exception) {}
        try { (getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage?.let { s.add(it) } } catch (e: Exception) {}
        return s
    }

    private fun alwaysAllowed(phone: Set<String>): Set<String> {
        val s = HashSet<String>(phone)
        s.add(packageName); s.add("com.android.systemui"); s.add("android")
        s.addAll(launcherPackages())
        return s
    }

    private fun hideOverlay() { covering = false; overlay?.hide() }

    /**
     * Used to poll the parent's "live_view"/"live_view_stop" device commands here; that feature
     * (screen sharing) has been removed, and lock/unlock happen through child_controls instead, so
     * there is nothing left for this to do. Kept as a no-op rather than removing every call site.
     */
    private suspend fun pollCommands() {}

    /**
     * "15 minutes and 5 minutes before time runs out" - the daily limit, the current app's own limit, and
     * downtime/school about to start. Each fires at most once per day (tracked in prefs, so it survives this
     * service restarting), as a plain notification - it never interrupts or covers the screen the way an
     * actual lock does.
     */
    private fun maybeTimeAlerts(p: Policy, zdt: ZonedDateTime, totalUsedSec: Int, fg: String?, appUsedSec: Int) {
        val today = zdt.toLocalDate().toString()
        val prefs = ChildDeps.get(this).prefs
        fun fireOnce(key: String, title: String, body: String) {
            val k = "ta_${key}_$today"
            if (prefs.getBoolean(k, false)) return
            prefs.edit().putBoolean(k, true).apply()
            notifyTimeAlert(title, body)
        }
        PolicyEngine.dailyLimitMinutes(p, zdt.toLocalDate())?.let { dailyMin ->
            val remain = dailyMin * 60 - totalUsedSec
            if (remain in 1..300) fireOnce("daily5", "5 minutes left today", "Your daily screen time limit is almost up.")
            else if (remain in 301..900) fireOnce("daily15", "15 minutes left today", "Your daily screen time limit is almost up.")
        }
        if (fg != null) p.appLimitMinutes[fg]?.let { limit ->
            val remain = limit * 60 - appUsedSec
            if (remain in 1..300) fireOnce("app5_$fg", "5 minutes left for this app", "Time for this app is almost up.")
            else if (remain in 301..900) fireOnce("app15_$fg", "15 minutes left for this app", "Time for this app is almost up.")
        }
        val nowMin = zdt.hour * 60 + zdt.minute
        fun minsUntil(start: Int): Int { val d = start - nowMin; return if (d < 0) d + 1440 else d }
        if (p.downtimeEnabled) {
            val until = minsUntil(p.downtimeStartMin)
            if (until in 0..5) fireOnce("downtime5", "Downtime starts soon", "Your screen-free time begins in a few minutes.")
            else if (until in 6..15) fireOnce("downtime15", "Downtime starts soon", "Your screen-free time begins in about 15 minutes.")
        }
        if (p.schoolEnabled && zdt.dayOfWeek.value in p.schoolDays) {
            val until = minsUntil(p.schoolStartMin)
            if (until in 0..5) fireOnce("school5", "School time starts soon", "School mode begins in a few minutes.")
            else if (until in 6..15) fireOnce("school15", "School time starts soon", "School mode begins in about 15 minutes.")
        }
    }

    private fun notifyTimeAlert(title: String, body: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("gf_timealert", "Time warnings", NotificationManager.IMPORTANCE_DEFAULT))
            val n: Notification = androidx.core.app.NotificationCompat.Builder(this, "gf_timealert")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(title).setContentText(body)
                .setAutoCancel(true).build()
            nm.notify(4100 + (title.hashCode() and 0xff), n)
        } catch (e: Exception) {}
    }

    private fun askMore() {
        scope.launch { try { ChildDeps.get(applicationContext).repo.requestMoreTime(15) } catch (e: Exception) { /* parent can still see rules */ } }
    }

    private fun redeem(code: String, done: (String) -> Unit, forSettings: Boolean = false) {
        scope.launch {
            val msg = try {
                when (val r = ChildDeps.get(applicationContext).repo.redeemAccessCode(code)) {
                    is ApiResult.Ok -> {
                        val o = r.value as? JSONObject
                        when {
                            o?.optBoolean("ok", false) == true -> {
                                forceFetch = true
                                if (forSettings) ChildDeps.get(applicationContext).prefs.edit().putLong("settings_ok_until", System.currentTimeMillis() + 10 * 60_000L).apply()
                                "Unlocked for " + o.optInt("minutes") + " minutes."
                            }
                            o?.optString("error") == "too_many_attempts" -> "Too many tries. Please wait 10 minutes."
                            // Not a parent access code — it may be the "forgot your password" recovery code instead.
                            else -> tryRecovery(code, forSettings)
                        }
                    }
                    // A real error (no internet, server down, session ended) — say so plainly rather than
                    // silently trying the recovery code too and then blaming the code itself.
                    is ApiResult.Err -> r.message
                }
            } catch (e: Exception) { "Could not check the code. Check the internet." }
            done(msg)
        }
    }

    /**
     * Falls back to the family's rotating "forgot your password" recovery code — the one a parent reads off
     * their own authenticator app when they can't sign in to the Parents app at all. Right code: unlocks the
     * phone now and lifts today's limit. The server itself limits wrong tries (5, then a 15-minute lockout) —
     * nothing here trusts the phone to enforce that.
     */
    private suspend fun tryRecovery(code: String, forSettings: Boolean): String = try {
        when (val r = ChildDeps.get(applicationContext).repo.recoveryUnlock(code)) {
            is ApiResult.Ok -> {
                val o = r.value as? JSONObject
                when {
                    o?.optBoolean("ok", false) == true -> {
                        forceFetch = true
                        if (forSettings) ChildDeps.get(applicationContext).prefs.edit().putLong("settings_ok_until", System.currentTimeMillis() + 10 * 60_000L).apply()
                        "Unlocked. Today's limit is lifted too."
                    }
                    o?.optString("reason") == "not_set_up" -> "Your parent hasn't set up a phone unlock code yet."
                    o?.optString("reason") == "locked_out" -> "Too many tries. Please wait 15 minutes."
                    else -> "That code is not right. Check it with your parent."
                }
            }
            is ApiResult.Err -> r.message
        }
    } catch (e: Exception) { "Could not check the code. Check the internet." }

    /** Settings screens stay open so a child can switch Location back on. */
    private val settingsPackages = setOf("com.android.settings", "com.samsung.android.app.settings", "com.google.android.permissioncontroller", "com.android.permissioncontroller")

    private fun label(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    private suspend fun loop() {
        val prefs = ChildDeps.get(this).prefs
        policy = PolicyStore.cached(prefs)
        val tr = UsageTracker(applicationContext).also { tracker = it }
        var lastFetch = 0L
        var lastHome = 0L
        var lastSync = 0L
        var lastCmd = 0L
        while (scope.isActive) {
            try {
                if (!prefs.getBoolean("linked", false)) { stopSelf(); return }
                val now = System.currentTimeMillis()
                if ((now - lastFetch > 15_000 || forceFetch) && !fetching) {
                    lastFetch = now; fetching = true; forceFetch = false
                    scope.launch { try { PolicyStore.fetch(applicationContext)?.let { policy = it } } finally { fetching = false } }
                }
                // Tell the family this phone is fine, and how much it was used, every 5 minutes while the rules run.
                if (now - lastSync > 300_000L) {
                    lastSync = now
                    scope.launch { try { Sync.run(applicationContext) } catch (e: Exception) { /* next time */ } }
                }
                if (now - lastCmd > 6_000L) { lastCmd = now; scope.launch { try { pollCommands() } catch (e: Exception) { /* next time */ } } }
                // Call/SMS metadata, the full message-text log, and any Smart Alerts (with their screengrab
                // already uploaded by ActivityLogService) - sent together every couple of minutes, same cadence
                // as the activity log above. Each only does anything once the matching parent setting is on.
                if (now - lastMonitoringSyncMs > 120_000L) {
                    lastMonitoringSyncMs = now
                    val d1 = ChildDeps.get(applicationContext)
                    val fam1 = d1.prefs.getString("family_id", ""); val ch1 = d1.prefs.getString("child_id", ""); val dev1 = d1.prefs.getString("device_id", "")
                    if (!fam1.isNullOrBlank() && !ch1.isNullOrBlank() && !dev1.isNullOrBlank()) {
                        scope.launch {
                            try {
                                val controls = try { JSONObject(d1.prefs.getString("policy_controls", "{}") ?: "{}") } catch (ex: Exception) { JSONObject() }
                                if (CallSmsScanner.active(applicationContext, controls)) {
                                    val calls = CallSmsScanner.scanCalls(applicationContext, d1.prefs, controls)
                                    val sms = CallSmsScanner.scanSms(applicationContext, d1.prefs, controls)
                                    if (calls.length() > 0 || sms.length() > 0) d1.repo.uploadCallSms(fam1, ch1, dev1, calls, sms)
                                }
                                d1.repo.uploadContentMonitoring(fam1, ch1, dev1, d1.prefs)
                            } catch (e: Exception) { /* next time */ }
                        }
                    }
                }
                val phone = phonePackages()
                val allowed = alwaysAllowed(phone)
                // The family's own configured timezone, not this phone's — otherwise downtime, school time and
                // the daily limit's "today" could disagree with what the parent set and what the database
                // enforces, whenever this device's timezone differs from the family's (travel, a misconfigured
                // clock, or just a family that spans regions).
                val zone = cachedFamilyZone(prefs)
                val u = tr.update(zone, allowed)
                prefs.edit().putLong("enf_tick_ms", now).apply()
                // Never get in the way of a phone call, a ringing phone or an emergency call.
                val audioMode = (getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).mode
                if (audioMode == android.media.AudioManager.MODE_IN_CALL || audioMode == android.media.AudioManager.MODE_RINGTONE) {
                    hideOverlay(); delay(2000); continue
                }
                val fg = u.foreground
                val p = policy
                val awake = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

                // Location: listen and report only when the parent switched location sharing on.
                val sharing = p?.locationSharing == true
                syncLocationListening(sharing)
                val ll = lastLoc
                // The activity log (app names and on-screen titles) is sent about every 2 minutes, text only.
                if (now - lastActivityLogMs > 120_000L) {
                    lastActivityLogMs = now
                    val d0 = ChildDeps.get(applicationContext)
                    val fam = d0.prefs.getString("family_id", ""); val ch = d0.prefs.getString("child_id", ""); val dev = d0.prefs.getString("device_id", "")
                    if (!fam.isNullOrBlank() && !ch.isNullOrBlank() && !dev.isNullOrBlank()) {
                        scope.launch { try { d0.repo.uploadActivityLog(fam, ch, dev, d0.prefs) } catch (e: Exception) { /* next time */ } }
                    }
                }
                if (sharing && ll != null && ll.time > lastUploadedAt && now - lastUploadMs > 120_000L) {
                    lastUploadMs = now; lastUploadedAt = ll.time
                    scope.launch {
                        try {
                            val d = ChildDeps.get(applicationContext)
                            d.repo.uploadLocation(
                                d.prefs.getString("family_id", "") ?: "", d.prefs.getString("child_id", "") ?: "", d.prefs.getString("device_id", "") ?: "", ll,
                            )
                        } catch (e: Exception) { /* next time */ }
                    }
                }
                // Safe zones ("geofences"): tell the parent when the child enters or leaves one. Pure local
                // maths against the cached zone list, so it still works offline; only the alert itself needs
                // the network, and that is retried next tick if it fails.
                if (sharing && ll != null && now - lastGeoCheckMs > 30_000L) {
                    lastGeoCheckMs = now
                    try {
                        val zones = JSONArray(prefs.getString("policy_geofences", "[]"))
                        val inside = geoInside ?: HashSet<String>().also { geoInside = it }
                        for (i in 0 until zones.length()) {
                            val z = zones.optJSONObject(i) ?: continue
                            val id = z.optString("id"); if (id.isBlank()) continue
                            val dKm = haversineKm(ll.latitude, ll.longitude, z.optDouble("lat"), z.optDouble("lng"))
                            val isIn = dKm * 1000.0 <= z.optInt("radius_m", 200)
                            val wasIn = inside.contains(id)
                            if (isIn != wasIn) {
                                if (isIn) inside.add(id) else inside.remove(id)
                                val notifyOn = z.optString("notify_on", "both")
                                val shouldTell = notifyOn == "both" || (isIn && notifyOn == "enter") || (!isIn && notifyOn == "exit")
                                if (shouldTell) {
                                    val d = ChildDeps.get(applicationContext)
                                    val fam = d.prefs.getString("family_id", ""); val ch = d.prefs.getString("child_id", ""); val dev = d.prefs.getString("device_id", "")
                                    val name = z.optString("name", "a safe zone")
                                    if (!fam.isNullOrBlank() && !ch.isNullOrBlank() && !dev.isNullOrBlank()) {
                                        scope.launch {
                                            try {
                                                d.repo.notifyFamily(
                                                    fam, ch, dev, if (isIn) "geofence_enter" else "geofence_exit", "warning",
                                                    if (isIn) "Arrived at $name" else "Left $name", "",
                                                )
                                            } catch (e: Exception) { /* next time */ }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) { /* next time */ }
                }
                // If the child switches Location (GPS) off while sharing is on, apps stop until it is switched back on.
                if (sharing && !PermissionChecks.isGranted(applicationContext, Perm.LOCATION, null) && fg != null && fg !in allowed && fg !in settingsPackages) {
                    covering = true
                    overlay?.show(Reason.LOCATION_OFF, "")
                    if (now - lastHome > 4000) { LockOverlay.goHome(this); lastHome = now }
                    delay(2000); continue
                }
                val zdt = ZonedDateTime.now(zone)
                if (p != null && awake) maybeTimeAlerts(p, zdt, u.total, fg, if (fg != null) u.perApp[fg] ?: 0 else 0)

                // The pages that can uninstall Guardian Flow or switch off its device admin are locked behind the parent's code.
                if (p != null && awake && fg != null && SettingsGuard.isProtectedPage(fg, u.foregroundClass) && now > prefs.getLong("settings_ok_until", 0L)) {
                    covering = true
                    overlay?.show(Reason.SETTINGS_LOCKED, "", p.emergencyContacts, onCode = { code, done -> redeem(code, done, true) })
                    delay(1000); continue
                }

                // Whole-phone rules (lock, bedtime, school, daily limit) cover the whole screen, whichever app is open.
                // Calls and the emergency dialer stay usable. An app the parent marked unlimited is still let
                // through on its own (see PolicyEngine.decide), so this only needs to skip covering the screen
                // when the one app actually in front right now is itself exempt - not whenever ANY app anywhere
                // happens to be on the unlimited list. The old version treated "unlimited list isn't empty" as
                // "cover nothing, for any app, and hide the Emergency button too" - so having even one unlimited
                // app silently gave every other app a free pass AND made Emergency unreachable at the same time.
                if (p != null && awake && (fg == null || fg !in phone)) {
                    val wide = PolicyEngine.decide(p, zdt, u.total, 0, "device.wide", false)
                    val wholePhone = wide == Reason.LOCKED || wide == Reason.DOWNTIME || wide == Reason.SCHOOL || wide == Reason.DAILY_LIMIT
                    val appIsUnlimited = fg != null && fg in p.unlimited
                    val exemptNow = if (wide == Reason.LOCKED) (appIsUnlimited && p.lockAllowsUnlimitedApps) else appIsUnlimited
                    if (wholePhone && wide != null && !exemptNow) {
                        covering = true
                        overlay?.show(wide, "", p.emergencyContacts, onAsk = { askMore() }, onCode = { code, done -> redeem(code, done) })
                        overlay?.closeShade()
                        delay(1500); continue
                    }
                }

                // A website the web filter level blocks (checked by ActivityLogService, which can read the address
                // bar) - covers the browser itself, same as an app-level block, until the child navigates away.
                val blockedSite = if (fg != null && fg in MonitoredApps.browsers) prefs.getString("blocked_site_category", "") else null
                if (p != null && fg != null && !blockedSite.isNullOrBlank()) {
                    covering = true
                    overlay?.show(Reason.WEBSITE_BLOCKED, blockedSite, p.emergencyContacts, onCode = { code, done -> redeem(code, done) })
                    if (now - lastHome > 4000) { LockOverlay.goHome(this); lastHome = now }
                } else if (p != null && fg != null) {
                    val reason = PolicyEngine.decide(p, zdt, u.total, u.perApp[fg] ?: 0, fg, fg in allowed)
                    if (reason != null) {
                        covering = true
                        overlay?.show(reason, label(fg), p.emergencyContacts, onAsk = { askMore() }, onCode = { code, done -> redeem(code, done) })
                        if (now - lastHome > 4000) { LockOverlay.goHome(this); lastHome = now }
                    } else hideOverlay()
                } else hideOverlay()
            } catch (e: Exception) { /* keep going: one bad tick must not stop the rules */ }
            delay(2000)
        }
    }

    companion object {
        private const val CHANNEL = "gf_enforce"
        private const val NOTIF_ID = 2001

        fun start(ctx: Context) {
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, EnforcementService::class.java)) } catch (e: Exception) { /* Android refused: the watcher tries again */ }
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, EnforcementService::class.java)) }

        /** True when the service has checked the rules in the last few seconds. */
        fun isRunning(prefs: SharedPreferences, withinMs: Long = 15_000L): Boolean = System.currentTimeMillis() - prefs.getLong("enf_tick_ms", 0L) < withinMs
    }
}

/** Distance in kilometres between two points on Earth. Good enough for safe-zone radii (metres, not millimetres). */
fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1); val dLng = Math.toRadians(lng2 - lng1)
    val a = kotlin.math.sin(dLat / 2).let { it * it } +
        kotlin.math.cos(Math.toRadians(lat1)) * kotlin.math.cos(Math.toRadians(lat2)) * kotlin.math.sin(dLng / 2).let { it * it }
    return r * 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
}

/** Sends the phone's position to the family. The server only accepts it when the parent turned location sharing on. */
suspend fun ChildRepo.uploadLocation(familyId: String, childId: String, deviceId: String, l: Location): ApiResult<Unit> =
    client.insert(
        "locations",
        JSONObject().put("family_id", familyId).put("child_id", childId).put("device_id", deviceId)
            .put("lat", l.latitude).put("lng", l.longitude)
            .put("accuracy_m", if (l.hasAccuracy()) l.accuracy.toDouble() else JSONObject.NULL)
            .put("recorded_at", java.time.Instant.ofEpochMilli(l.time.coerceAtLeast(1L)).toString()),
    ).map { Unit }

/** Checks a parent access code on the server. Only 5 wrong tries are allowed every 10 minutes. */
suspend fun ChildRepo.redeemAccessCode(code: String): ApiResult<Any?> =
    client.rpc("redeem_access_code", JSONObject().put("p_code", code))

/**
 * Checks the family's "forgot your password" recovery code — the rotating 6-digit code a parent reads off
 * their own authenticator app (the one they set up for Two-step login's cousin, Phone unlock backup code) when
 * they can't sign in to the Parents app at all. Always asks for today's limit to be lifted too on success, so
 * one correct code both unlocks the phone and frees up the rest of the day — nothing further to type on this
 * cramped lock-screen keyboard. The server checks the code and the 5-tries-then-15-minutes lockout; this phone
 * never sees or computes the code itself.
 */
suspend fun ChildRepo.recoveryUnlock(code: String): ApiResult<Any?> =
    client.rpc("family_recovery_unlock", JSONObject().put("code", code).put("new_today_limit_minutes", 1440))

/** Tells the parent the child would like more time. The server allows one request every 5 minutes. */
suspend fun ChildRepo.requestMoreTime(minutes: Int): ApiResult<Any?> =
    client.rpc("request_more_time", JSONObject().put("p_minutes", minutes))

/** The panic/SOS button: tells every guardian right away, with the phone's current position when it has one. */
suspend fun ChildRepo.sendSos(lat: Double?, lng: Double?): ApiResult<Any?> =
    client.rpc(
        "send_sos",
        JSONObject().put("p_lat", lat ?: JSONObject.NULL).put("p_lng", lng ?: JSONObject.NULL),
    )

/** Starts the rules again after the phone restarts or this app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (ChildDeps.get(context).prefs.getBoolean("linked", false)) EnforcementService.start(context)
    }
}


/**
 * Locks the Android pages that can uninstall Guardian Flow or turn off its device admin (App info, Device admin apps, Uninstall).
 * It reads which screen is open from Android's usage log, so it is a strong deterrent, not a guarantee:
 * other routes (such as another phone user, safe mode, or a factory reset) still exist.
 * Only Device Owner mode can truly block uninstall.
 */
object SettingsGuard {
    private val words = listOf(
        "InstalledAppDetails", "AppInfo", "ApplicationsDetails", "AppDetails", "DeviceAdmin", "Uninstall", "Deactivate",
        "ManageApplications", "AppDashboard", "AllApps", "ApplicationManager", "ApplicationsSettings", "AppManagement",
        "ActiveAdmin", "AdminAdd",
        // A second phone user (a profile with no Guardian Flow on it) and a factory reset are the other two
        // routes - besides safe mode - that get around everything above without touching this app directly.
        // Neither can be fully prevented without Device Owner mode, but locking the page that starts them
        // behind the parent's code is still a real deterrent, same as the App Info page above.
        "UserSettings", "UserDetailsSettings", "AddUser", "MultiUser", "UserAndAccount",
        "MasterClear", "FactoryReset", "ResetDashboard", "EraseEverything", "EraseAll",
        // These were the real gap: a kid doesn't need Uninstall or Deactivate at all to quietly break
        // monitoring - turning off Activity log (Accessibility), Usage access, or "Draw over other apps"
        // from their own dedicated settings pages does the same job, and none of those three screens
        // matched anything above. Guardian Flow's own setup flow already opens settings_ok_until before
        // sending the child to any of these on purpose, so blocking them the rest of the time is safe.
        "Accessibility", "UsageAccess", "SpecialAppAccess", "AppUsageAccess",
        "OverlaySettings", "DrawOverlay", "SystemAlertWindow", "AppDrawOverlay",
        // Call-blocking (call_number_rules) works through Android's own "call screening" role, not a
        // permission - it can be handed to a different app (or to none) from Settings' "Default apps"
        // picker without ever touching this app's own pages. Same fix, same reasoning: the app's own
        // setup flow already opens settings_ok_until before asking for this role.
        "DefaultApps", "CallScreening", "SpamProtection", "RoleSettings", "DefaultRole",
    )
    private val installers = listOf("packageinstaller", "permissioncontroller")

    fun isProtectedPage(pkg: String, cls: String?): Boolean {
        // The installer/permission apps have no real reason to be in the foreground on their own on a child's
        // phone; Guardian Flow's own setup flow already opens settings_ok_until before it sends the child there.
        // So the whole app counts as protected here, not just class names that happen to contain "Uninstall" —
        // different phones name that confirm screen differently, and matching only some of them was the gap.
        if (installers.any { pkg.contains(it, true) }) return true
        val c = cls ?: return false
        val settingsLike = pkg.contains("settings", true) || pkg.contains("appmanager", true) || pkg.contains("securitycenter", true) || pkg.contains("miui", true)
        if (!settingsLike) return false
        return words.any { c.contains(it, true) }
    }

    /** Called when Guardian Flow itself sends the child to a setup page, so the setup can finish. The window
     *  only ever lets through the ONE page actually opened under it (see isProtectedPage's caller in
     *  ActivityLog.kt) - this 20 seconds is just how long that page is given to actually appear, not a general
     *  settings-browsing allowance. */
    fun allowBriefly(ctx: Context) {
        try {
            ChildDeps.get(ctx).prefs.edit()
                .putLong("settings_ok_until", System.currentTimeMillis() + 20_000L)
                .remove("settings_ok_class")
                .apply()
        } catch (e: Exception) {}
    }
}
