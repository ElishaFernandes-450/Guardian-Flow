package com.guardianflow.child

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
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
import com.guardianflow.core.ui.DemoBanner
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

private enum class Stage { Welcome, Join, Waiting, Permissions, Home }

@Composable
fun ChildApp(
    prefs: SharedPreferences,
    adminReceiver: ComponentName,
    resumeTick: Int,
    requestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    var stage by rememberSaveable {
        mutableStateOf(
            when {
                !prefs.getBoolean("welcomed", false) -> Stage.Welcome
                !prefs.getBoolean("paired", false) -> Stage.Join
                else -> Stage.Home
            }
        )
    }
    var demoPin by rememberSaveable { mutableStateOf("") }
    var preview by rememberSaveable { mutableStateOf(-1) }

    // Keep the background check running once the phone is "paired" (demo).
    if (prefs.getBoolean("paired", false)) PermissionWatcher.schedule(context)

    Column(Modifier.fillMaxSize().background(GfColors.Bg)) {
        DemoBanner()
        Box(Modifier.weight(1f)) {
            when (stage) {
                Stage.Welcome -> WelcomeScreen(onDone = {
                    prefs.edit().putBoolean("welcomed", true).apply()
                    stage = Stage.Join
                })
                Stage.Join -> JoinScreen(onCodeAccepted = {
                    demoPin = PairingRules.randomDemoPin()
                    stage = Stage.Waiting
                })
                Stage.Waiting -> WaitingScreen(
                    pin = demoPin,
                    onDemoApproved = {
                        prefs.edit().putBoolean("paired", true).apply()
                        PermissionWatcher.schedule(context)
                        stage = Stage.Permissions
                    },
                    onCancel = { stage = Stage.Join },
                )
                Stage.Permissions -> PermissionsScreen(
                    adminReceiver = adminReceiver,
                    resumeTick = resumeTick,
                    requestNotifications = requestNotifications,
                    onDone = { stage = Stage.Home },
                )
                Stage.Home -> HomeScreen(
                    adminReceiver = adminReceiver,
                    resumeTick = resumeTick,
                    onFixPermissions = { stage = Stage.Permissions },
                    onPreview = { preview = it },
                    onResetDemo = {
                        prefs.edit().clear().apply()
                        PermissionWatcher.cancel(context)
                        stage = Stage.Welcome
                    },
                )
            }
            if (preview >= 0) LockPreview(preview) { preview = -1 }
        }
    }
}

// ───────────────────────── Welcome ─────────────────────────

private data class WelcomePage(val icon: ImageVector, val title: String, val body: String, val bullets: List<String>)

