package com.guardianflow.parent

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.guardianflow.core.security.PinRules
import com.guardianflow.core.theme.GfColors

/** True when this phone still needs the first-time setup (PIN, and fingerprint or face where the phone has it). */
internal fun parentSetupNeeded(ctx: android.content.Context, prefs: android.content.SharedPreferences): Boolean {
    val lock = LockSettings.get(ctx)
    val bioStatus = biometricStatus(ctx)
    val needsBio = (bioStatus == "ready" || bioStatus.startsWith("Add a fingerprint")) && !lock.biometric
    return !prefs.getBoolean("parent_setup_done", false) || !lock.hasPin || needsBio
}

/**
 * The first-time setup, shown once right after the first sign-in. A PIN and fingerprint or face unlock are compulsory
 * (fingerprint only where the phone has a sensor). Everything else is explained here so nobody has to hunt in Settings.
 */
@Composable
internal fun SetupWizard(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val lock = remember { LockSettings.get(ctx) }
    var step by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }

    // Coming back from the phone's Settings (after adding a fingerprint) re-checks it.
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick += 1 }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val total = 5
    val hasPin = remember(tick) { lock.hasPin }
    val bioStatus = remember(tick) { biometricStatus(ctx) }
    val bioOn = remember(tick) { lock.biometric }

    FlScreen("Set up Guardian Flow · ${step + 1} of $total", onBack = { if (step > 0) { step -= 1; note = null } }) {
        when (step) {
            0 -> {
                FlBlock {
                    Text("Welcome. Let's set this phone up.", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("It takes about a minute. You will do these things now, so you never have to look for them in Settings:", color = GfColors.Muted)
                }
                Tick("Make a PIN for the app", "Compulsory")
                Tick("Turn on fingerprint or face unlock", "Compulsory on phones that have it")
                Tick("Choose when the app locks itself", "")
                Tick("See what to turn on and off on your child's phone", "")
                FlPill("Start", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { step = 1 })
            }
            1 -> {
                FlBlock {
                    Text("1. Make an app PIN", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Your child may pick up your phone. The PIN keeps your child's controls safe. It is saved on this phone only, scrambled.", color = GfColors.Muted)
                }
                if (hasPin) {
                    FlBlock { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.CheckCircle, null, tint = GfColors.Good); Spacer(Modifier.width(12.dp)); Text("PIN is set", color = GfColors.Ink) } }
                    FlPill("Next", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { step = 2 })
                } else {
                    var a by remember { mutableStateOf("") }
                    var b by remember { mutableStateOf("") }
                    var err by remember { mutableStateOf<String?>(null) }
                    FlBlock {
                        PinField(a, "PIN (4 to 8 digits)") { a = it }
                        Spacer(Modifier.height(8.dp))
                        PinField(b, "Type it again") { b = it }
                        val e = err
                        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(top = 8.dp))
                    }
                    FlPill("Save PIN", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                        when {
                            !PinRules.isValid(a) -> err = "Use 4 to 8 digits."
                            PinRules.isWeak(a) -> err = "That PIN is too easy to guess. Avoid 1234 or 0000."
                            a != b -> err = "The two PINs do not match."
                            else -> { lock.setPin(a); err = null; tick += 1 }
                        }
                    })
                }
            }
            2 -> {
                FlBlock {
                    Text("2. Fingerprint or face unlock", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Your phone checks it. Guardian Flow never sees or saves your fingerprint or face. It is compulsory so only you can open the controls.", color = GfColors.Muted)
                }
                when {
                    bioOn && bioStatus == "ready" || bioOn -> {
                        FlBlock { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.CheckCircle, null, tint = GfColors.Good); Spacer(Modifier.width(12.dp)); Text("Fingerprint or face unlock is on", color = GfColors.Ink) } }
                        FlPill("Next", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { step = 3 })
                    }
                    bioStatus == "ready" -> {
                        FlPill("Turn on now", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                            askBiometric(ctx, "Turn on fingerprint or face unlock", onOk = { lock.biometric = true; tick += 1; note = null }, onFail = { note = it })
                        })
                    }
                    bioStatus.startsWith("Add a fingerprint") -> {
                        FlBlock { Text("This phone has no fingerprint or face saved yet. Add one in the phone's Settings, then come back here.", color = GfColors.Warn) }
                        FlPill("Open phone settings to add one", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                            try {
                                val i = if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_BIOMETRIC_ENROLL).putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                                else Intent(Settings.ACTION_SECURITY_SETTINGS)
                                ctx.startActivity(i)
                            } catch (e: Exception) { try { ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (e2: Exception) { note = "Open Settings, then Security, and add a fingerprint or face." } }
                        })
                    }
                    else -> {
                        FlBlock { Text("$bioStatus Your PIN will protect the app instead.", color = GfColors.Muted) }
                        FlPill("Next", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { step = 3 })
                    }
                }
                val n = note
                if (n != null) Text(n, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
            }
            3 -> {
                var timeout by remember { mutableIntStateOf(lock.timeoutMin) }
                var leave by remember { mutableStateOf(lock.lockOnLeave) }
                FlBlock {
                    Text("3. When should the app lock?", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Locks when nobody touches the screen for this long. You can change this later in Settings, then Security.", color = GfColors.Muted)
                }
                LockSettings.TIMEOUTS.sorted().forEach { m ->
                    FlRadioBlock("$m min", null, timeout == m) { timeout = m; lock.timeoutMin = m }
                }
                FlSwitchBlock("Lock when I leave the app", "Locks as soon as you switch to another app.", leave, icon = Icons.Filled.ExitToApp) { leave = it; lock.lockOnLeave = it }
                FlPill("Next", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { step = 4 })
            }
            else -> {
                FlBlock {
                    Text("4. Your child's phone", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Install Guardian Flow Kids on your child's phone. It will show your child's phone a checklist. Turn these ON there:", color = GfColors.Muted)
                }
                Tick("Usage access", "So the app knows which apps are used")
                Tick("Display over other apps", "So the lock screen can show")
                Tick("Notifications", "So messages from you appear")
                Tick("Location: Allow all the time, and GPS on", "So you can see where the phone is")
                Tick("Battery: Unrestricted", "So limits keep working")
                Tick("Device administrator", "Makes removing the app harder")
                Tick("Activity log (optional)", "A quiet text list of apps and screen titles, such as video names")
                Spacer(Modifier.height(4.dp))
                FlBlock { Text("Keep OFF on your child's phone: Battery saver for Guardian Flow, and anything that closes background apps. Do not remove Guardian Flow from Device admin apps.", color = GfColors.Muted) }
                FlBlock { Text("Please also turn on two-step login for your account later: Settings, then Security, then Two-step login.", color = GfColors.Muted) }
                FlPill("Finish setup", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { onDone() })
            }
        }
    }
}

@Composable
private fun Tick(title: String, sub: String) {
    FlBlock {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, null, tint = GfColors.Primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                if (sub.isNotBlank()) Text(sub, color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
