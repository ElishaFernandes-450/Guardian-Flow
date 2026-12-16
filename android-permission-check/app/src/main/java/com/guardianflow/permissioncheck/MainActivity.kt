package com.guardianflow.permissioncheck

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Guardian Flow permission test app (test only, not connected to any Guardian Flow data).
 * It shows which permissions a guardian app would need, whether each is ON or OFF right now,
 * a shortcut to the matching Android setting, and a log of anything that was switched off or on
 * since the app was last open. Nothing leaves the phone except what the person copies out with "Copy results".
 */
class MainActivity : Activity() {

    private class Check(
        val key: String,
        val title: String,
        val why: String,
        val isOn: () -> Boolean,
        val openLabel: String?,
        val open: (() -> Unit)?
    )

    private lateinit var checks: List<Check>
    private lateinit var content: LinearLayout

    // Colours follow the phone's light/dark setting so text is never the same colour as the background.
    private val night: Boolean
        get() = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    private val bgColor get() = if (night) Color.rgb(0x12, 0x12, 0x12) else Color.WHITE
    private val fgColor get() = if (night) Color.rgb(0xEE, 0xEE, 0xEE) else Color.rgb(0x11, 0x11, 0x11)
    private val softColor get() = if (night) Color.rgb(0xB5, 0xB5, 0xB5) else Color.rgb(0x55, 0x55, 0x55)
    private val goodColor get() = if (night) Color.rgb(0x5B, 0xD9, 0x82) else Color.rgb(0x1B, 0x7F, 0x3B)
    private val cardColor get() = if (night) Color.rgb(0x1E, 0x1E, 0x22) else Color.rgb(0xF1, 0xF3, 0xF6)
    private val accentColor get() = if (night) Color.rgb(0x2A, 0x2A, 0x40) else Color.rgb(0xE6, 0xEC, 0xFF)
    private val badColor get() = if (night) Color.rgb(0xFF, 0x7A, 0x7A) else Color.rgb(0xB0, 0x2A, 0x2A)
    private val prefs by lazy { getSharedPreferences("gf_permission_check", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        checks = buildChecks()
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bgColor)
        styleSystemBars()
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }
        scroll.addView(content)
        setContentView(scroll)
    }

    @Suppress("DEPRECATION")
    private fun styleSystemBars() {
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor
        // Dark icons on a light screen, light icons on a dark screen, so the clock and battery stay visible.
        val flags = if (night) 0 else (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0))
        window.decorView.systemUiVisibility = flags
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    // ------------------------------------------------------------------ the checks

    private fun buildChecks(): List<Check> = listOf(
        Check(
            "usage", "Usage access",
            "Lets a guardian app see which app is in use and for how long. Needed for screen-time limits.",
            { hasUsageAccess() },
            "Open Usage access settings",
            { launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))) }
        ),
        Check(
            "overlay", "Display over other apps",
            "Lets a guardian app show a lock screen on top of a blocked app.",
            { Settings.canDrawOverlays(this) },
            "Open Display-over-apps settings",
            { launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        ),
        Check(
            "accessibility", "Accessibility service",
            "A stronger way to notice which app is open. Android 13 and later may block this for apps installed from a file (not from a store).",
            { isAccessibilityOn() },
            "Open Accessibility settings",
            { launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        ),
        Check(
            "notifications", "Notifications",
            "Lets the app warn the child and tell a parent when something is switched off.",
            { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled() },
            "Allow notifications",
            { askForNotifications() }
        ),
        Check(
            "battery", "Unrestricted battery use",
            "Stops the phone from putting the guardian app to sleep in the background.",
            { (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) },
            "Open battery settings",
            { launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        ),
        Check(
            "admin", "Device administrator",
            "An older Android feature. It can protect against some removal, but it is weaker than a fully managed phone.",
            { dpm().isAdminActive(adminComponent()) },
            "Ask to become device administrator",
            {
                launch(
                    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent())
                        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_description))
                )
            }
        ),
        Check(
            "owner", "Fully managed phone (device owner)",
            "The only mode where Android lets an app block its own uninstall and lock many settings. It can only be set up on a phone that is new or has been factory reset, so it is normally OFF here.",
            { dpm().isDeviceOwnerApp(packageName) },
            null,
            null
        )
    )

    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        } else {
            legacyUsageMode(ops)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    @Suppress("DEPRECATION")
    private fun legacyUsageMode(ops: AppOpsManager): Int =
        ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)

    @Suppress("DEPRECATION")
    private fun legacyInstaller(): String? = packageManager.getInstallerPackageName(packageName)

    private fun isAccessibilityOn(): Boolean {
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, CheckerAccessibilityService::class.java)
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else {
            launch(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }

    private fun dpm() = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private fun adminComponent() = ComponentName(this, CheckerAdminReceiver::class.java)

    private fun launch(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "This phone has no screen for that setting.", Toast.LENGTH_LONG).show()
        } catch (e: SecurityException) {
            Toast.makeText(this, "Android refused to open that setting.", Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------ device facts

    private fun installSource(): String {
        val src = try {
            if (Build.VERSION.SDK_INT >= 30) {
                packageManager.getInstallSourceInfo(packageName).installingPackageName
            } else {
                legacyInstaller()
            }
        } catch (e: Exception) {
            null
        }
        return src ?: "none (installed from a file, not from a store)"
    }

    private fun deviceFacts(): String =
        "Phone: ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "Installed by: ${installSource()}"

    // ------------------------------------------------------------------ change log

    private fun updateLog(states: Map<String, Boolean>) {
        val previous = prefs.getString("last_state", null)
        val now = states.entries.joinToString(";") { "${it.key}=${if (it.value) 1 else 0}" }
        if (previous != null && previous != now) {
            val before = previous.split(';').mapNotNull {
                val p = it.split('='); if (p.size == 2) p[0] to (p[1] == "1") else null
            }.toMap()
            val stamp = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date())
            val lines = checks.mapNotNull { c ->
                val was = before[c.key]
                val isNow = states[c.key] ?: return@mapNotNull null
                if (was != null && was != isNow) "$stamp  ${c.title} was switched ${if (isNow) "ON" else "OFF"}" else null
            }
            if (lines.isNotEmpty()) {
                val old = prefs.getString("log", "") ?: ""
                val merged = (lines + old.split('\n').filter { it.isNotBlank() }).take(30).joinToString("\n")
                prefs.edit().putString("log", merged).apply()
            }
        }
        prefs.edit().putString("last_state", now).apply()
    }

    // ------------------------------------------------------------------ screen

    private fun render() {
        val states = checks.associate { it.key to runCatching { it.isOn() }.getOrDefault(false) }
        updateLog(states)
        content.removeAllViews()

        content.addView(text("Permission check", 24f, bold = true))
        content.addView(text("Guardian Flow test app. Not connected to any family or account.", 14f, topDp = 2, color = softColor))

        // Phone facts
        val facts = card()
        facts.addView(text(deviceFacts(), 13f, color = softColor))
        content.addView(facts)

        // Restricted-settings hint
        val hint = card(accent = true)
        hint.addView(text("Android says \"denied\" or \"restricted\"?", 15f, bold = true))
        hint.addView(text("Tap below, then the three dots (top right), then \"Allow restricted settings\". Come back and try again.", 13.5f, topDp = 4))
        hint.addView(button("Open this app's Android info page") {
            launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        content.addView(hint)

        content.addView(text("Permissions", 18f, bold = true, topDp = 22))
        for (c in checks) {
            val on = states[c.key] == true
            val box = card()
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = text(c.title, 16f, bold = true)
            title.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            header.addView(title)
            header.addView(badge(if (on) "ON" else "OFF", on))
            box.addView(header)
            box.addView(text(c.why, 13.5f, topDp = 6, color = softColor))
            if (c.open != null && c.openLabel != null) {
                box.addView(button(c.openLabel) { c.open.invoke() })
            }
            content.addView(box)
        }

        content.addView(text("Changes noticed", 18f, bold = true, topDp = 22))
        val logBox = card()
        val log = prefs.getString("log", "") ?: ""
        logBox.addView(text(if (log.isBlank()) "Nothing yet. Switch a permission OFF in Android settings, then open this app again." else log, 13.5f))
        logBox.addView(text("This test only notices changes when the app is opened. Noticing them in the background is something the real child app has to do.", 12.5f, topDp = 8, color = softColor))
        content.addView(logBox)

        content.addView(button("Copy results") { copyResults(states) })
    }

    private fun copyResults(states: Map<String, Boolean>) {
        val sb = StringBuilder("GF Permission Check results\n")
        sb.append(deviceFacts()).append("\n\n")
        for (c in checks) sb.append(c.title).append(": ").append(if (states[c.key] == true) "ON" else "OFF").append('\n')
        val log = prefs.getString("log", "") ?: ""
        sb.append("\nChanges noticed:\n").append(if (log.isBlank()) "none" else log)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("GF Permission Check", sb.toString()))
        Toast.makeText(this, "Copied. Paste it into your chat.", Toast.LENGTH_LONG).show()
    }

    // ------------------------------------------------------------------ small view helpers

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, bold: Boolean = false, topDp: Int = 0, color: Int = fgColor): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(topDp)
            layoutParams = lp
        }

    private fun card(accent: Boolean = false): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (accent) accentColor else cardColor)
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(12)
            layoutParams = lp
        }

    private fun badge(label: String, on: Boolean): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(if (on) Color.rgb(0x1B, 0x7F, 0x3B) else Color.rgb(0xB0, 0x2A, 0x2A))
            }
        }

    private fun button(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { _: View -> onClick() }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(8)
            layoutParams = lp
        }
}