@Composable
private fun WelcomeScreen(onDone: () -> Unit) {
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
            listOf("Ask your parent to open Guardian Flow on their phone", "They tap \"Add a child\" to show a picture (QR) and a short code", "You scan it, and they approve on their phone"),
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
            if (page == 0) GfLogo(168.dp) else IconBadge(p.icon, Tone.Info, 84.dp)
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

// ───────────────────────── Join ─────────────────────────

@Composable
private fun JoinScreen(onCodeAccepted: () -> Unit) {
    val context = LocalContext.current
    var code by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun tryCode(raw: String) {
        if (PairingRules.isValidCode(raw)) {
            error = null
            onCodeAccepted()
        } else {
            error = "That code does not look right. It has 10 letters and numbers. Please check and try again."
        }
    }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        ScreenTitle("Connect to your parent", "Ask your parent to show you the picture (QR) or the short code on their phone.")
        GfCard {
            InfoRow(Icons.Filled.Phone, "Scan the picture", "The quickest way. Point the camera at your parent's screen.")
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Scan QR picture", onClick = {
                val options = GmsBarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build()
                GmsBarcodeScanning.getClient(context, options).startScan()
                    .addOnSuccessListener { barcode ->
                        val found = PairingRules.codeFromScan(barcode.rawValue)
                        if (found != null) tryCode(found)
                        else error = "That picture is not a Guardian Flow code. Ask your parent to show the one in the Guardian Flow app."
                    }
                    .addOnFailureListener {
                        error = "The scanner could not open. You can type the code below instead."
                    }
            })
        }
        GfCard {
            InfoRow(Icons.Filled.Lock, "Or type the code", "10 letters and numbers. Spaces and dashes are fine.")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { c -> c.isLetterOrDigit() || c == '-' || c == ' ' }.take(14).uppercase() },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("ABCDE-12345") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp),
            )
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Use this code", onClick = { tryCode(code) }, enabled = code.isNotBlank())
        }
        if (error != null) {
            GfCard(tint = GfColors.BadSoft, borderColor = GfColors.BadSoft) {
                Text(error!!, color = GfColors.Bad, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text(
            "Demo mode: any well-formed code is accepted, because nothing is really connected yet.",
            style = MaterialTheme.typography.bodySmall, color = GfColors.Muted,
        )
    }
}

// ───────────────────────── Waiting for parent ─────────────────────────

@Composable
private fun WaitingScreen(pin: String, onDemoApproved: () -> Unit, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(6.dp))
        ScreenTitle("Show this number to your parent", "Your parent types it on their phone to say yes. Only they can do this.")
        GfCard(tint = GfColors.SoftBlue, borderColor = GfColors.SoftBlue) {
            Text(
                pin.chunked(3).joinToString("  "),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                fontSize = 46.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = GfColors.Primary,
            )
        }
        Text(
            "Waiting for your parent to approve…",
            style = MaterialTheme.typography.titleMedium, color = GfColors.Navy,
        )
        Text(
            "If they type the number wrong 5 times, this request is cancelled and you start again.",
            style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted, textAlign = TextAlign.Center,
        )
        GfCard(tint = GfColors.WarnSoft, borderColor = GfColors.WarnSoft) {
            Text("Demo only", color = GfColors.Warn, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "No real parent exists in this version. Tap the button to pretend your parent approved.",
                style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink,
            )
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Pretend my parent approved", onClick = onDemoApproved)
        }
        GfTextButton("Cancel and go back", onClick = onCancel)
    }
}

// ───────────────────────── Permission wizard ─────────────────────────

private fun permIcon(p: Perm): ImageVector = when (p) {
    Perm.NOTIFICATIONS -> Icons.Filled.Notifications
    Perm.USAGE_ACCESS -> Icons.Filled.Info
    Perm.OVERLAY -> Icons.Filled.Phone
    Perm.BATTERY -> Icons.Filled.Build
    Perm.DEVICE_ADMIN -> Icons.Filled.Lock
}

@Composable
private fun PermissionsScreen(
    adminReceiver: ComponentName,
    resumeTick: Int,
    requestNotifications: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    var showHelp by rememberSaveable { mutableStateOf(false) }
    // Re-read the switches every time the app comes back to the screen.
    val state = remember(resumeTick) { Perm.values().associateWith { PermissionChecks.isGranted(context, it, adminReceiver) } }
    val requiredLeft = Perm.values().count { it.required && state[it] != true }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        ScreenTitle("Let's switch on a few things", "Each one opens an Android settings page. Turn it on, then come back here.")
        if (requiredLeft > 0) {
            GfCard(tint = GfColors.SoftBlue, borderColor = GfColors.SoftBlue) {
                Text("Android says \"restricted\" or \"denied\"?", fontWeight = FontWeight.Bold, color = GfColors.Navy)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Because this app was installed from a file, Android may block some switches at first. There is a simple fix.",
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
                        if (p == Perm.NOTIFICATIONS) {
                            requestNotifications()
                        } else {
                            try {
                                context.startActivity(PermissionChecks.settingsIntent(context, p, adminReceiver))
                            } catch (e: ActivityNotFoundException) {
                                Toast.makeText(context, "This phone has no page for that. Open Settings and search for it.", Toast.LENGTH_LONG).show()
                            }
                        }
                    })
                }
            }
        }
        PrimaryButton(if (requiredLeft == 0) "All set – continue" else "Continue later", onClick = onDone)
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text("Allow restricted settings") },
            text = {
                Text(
                    "1. Tap \"Open app info\" below.\n" +
                        "2. Tap the three dots (⋮) at the top right.\n" +
                        "3. Tap \"Allow restricted settings\" and confirm with your PIN or fingerprint.\n" +
                        "4. Come back here and try the switch again.\n\n" +
                        "If you do not see the three dots, switch the permission once first so Android shows them."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showHelp = false
                    context.startActivity(PermissionChecks.appInfoIntent(context))
                }) { Text("Open app info") }
            },
            dismissButton = { TextButton(onClick = { showHelp = false }) { Text("Close") } },
        )
    }
}

