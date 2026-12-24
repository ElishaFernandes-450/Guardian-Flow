package com.guardianflow.core

import com.guardianflow.core.policy.Policy
import com.guardianflow.core.policy.PolicyEngine
import com.guardianflow.core.policy.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class PolicyEngineTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    // 2026-12-17 is a Thursday.
    private fun at(h: Int, m: Int = 0, day: Int = 17) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone)
    private fun decide(p: Policy, now: ZonedDateTime, total: Int = 0, app: Int = 0, pkg: String = "com.game", exempt: Boolean = false) =
        PolicyEngine.decide(p, now, total, app, pkg, exempt)

    @Test fun nothingSetMeansNothingStopped() = assertNull(decide(Policy(), at(12)))

    @Test fun lockedStopsEverythingExceptExempt() {
        val p = Policy(locked = true)
        assertEquals(Reason.LOCKED, decide(p, at(12)))
        assertNull(decide(p, at(12), pkg = "com.android.dialer", exempt = true))
    }

    @Test fun lockCanAllowUnlimitedApps() {
        val p = Policy(locked = true, lockAllowsUnlimitedApps = true, unlimited = setOf("com.book"))
        assertNull(decide(p, at(12), pkg = "com.book"))
        assertEquals(Reason.LOCKED, decide(p, at(12), pkg = "com.game"))
        val strict = p.copy(lockAllowsUnlimitedApps = false)
        assertEquals(Reason.LOCKED, decide(strict, at(12), pkg = "com.book"))
    }

    @Test fun bonusTimeOverridesLockAndLimitsButNotBlocking() {
        val now = at(12)
        val until = now.toInstant().toEpochMilli() + 600_000
        val p = Policy(locked = true, bonusUntilMs = until, dailyEnabled = true, weeklyMinutes = List(7) { 10 }, blocked = setOf("com.bad"))
        assertNull(decide(p, now, total = 99_999))
        assertEquals(Reason.APP_BLOCKED, decide(p, now, pkg = "com.bad"))
        val expired = p.copy(bonusUntilMs = now.toInstant().toEpochMilli() - 1)
        assertEquals(Reason.LOCKED, decide(expired, now))
    }

    @Test fun downtimeCrossesMidnight() {
        val p = Policy(downtimeEnabled = true, downtimeStartMin = 21 * 60, downtimeEndMin = 7 * 60)
        assertEquals(Reason.DOWNTIME, decide(p, at(21, 0)))
        assertEquals(Reason.DOWNTIME, decide(p, at(23, 59)))
        assertEquals(Reason.DOWNTIME, decide(p, at(0, 30)))
        assertEquals(Reason.DOWNTIME, decide(p, at(6, 59)))
        assertNull(decide(p, at(7, 0)))
        assertNull(decide(p, at(20, 59)))
    }

    @Test fun schoolTimeOnlyOnSchoolDays() {
        val p = Policy(schoolEnabled = true, schoolStartMin = 8 * 60, schoolEndMin = 15 * 60)
        assertEquals(Reason.SCHOOL, decide(p, at(9, 0, day = 17)))      // Thursday
        assertNull(decide(p, at(15, 0, day = 17)))
        assertNull(decide(p, at(9, 0, day = 19)))                       // Saturday
        assertNull(decide(p, at(7, 59, day = 17)))
    }

    @Test fun dailyLimitStopsAtTheLimit() {
        val p = Policy(dailyEnabled = true, weeklyMinutes = List(7) { 60 })
        assertNull(decide(p, at(12), total = 3599))
        assertEquals(Reason.DAILY_LIMIT, decide(p, at(12), total = 3600))
    }

    @Test fun todayChangeBeatsTheWeeklyScheduleOnlyForToday() {
        val p = Policy(dailyEnabled = true, weeklyMinutes = List(7) { 60 }, todayMinutes = 120, todayDate = "2026-12-17")
        assertNull(decide(p, at(12), total = 3600))
        assertEquals(Reason.DAILY_LIMIT, decide(p, at(12, day = 18), total = 3600))
        assertEquals(120, PolicyEngine.dailyLimitMinutes(p, LocalDate.of(2026, 12, 17)))
        assertEquals(60, PolicyEngine.dailyLimitMinutes(p, LocalDate.of(2026, 12, 18)))
    }

    @Test fun limit1440MeansNoLimit() {
        val p = Policy(dailyEnabled = true, weeklyMinutes = List(7) { 1440 })
        assertNull(PolicyEngine.dailyLimitMinutes(p, LocalDate.of(2026, 12, 17)))
        assertNull(decide(p, at(12), total = 86_000))
    }

    @Test fun appLimitAndBlockedApps() {
        val p = Policy(appLimitMinutes = mapOf("com.game" to 30), blocked = setOf("com.bad"))
        assertNull(decide(p, at(12), app = 1799))
        assertEquals(Reason.APP_LIMIT, decide(p, at(12), app = 1800))
        assertEquals(Reason.APP_BLOCKED, decide(p, at(12), pkg = "com.bad"))
        assertNull(decide(p, at(12), pkg = "com.other", app = 99_999))
    }

    // An app on the unlimited list is meant to work through every time-based rule, Downtime and School
    // included - not just Daily/App limits. (This test used to assert the opposite for Downtime; that was
    // the actual bug, not the spec - a parent who marks an app unlimited means it, at any hour.)
    @Test fun unlimitedAppsSkipDowntimeAndLimits() {
        val p = Policy(dailyEnabled = true, weeklyMinutes = List(7) { 10 }, unlimited = setOf("com.book"), downtimeEnabled = true)
        assertNull(decide(p, at(12), total = 99_999, pkg = "com.book"))
        assertNull(decide(p, at(22), pkg = "com.book"))
        assertEquals(Reason.DOWNTIME, decide(p, at(22), pkg = "com.other"))
    }

    @Test fun exemptAppsAreNeverStopped() {
        val p = Policy(locked = true, downtimeEnabled = true, blocked = setOf("com.android.dialer"))
        assertNull(decide(p, at(22), pkg = "com.android.dialer", exempt = true))
    }

    @Test fun windowMath() {
        assertTrue(PolicyEngine.inWindow(60, 0, 120))
        assertFalse(PolicyEngine.inWindow(120, 0, 120))
        assertFalse(PolicyEngine.inWindow(500, 300, 300))
    }
}
