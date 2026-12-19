package com.guardianflow.child

import com.guardianflow.core.net.ApiResult
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** What the child is allowed to see about the rules their parent set. Read-only. */
data class SupervisedView(
    val dailyLimitMin: Int?,          // null = no daily limit
    val usedSeconds: Int,
    val downtime: String?,            // "9:00 PM – 7:00 AM" or null when off
    val school: String?,
    val blockedApps: Int,
    val totalApps: Int,
    val locked: Boolean,
    val weekly: List<Int> = emptyList(),
    val blockedNames: List<String> = emptyList(),
    val limitedNames: List<String> = emptyList(),
    val bonusLeftMin: Int = 0,
    val locationSharing: Boolean = false,
)

/** One installed app's status for the day, for the child's own "My apps" screen. Read-only — nothing here can change anything. */
data class AppUsageRow(val name: String, val usedMin: Int, val limitMin: Int?, val blocked: Boolean)

private fun nice(t: String): String =
    try { LocalTime.parse(t.take(5)).format(DateTimeFormatter.ofPattern("h:mm a")) } catch (e: Exception) { t }

fun durText(m: Int): String {
    val h = m / 60; val r = m % 60
    return when { h == 0 -> "$r min"; r == 0 -> "$h hr"; else -> "$h hr $r min" }
}

/** Each lookup is allowed to fail on its own; the screen then shows what it could read. */
suspend fun ChildRepo.supervisedView(childId: String, deviceId: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): SupervisedView? {
    if (childId.isBlank()) return null
    val c = (client.select("child_controls", "select=*&child_id=eq.$childId") as? ApiResult.Ok)?.value?.optJSONObject(0)
    // The family's own timezone (passed in by the caller, cached from the server), not necessarily this
    // phone's — so "today" here lines up with the daily limit enforced in Enforcement.kt and with what was
    // actually uploaded to app_usage_daily, instead of silently defaulting to this device's own zone.
    val today = LocalDate.now(zone)
    var daily: Int? = null
    var down: String? = null
    var school: String? = null
    var locked = false
    if (c != null) {
        if (c.optBoolean("daily_limit_enabled", false)) {
            val key = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")[today.dayOfWeek.value - 1]
            val weekly = c.optJSONObject("weekly_limits")
            val override = if (c.isNull("today_limit_minutes")) null else c.optInt("today_limit_minutes")
            val overrideDay = if (c.isNull("today_limit_date")) null else c.optString("today_limit_date")
            val m = if (override != null && overrideDay == today.toString()) override else (weekly?.optInt(key, 120) ?: 120)
            daily = if (m >= 1440) null else m
        }
        if (c.optBoolean("downtime_enabled", false)) down = nice(c.optString("downtime_start", "21:00")) + " – " + nice(c.optString("downtime_end", "07:00"))
        if (c.optBoolean("school_enabled", false)) school = nice(c.optString("school_start", "08:00")) + " – " + nice(c.optString("school_end", "15:00"))
        locked = !c.isNull("locked_at")
    }
    val ruleRows = (client.select("app_rules", "select=app_name,rule,daily_limit_minutes&child_id=eq.$childId") as? ApiResult.Ok)?.value
    val blockedNames = ArrayList<String>(); val limitedNames = ArrayList<String>()
    if (ruleRows != null) for (i in 0 until ruleRows.length()) {
        val r = ruleRows.optJSONObject(i) ?: continue
        if (r.optString("rule") == "block") blockedNames.add(r.optString("app_name"))
        if (r.optString("rule") == "limit") limitedNames.add(r.optString("app_name") + " · " + durText(r.optInt("daily_limit_minutes")))
    }
    val blocked = blockedNames.size
    val total = (client.select("installed_apps", "select=package_id&child_id=eq.$childId&uninstalled_at=is.null") as? ApiResult.Ok)?.value?.length() ?: 0
    var used = 0
    if (deviceId.isNotBlank()) {
        val u = (client.select("app_usage_daily", "select=seconds&device_id=eq.$deviceId&usage_date=eq.$today") as? ApiResult.Ok)?.value
        if (u != null) for (i in 0 until u.length()) used += u.optJSONObject(i)?.optInt("seconds", 0) ?: 0
    }
    val weekly = c?.optJSONObject("weekly_limits")?.let { w -> listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun").map { w.optInt(it, 120) } } ?: emptyList()
    val bonusLeft = if (c == null || c.isNull("bonus_until")) 0 else try {
        ((java.time.OffsetDateTime.parse(c.getString("bonus_until")).toInstant().epochSecond - java.time.Instant.now().epochSecond) / 60).toInt().coerceAtLeast(0)
    } catch (e: Exception) { 0 }
    val sharing = (client.select("children", "select=location_sharing_enabled&id=eq.$childId") as? ApiResult.Ok)?.value?.optJSONObject(0)?.optBoolean("location_sharing_enabled", false) ?: false
    return SupervisedView(daily, used, down, school, blocked, total, locked, weekly, blockedNames, limitedNames, bonusLeft, sharing)
}

/**
 * Every installed app, with today's status: blocked, time-limited (with the limit and how much is used so
 * far), or unlimited. Read-only — this screen has no buttons that change anything; limits can only be
 * changed by a parent, or by the "forgot your password" recovery code on the lock screen.
 */
suspend fun ChildRepo.appUsageRows(childId: String, deviceId: String, zone: java.time.ZoneId): List<AppUsageRow> {
    if (childId.isBlank()) return emptyList()
    val today = LocalDate.now(zone)
    val installed = (client.select("installed_apps", "select=package_id,name&child_id=eq.$childId&uninstalled_at=is.null") as? ApiResult.Ok)?.value
    val rules = (client.select("app_rules", "select=package_id,rule,daily_limit_minutes&child_id=eq.$childId") as? ApiResult.Ok)?.value
    val usage = if (deviceId.isBlank()) null
        else (client.select("app_usage_daily", "select=package_id,seconds&device_id=eq.$deviceId&usage_date=eq.$today") as? ApiResult.Ok)?.value

    val blockedPkgs = HashSet<String>(); val limitByPkg = HashMap<String, Int>()
    if (rules != null) for (i in 0 until rules.length()) {
        val r = rules.optJSONObject(i) ?: continue
        val pkg = r.optString("package_id"); if (pkg.isBlank()) continue
        when (r.optString("rule")) {
            "block" -> blockedPkgs.add(pkg)
            "limit" -> limitByPkg[pkg] = r.optInt("daily_limit_minutes")
        }
    }
    val usedSecByPkg = HashMap<String, Int>()
    if (usage != null) for (i in 0 until usage.length()) {
        val u = usage.optJSONObject(i) ?: continue
        val pkg = u.optString("package_id"); if (pkg.isBlank()) continue
        usedSecByPkg[pkg] = (usedSecByPkg[pkg] ?: 0) + u.optInt("seconds", 0)
    }
    val rows = ArrayList<AppUsageRow>()
    if (installed != null) for (i in 0 until installed.length()) {
        val a = installed.optJSONObject(i) ?: continue
        val pkg = a.optString("package_id"); if (pkg.isBlank()) continue
        val name = a.optString("name").ifBlank { pkg }
        rows.add(AppUsageRow(name, (usedSecByPkg[pkg] ?: 0) / 60, limitByPkg[pkg], blockedPkgs.contains(pkg)))
    }
    return rows.sortedWith(compareBy({ !it.blocked }, { it.limitMin == null }, { -it.usedMin }))
}
