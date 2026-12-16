package com.guardianflow.core.data

/** Pretend data used in DEMO MODE. Nothing here is a real person. */
data class DemoChild(
    val id: String,
    val name: String,
    val age: Int,
    val deviceName: String,
    val screenTimeMinutesToday: Int,
    val dailyLimitMinutes: Int,
    val bedtime: String,
    val permissionsOk: Boolean,
    val topApps: List<Pair<String, Int>>,
)

object DemoData {
    fun children(): List<DemoChild> = listOf(
        DemoChild(
            id = "demo-1", name = "Maya (demo)", age = 11, deviceName = "Maya's tablet (demo)",
            screenTimeMinutesToday = 94, dailyLimitMinutes = 150, bedtime = "8:30 pm",
            permissionsOk = true,
            topApps = listOf("Drawing app" to 38, "Reading app" to 31, "Maps" to 25),
        ),
        DemoChild(
            id = "demo-2", name = "Leo (demo)", age = 14, deviceName = "Leo's phone (demo)",
            screenTimeMinutesToday = 171, dailyLimitMinutes = 180, bedtime = "9:30 pm",
            permissionsOk = false,
            topApps = listOf("Video app" to 70, "Chat app" to 55, "Game" to 46),
        ),
    )

    fun minutesText(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "$m min"
            m == 0 -> "$h h"
            else -> "$h h $m min"
        }
    }

    /** Pretend minutes for the last 7 days (oldest first, today last). */
    fun weekly(c: DemoChild): List<Int> = when (c.id) {
        "demo-1" -> listOf(210, 95, 70, 130, 155, 80, c.screenTimeMinutesToday)
        "demo-2" -> listOf(250, 160, 140, 200, 230, 120, c.screenTimeMinutesToday)
        else -> listOf(0, 0, 0, 0, 0, 0, c.screenTimeMinutesToday)
    }

    val weekDays = listOf("Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed")
}