// ───────────────────────── Home ─────────────────────────

@Composable
private fun HomeScreen(
    adminReceiver: ComponentName,
    resumeTick: Int,
    onFixPermissions: () -> Unit,
    onPreview: (Int) -> Unit,
    onResetDemo: () -> Unit,
) {
    val context = LocalContext.current
    val missing = remember(resumeTick) { PermissionChecks.missingRequired(context, adminReceiver) }
    val ok = missing.isEmpty()

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GfLogo(52.dp)
            Spacer(Modifier.size(12.dp))
            Column {
                Text("Guardian Flow Kids", style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                Text("Linked to: your parent (demo)", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
            }
        }
        GfCard(
            tint = if (ok) GfColors.GoodSoft else GfColors.WarnSoft,
            borderColor = if (ok) GfColors.GoodSoft else GfColors.WarnSoft,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning, if (ok) Tone.Good else Tone.Warn, 52.dp)
                Spacer(Modifier.size(14.dp))
                Column {
                    Text(if (ok) "All set" else "Needs attention", style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                    Text(
                        if (ok) "Everything this app needs is switched on."
                        else "Please switch on: " + missing.joinToString { it.title },
                        style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink,
                    )
                }
            }
            if (!ok) {
                Spacer(Modifier.height(14.dp))
                PrimaryButton("Fix it now", onClick = onFixPermissions)
            }
        }
        GfCard {
            Text("What your parent can see", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(10.dp))
            InfoRow(Icons.Filled.Home, "App time", "How long each app was used today.")
            Spacer(Modifier.height(12.dp))
            InfoRow(Icons.Filled.Settings, "Switch status", "Whether this app's switches are on or off.")
            Spacer(Modifier.height(12.dp))
            InfoRow(Icons.Filled.Lock, "Not shared", "This app does not ask to read your messages, photos or passwords.")
        }
        GfCard {
            Text("Today (pretend numbers)", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(6.dp))
            Text("1 h 34 min of 2 h 30 min used. Bedtime 8:30 pm.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
            Spacer(Modifier.height(4.dp))
            Text("In this demo nothing is measured or enforced yet.", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
        }
        GfCard {
            Text("Time-up screens (preview)", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(4.dp))
            Text("This is what you will see when time is up. Nothing is locked in this demo.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Time up", "Bed", "Break").forEachIndexed { i, t ->
                    Box(Modifier.weight(1f)) { SecondaryButton(t, onClick = { onPreview(i) }) }
                }
            }
        }
        SecondaryButton("Check my switches again", onClick = onFixPermissions)
        GfTextButton("Start the demo over", onClick = onResetDemo, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}


// ───────────────────────── Time-up preview ─────────────────────────

@Composable
private fun LockPreview(kind: Int, onClose: () -> Unit) {
    val (title, line) = when (kind) {
        0 -> "Time is up" to "You used this phone for 2 h 30 min today"
        1 -> "Time for bed" to "Come back at 7:00 am"
        else -> "Time for a break" to "Your parent paused this phone"
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF1F2128)).clickable(enabled = false) {}) {
        Column(
            Modifier.fillMaxSize().navigationBarsPadding().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(84.dp).clip(CircleShape).background(Color(0xFF2E3140)), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(
                    if (kind == 1) Icons.Filled.Home else Icons.Filled.Lock, null,
                    tint = Color.White, modifier = Modifier.size(40.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(title, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(line, color = Color(0xFFC4C7D0), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1f))
            Text(
                "Your parent can change screen time any time in the Guardian Flow app.",
                color = Color(0xFF9EA3B0), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = {}) { Text("Ask for more time", color = Color(0xFF8AB4FF)) }
                TextButton(onClick = {}) { Text("Emergency", color = Color(0xFF8AB4FF)) }
            }
            Text("(Preview only: these buttons do nothing yet.)", color = Color(0xFF9EA3B0), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Close preview", onClick = onClose)
        }
    }
}
