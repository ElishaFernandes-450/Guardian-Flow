package com.guardianflow.core.policy

import java.time.LocalDate
import java.time.ZonedDateTime

/** Why an app is being stopped. The words are shown to the child, so they are plain and kind. */
enum class Reason(val title: String, val line: String) {
    LOCKED("Time for a break", "Your parent locked this device"),
    DOWNTIME("Time for bed", "Downtime is on. Come back in the morning"),
    SCHOOL("School time", "School mode is on"),
    DAILY_LIMIT("Time is up", "You have used all of today's screen time."),
    APP_BLOCKED("App blocked", "Your parent blocked this app."),
    APP_LIMIT("App time is up", "You have used all of today's time for this app."),
    SETTINGS_LOCKED("Settings are locked", "This page can only be changed by your parent."),
    LOCATION_OFF("Turn location on", "Your parent needs Location (GPS) switched on. Tap the button below to switch it on."),
    WEBSITE_BLOCKED("Site blocked", "Your parent blocked this kind of site."),
}

/** Everything the parent chose, as the child's phone needs it. */
data class Policy(
    val version: String = "",
    val locked: Boolean = false,
    val lockAllowsUnlimitedApps: Boolean = false,
    val bonusUntilMs: Long = 0L,
    val dailyEnabled: Boolean = false,
    val weeklyMinutes: List<Int> = List(7) { 120 },   // Monday first
    val todayMinutes: Int? = null,
    val todayDate: String? = null,
    val downtimeEnabled: Boolean = false, val downtimeStartMin: Int = 21 * 60, val downtimeEndMin: Int = 7 * 60,
    val schoolEnabled: Boolean = false, val schoolStartMin: Int = 8 * 60, val schoolEndMin: Int = 15 * 60,
    val schoolDays: Set<Int> = setOf(1, 2, 3, 4, 5),  // 1 = Monday ... 7 = Sunday
    val blocked: Set<String> = emptySet(),
    val appLimitMinutes: Map<String, Int> = emptyMap(),
    val unlimited: Set<String> = emptySet(),
    /** The parent turned location sharing on, so this phone must keep Location (GPS) on. */
    val locationSharing: Boolean = false,
    /** Numbers the parent chose to show on the lock screen: name to number. */
    val emergencyContacts: List<Pair<String, String>> = emptyList(),
)

/** Pure decision rules. No Android code, so they are tested on any computer. */
object PolicyEngine {
    /** True when [nowMin] (minutes since midnight) is inside the window. A window may cross midnight, like 21:00 to 07:00. */
    fun inWindow(nowMin: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> nowMin in start until end
        else -> nowMin >= start || nowMin < end
    }

    /** The daily limit in minutes for [today], or null when there is none. 1440 or more means "no limit". */
    fun dailyLimitMinutes(p: Policy, today: LocalDate): Int? {
        if (!p.dailyEnabled) return null
        val m = if (p.todayMinutes != null && p.todayDate == today.toString()) p.todayMinutes else p.weeklyMinutes[today.dayOfWeek.value - 1]
        return if (m >= 1440) null else m
    }

    fun bonusActive(p: Policy, nowMs: Long): Boolean = p.bonusUntilMs > nowMs

    /**
     * Returns why [pkg] must be stopped right now, or null when it may be used.
     * [exempt] is for phone, emergency and system screens: they are never stopped.
     */
    fun decide(p: Policy, now: ZonedDateTime, totalUsedSec: Int, appUsedSec: Int, pkg: String, exempt: Boolean): Reason? {
        if (exempt) return null
        if (pkg in p.blocked) return Reason.APP_BLOCKED
        if (bonusActive(p, now.toInstant().toEpochMilli())) return null
        val unlimited = pkg in p.unlimited
        if (p.locked && !(unlimited && p.lockAllowsUnlimitedApps)) return Reason.LOCKED
        // An unlimited app is meant to work through every time-based rule - Downtime and School time included,
        // not just the daily/per-app limits below. Checking this before those two (not after, as it used to
        // be) is the actual fix: Downtime/School used to return their own Reason first, so an unlimited app
        // never even reached the "if (unlimited) return null" line during those windows.
        if (unlimited) return null
        val nowMin = now.hour * 60 + now.minute
        if (p.downtimeEnabled && inWindow(nowMin, p.downtimeStartMin, p.downtimeEndMin)) return Reason.DOWNTIME
        if (p.schoolEnabled && now.dayOfWeek.value in p.schoolDays && inWindow(nowMin, p.schoolStartMin, p.schoolEndMin)) return Reason.SCHOOL
        val daily = dailyLimitMinutes(p, now.toLocalDate())
        if (daily != null && totalUsedSec >= daily * 60) return Reason.DAILY_LIMIT
        val appLimit = p.appLimitMinutes[pkg]
        if (appLimit != null && appUsedSec >= appLimit * 60) return Reason.APP_LIMIT
        return null
    }
}
