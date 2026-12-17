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
)

private fun nice(t: String): String =
    try { LocalTime.parse(t.take(5)).format(DateTimeFormatter.ofPattern("h:mm a")) } catch (e: Exception) { t }

fun durText(m: Int): String {
    val h = m / 60; val r = m % 60
    return when { h == 0 -> "$r min"; r == 0 -> "$h hr"; else -> "$h hr $r min" }
}

/** Each lookup is allowed to fail on its own; the screen then shows what it could read. */
suspend fun ChildRepo.supervisedView(childId: String, deviceId: String): SupervisedView? {
    if (childId.isBlank()) return null
    val c = (client.select("child_controls", "select=*&child_id=eq.$childId") as? ApiResult.Ok)?.value?.optJSONObject(0)
    val today = LocalDate.now()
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
    val blocked = (client.select("app_rules", "select=package_id&child_id=eq.$childId&rule=eq.block") as? ApiResult.Ok)?.value?.length() ?: 0
    val total = (client.select("installed_apps", "select=package_id&child_id=eq.$childId&uninstalled_at=is.null") as? ApiResult.Ok)?.value?.length() ?: 0
    var used = 0
    if (deviceId.isNotBlank()) {
        val u = (client.select("app_usage_daily", "select=seconds&device_id=eq.$deviceId&usage_date=eq.$today") as? ApiResult.Ok)?.value
        if (u != null) for (i in 0 until u.length()) used += u.optJSONObject(i)?.optInt("seconds", 0) ?: 0
    }
    return SupervisedView(daily, used, down, school, blocked, total, locked)
}
