package com.guardianflow.child

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.guardianflow.core.pairing.PairingRules
import com.guardianflow.core.perm.Perm
import com.guardianflow.core.perm.PermissionChecks
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.ui.GfCard
import com.guardianflow.core.ui.GfLogo
import com.guardianflow.core.ui.GfScreen
import com.guardianflow.core.ui.GfTextButton
import com.guardianflow.core.ui.IconBadge
import com.guardianflow.core.ui.InfoRow
import com.guardianflow.core.ui.PrimaryButton
import com.guardianflow.core.ui.ScreenTitle
import com.guardianflow.core.ui.SecondaryButton
import com.guardianflow.core.ui.StatusPill
import com.guardianflow.core.ui.StepDots
import com.guardianflow.core.ui.Tone


// ───────────────────────── Welcome ─────────────────────────

private data class WelcomePage(val icon: ImageVector, val title: String, val body: String, val bullets: List<String>)

@Composable
internal fun WelcomeScreen(onDone: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(0) }
    val pages = listOf(
        WelcomePage(
            Icons.Filled.Face, "Hi! Welcome to Guardian Flow Kids",
            "A friendly helper that works with your parent to keep screen time balanced and safe.",
            listOf("Helps you and your family agree on screen time", "Tells you when something needs attention", "You can always see what is going on"),
        ),
        WelcomePage(
            Icons.Filled.Info, "No secrets about what is shared",
            "We want you to know exactly what your parent can see.",
            listOf(
                "How long apps are used today",
                "Whether this app's switches are on or off",
                "This app does not ask to read your messages, photos or passwords",
            ),
        ),
        WelcomePage(
            Icons.Filled.Phone, "Let's connect with your parent",
            "Your parent must say yes before this phone is linked. It only takes a minute.",
            listOf("Ask your parent to open Guardian Flow Parents on their phone", "They tap \"Add a child\" to show a picture (QR) and a short code", "You scan it, and they approve on their phone"),
        ),
    )
    val p = pages[page]
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(14.dp))
            if (page == 0) GfLogo(230.dp) else IconBadge(p.icon, Tone.Info, 84.dp)
            Spacer(Modifier.height(22.dp))
            Text(p.title, style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(p.body, style = MaterialTheme.typography.bodyLarge, color = GfColors.Muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            GfCard {
                p.bullets.forEachIndexed { i, b ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon16()
                        Spacer(Modifier.size(10.dp))
                        Text(b, style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
                    }
                    if (i != p.bullets.lastIndex) Spacer(Modifier.height(10.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        StepDots(pages.size, page)
        Spacer(Modifier.height(14.dp))
        PrimaryButton(if (page == pages.lastIndex) "Let's connect" else "Next", onClick = {
            if (page == pages.lastIndex) onDone() else page += 1
        })
        if (page > 0) GfTextButton("Back", onClick = { page -= 1 })
    }
}

@Composable
private fun Icon16() {
    androidx.compose.material3.Icon(
        Icons.Filled.CheckCircle, contentDescription = null, tint = GfColors.Teal, modifier = Modifier.size(20.dp)
    )
}


// ───────────────────────── Permission wizard ─────────────────────────

private fun permIcon(p: Perm): ImageVector = when (p) {
    Perm.NOTIFICATIONS -> Icons.Filled.Notifications
    Perm.USAGE_ACCESS -> Icons.Filled.Info
    Perm.OVERLAY -> Icons.Filled.Phone
    Perm.BATTERY -> Icons.Filled.Build
    Perm.DEVICE_ADMIN -> Icons.Filled.Lock
    Perm.LOCATION -> Icons.Filled.LocationOn
    Perm.ACTIVITY_LOG -> Icons.Filled.History
    Perm.CALLS_MESSAGES -> Icons.Filled.Phone
    Perm.CALL_SCREENING -> Icons.Filled.Phone
}

@Composable
internal fun PermissionsScreen(
    adminReceiver: ComponentName,
    resumeTick: Int,
    requestNotifications: () -> Unit,
    requestLocation: () -> Unit,
    requestCallsAndSms: () -> Unit = {},
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var adminHelp by rememberSaveable { mutableStateOf(false) }
    // Re-read the switches every time the app comes back to the screen.
    val state = remember(resumeTick) { Perm.values().associateWith { PermissionChecks.isGranted(context, it, adminReceiver) } }
    val requiredLeft = Perm.values().count { it.required && state[it] != true }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        ScreenTitle("Let's switch on a few things", "Each one opens an Android settings page. Turn it on, then come back here.")
        val next = Perm.values().firstOrNull { it.required && state[it] != true }
        val doneCount = Perm.values().count { it.required && state[it] == true }
        val totalReq = Perm.values().count { it.required }
        GfCard(tint = GfColors.SoftBlue, borderColor = GfColors.SoftBlue) {
            Text(if (next == null) "All required settings are on." else "Step ${doneCount + 1} of $totalReq: ${next.title}", fontWeight = FontWeight.Bold, color = GfColors.Navy)
            Spacer(Modifier.height(4.dp))
            Text(
                if (next == null) "You are done. Keep them on, because the controls stop working if any is switched off."
                else next.why + " Tap Turn on below, switch it on, then come back here.",
                style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink,
            )
            Spacer(Modifier.height(8.dp))
            Text("Keep these OFF in your phone's settings:", fontWeight = FontWeight.Bold, color = GfColors.Navy)
            Text("Battery saver or \"Restricted\" battery for Guardian Flow Kids, and \"Pause app activity if unused\" (or \"Remove permissions if app is unused\"). If they are on, Android can switch the controls off.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
        }
        // Android's "allow restricted settings" screen (the one with the three dots) only exists for the
        // Activity log switch (it uses Accessibility, which Android blocks for apps installed from a file).
        // Every other switch here opens its own normal settings page and was never subject to that block, so
        // this card used to send people hunting for three dots that were never going to be there.
        if (state[Perm.ACTIVITY_LOG] != true) {
            GfCard(tint = GfColors.SoftBlue, borderColor = GfColors.SoftBlue) {
                Text("Activity log switch greyed out or won't turn on?", fontWeight = FontWeight.Bold, color = GfColors.Navy)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Because this app was installed from a file, Android blocks this one switch at first. There is a simple fix.",
                    style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink,
                )
                GfTextButton("Show me the fix", onClick = { showHelp = true })
            }
        }
        Perm.values().forEach { p ->
            val on = state[p] == true
            GfCard {
                InfoRow(
                    permIcon(p), p.title + if (p.required) "" else " (optional)", p.why,
                    tone = if (on) Tone.Good else Tone.Info,
                    trailing = { StatusPill(if (on) "On" else "Off", if (on) Tone.Good else Tone.Warn) },
                )
                if (!on) {
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton("Turn on", onClick = {
                        val fineLocationGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        when {
                            // Android's own runtime-permission pop-up for these two also runs inside the
                            // permission-controller app, which SettingsGuard treats as protected (same reason as
                            // Uninstall) once Activity log is on - without opening this window first, the guard
                            // would close the pop-up itself before it could ever be answered.
                            p == Perm.NOTIFICATIONS -> { SettingsGuard.allowBriefly(context); requestNotifications() }
                            p == Perm.CALLS_MESSAGES -> { SettingsGuard.allowBriefly(context); requestCallsAndSms() }
                            // Shows Android's own pop-up, like Notifications does, instead of only opening Settings.
                            // "Allow all the time" still has to be finished in Settings afterwards — Android itself
                            // requires that extra step for background location on every app, not just this one.
                            p == Perm.LOCATION && !fineLocationGranted -> { SettingsGuard.allowBriefly(context); requestLocation() }
                            p == Perm.DEVICE_ADMIN -> {
                                SettingsGuard.allowBriefly(context)
                                // The direct page, tried first: it is the one that reliably opens straight to
                                // Device admin apps on real phones. Falls back to Android's own "activate this
                                // admin" flow if a phone does not have that exact settings screen.
                                val direct = Intent().setClassName("com.android.settings", "com.android.settings.DeviceAdminSettings").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                try { context.startActivity(direct) }
                                catch (e: Exception) {
                                    try { context.startActivity(PermissionChecks.settingsIntent(context, p, adminReceiver)) }
                                    catch (e2: ActivityNotFoundException) { Toast.makeText(context, "This phone has no page for that. Open Settings and search for it.", Toast.LENGTH_LONG).show() }
                                }
                            }
                            p == Perm.ACTIVITY_LOG -> {
                                SettingsGuard.allowBriefly(context)
                                // Tries to jump straight to Guardian Flow's own switch in the Accessibility list.
                                // This only works on some phones (it depends on the Settings app Android ships
                                // with), so it falls back to the plain Accessibility list either way.
                                val svc = ComponentName(context, ActivityLogService::class.java).flattenToString()
                                val direct = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, svc)
                                try { context.startActivity(direct) }
                                catch (e: Exception) {
                                    try { context.startActivity(PermissionChecks.settingsIntent(context, p, adminReceiver)) }
                                    catch (e2: ActivityNotFoundException) { Toast.makeText(context, "This phone has no page for that. Open Settings and search for it.", Toast.LENGTH_LONG).show() }
                                }
                            }
                            else -> {
                                try {
                                    SettingsGuard.allowBriefly(context); context.startActivity(PermissionChecks.settingsIntent(context, p, adminReceiver))
                                } catch (e: ActivityNotFoundException) {
                                    Toast.makeText(context, "This phone has no page for that. Open Settings and search for it.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    })
                    if (p == Perm.DEVICE_ADMIN) TextButton(onClick = { adminHelp = true }) { Text("Show me the steps") }
                }
            }
        }
        PrimaryButton(if (requiredLeft == 0) "All set – continue" else "Continue later", onClick = onDone)
    }

    if (adminHelp) {
        AlertDialog(
            onDismissRequest = { adminHelp = false },
            title = { Text("Turn on Device administrator") },
            text = {
                Text(
                    "Easiest way:\n" +
                        "1. Tap \"Turn on\" under Device administrator.\n" +
                        "2. Tap \"Activate this device admin app\".\n\n" +
                        "If Android sends you back without asking, do it by hand:\n" +
                        "1. Open Settings.\n" +
                        "2. Tap Security and privacy (or Password and security).\n" +
                        "3. Tap More security settings (or Privacy).\n" +
                        "4. Tap Device admin apps.\n" +
                        "5. Tap Guardian Flow Kids, then Activate.\n\n" +
                        "You can also search for \"device admin\" at the top of Settings.\n\n" +
                        "Note: Android always lets someone turn this off again. If that happens, your parent is told."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    adminHelp = false
                    SettingsGuard.allowBriefly(context)
                    val direct = android.content.Intent().setClassName("com.android.settings", "com.android.settings.DeviceAdminSettings").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { context.startActivity(direct) }
                    catch (e: Exception) {
                        try { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        catch (e2: Exception) { Toast.makeText(context, "Open Settings and search for device admin.", Toast.LENGTH_LONG).show() }
                    }
                }) { Text("Open the settings page") }
            },
            dismissButton = { TextButton(onClick = { adminHelp = false }) { Text("Close") } },
        )
    }
    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text("Allow restricted settings") },
            text = {
                Text(
                    "The three dots only appear AFTER you first try the switch in Accessibility, so do this in order:\n\n" +
                        "1. Go to Accessibility (Close this first, then tap \"Turn on\" for Activity log again).\n" +
                        "2. Find Guardian Flow Kids and tap it, then tap its switch, even though it looks stuck off.\n" +
                        "3. A message about a \"restricted setting\" will pop up - tap OK on it.\n" +
                        "4. Now tap \"Open app info\" below. The three dots (⋮) at the top right should now be there.\n" +
                        "5. Tap the three dots, then \"Allow restricted settings\", and confirm with your PIN or fingerprint.\n" +
                        "6. Go back to Accessibility and turn the switch on - it should work now.\n\n" +
                        "If the three dots still don't show up after step 3, this phone isn't blocking the switch that way, " +
                        "and going straight back to Accessibility to turn it on should just work."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showHelp = false
                    SettingsGuard.allowBriefly(context)
                    context.startActivity(PermissionChecks.appInfoIntent(context))
                }) { Text("Open app info") }
            },
            dismissButton = { TextButton(onClick = { showHelp = false }) { Text("Close") } },
        )
    }
}



/** Shown once, before the phone is linked, so the child (or parent) knows what is coming and what to switch on. */
@Composable
internal fun SetupGuideScreen(onDone: () -> Unit) {
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        ScreenTitle("Before we start", "Here is everything this phone will need. We will walk you through each step.")
        GfCard {
            Text("1. Link this phone", fontWeight = FontWeight.Bold, color = GfColors.Navy)
            Text("Type the code from your parent's Guardian Flow Parents app. Your parent must approve this phone.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
        }
        GfCard {
            Text("2. Turn these ON", fontWeight = FontWeight.Bold, color = GfColors.Navy)
            Text("Notifications\nUsage access\nDisplay over other apps\nLocation: Allow all the time, with Location (GPS) on\nBattery: Unrestricted\nDevice administrator", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
        }
        GfCard {
            Text("3. Keep these OFF", fontWeight = FontWeight.Bold, color = GfColors.Navy)
            Text("Battery saver for Guardian Flow Kids\nPause app activity if unused (Remove permissions if app is unused)\nAnything that closes background apps", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
        }
        GfCard {
            Text("4. Optional", fontWeight = FontWeight.Bold, color = GfColors.Navy)
            Text("Activity log: a quiet text list of apps and screen titles. Not required; turned on once in Settings if your parent asks for it.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
        }
        GfCard {
            Text("5. Good to know", fontWeight = FontWeight.Bold, color = GfColors.Navy)
            Text("Guardian Flow Kids only uses what is listed here. It does not read messages, photos or passwords. If a setting is switched off later, your parent is told and the controls stop working.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
        }
        PrimaryButton("Start", onClick = onDone)
    }
}
