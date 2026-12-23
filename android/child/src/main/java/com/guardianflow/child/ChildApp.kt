package com.guardianflow.child

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.guardianflow.core.net.ApiResult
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
import java.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Stage { Welcome, Guide, Join, Waiting, Consent, Permissions, Home }

@Composable
fun ChildApp(
    deps: ChildDeps.Deps,
    adminReceiver: ComponentName,
    resumeTick: Int,
    requestNotifications: () -> Unit,
    requestLocation: () -> Unit,
    requestCallsAndSms: () -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = deps.prefs
    val repo = deps.repo
    val scope = rememberCoroutineScope()

    fun startStage(): Stage = when {
        !prefs.getBoolean("welcomed", false) -> Stage.Welcome
        !prefs.getBoolean("guide_seen", false) && !prefs.getBoolean("linked", false) && prefs.getString("pending_device", null) == null -> Stage.Guide
        prefs.getBoolean("linked", false) && deps.client.hasSession -> Stage.Home
        prefs.getString("pending_device", null) != null && deps.client.hasSession -> Stage.Waiting
        else -> Stage.Join
    }

    var stage by rememberSaveable { mutableStateOf(startStage()) }
    var preview by rememberSaveable { mutableStateOf(-1) }
    var notice by rememberSaveable { mutableStateOf(prefs.getString("notice", null)) }

    var askExit by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = true) {
        when {
            preview >= 0 -> preview = -1
            stage == Stage.Permissions && prefs.getBoolean("linked", false) -> stage = Stage.Home
            else -> askExit = true
        }
    }
    if (askExit) com.guardianflow.core.ui.ExitDialog(onCancel = { askExit = false })

    // Keep the 15-minute background check alive once the phone is linked (done once, not on every redraw).
    LaunchedEffect(stage) {
        if (prefs.getBoolean("linked", false)) PermissionWatcher.schedule(context)
    }
    // Self-update check: runs whether or not the phone is linked yet, since there is nothing else that
    // would ever offer this app an update (it is not on the Play Store).
    LaunchedEffect(Unit) { UpdateWorker.schedule(context) }

    // Sign-out/unlink can happen in the background; notice it when the app comes back.
    // Also report straight away once the phone has just been linked.
    LaunchedEffect(resumeTick, stage) {
        if (stage == Stage.Home) {
            val o = Sync.run(context)
            if (o == SyncOutcome.Unlinked) { notice = prefs.getString("notice", null); stage = Stage.Join }
        }
    }

    Box(Modifier.fillMaxSize().background(com.guardianflow.core.ui.GfBackground).statusBarsPadding()) {
        when (stage) {
            Stage.Welcome -> WelcomeScreen(onDone = {
                prefs.edit().putBoolean("welcomed", true).apply()
                stage = if (prefs.getBoolean("guide_seen", false)) Stage.Join else Stage.Guide
            })
            Stage.Guide -> SetupGuideScreen(onDone = { prefs.edit().putBoolean("guide_seen", true).apply(); stage = Stage.Join })
            Stage.Join -> JoinScreen(deps, notice, onRedeemed = { r ->
                prefs.edit().remove("notice").putString("pending_device", r.deviceId).putString("pending_pin", r.pin)
                    .putLong("pending_exp", r.expiresAtMs).putString("pending_child", r.childName).putString("pending_family", r.familyName).apply()
                notice = null
                stage = Stage.Waiting
            })
            Stage.Waiting -> WaitingScreen(
                deps,
                onApproved = { stage = Stage.Consent },
                onBack = { notice = prefs.getString("notice", null); stage = Stage.Join },
            )
            Stage.Consent -> ConsentScreen(
                deps,
                onLinked = { stage = Stage.Permissions },
                onBack = { stage = Stage.Join },
            )
            Stage.Permissions -> PermissionsScreen(
                adminReceiver = adminReceiver, resumeTick = resumeTick,
                requestNotifications = requestNotifications, requestLocation = requestLocation,
                requestCallsAndSms = requestCallsAndSms, onDone = { stage = Stage.Home },
            )
            Stage.Home -> HomeScreen(
                prefs = prefs, adminReceiver = adminReceiver, resumeTick = resumeTick,
                onFixPermissions = { stage = Stage.Permissions }, onPreview = { preview = it },
                onSyncNow = { scope.launch {
                    val o = Sync.run(context)
                    if (o == SyncOutcome.Unlinked) { notice = prefs.getString("notice", null); stage = Stage.Join }
                } },
            )
        }
        if (preview >= 0) LockPreview(preview) { preview = -1 }
    }
}

private fun clearPending(prefs: SharedPreferences) {
    prefs.edit().remove("pending_device").remove("pending_pin").remove("pending_exp").remove("pending_child").remove("pending_family").apply()
}

// ───────────────────────── Join ─────────────────────────

@Composable
private fun JoinScreen(deps: ChildDeps.Deps, notice: String?, onRedeemed: (Redeemed) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun submit(raw: String) {
        if (busy) return
        if (!PairingRules.isValidCode(raw)) {
            error = "That code does not look right. It has 10 letters and numbers. Please check and try again."
            return
        }
        busy = true; error = null
        scope.launch {
            val name = (Build.MODEL ?: "Android phone").take(60)
            when (val r = deps.repo.redeem(PairingRules.normalizeCode(raw), name, Build.MODEL ?: "", Build.VERSION.RELEASE ?: "", BuildConfig.VERSION_NAME)) {
                is ApiResult.Ok -> onRedeemed(r.value)
                is ApiResult.Err -> error = r.message
            }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        ScreenTitle("Connect to your parent", "Ask your parent to show you the picture (QR) or the short code on their phone.")
        if (!deps.repo.isConfigured) {
            GfCard(tint = GfColors.WarnSoft, borderColor = GfColors.WarnSoft) {
                Text("This app is not connected to a server yet. It was built without the family server address, so it cannot link. Ask the person who set it up to rebuild it.", color = GfColors.Ink)
            }
        }
        if (notice != null) GfCard(tint = GfColors.SoftBlue, borderColor = GfColors.SoftBlue) { Text(notice, color = GfColors.Navy) }
        GfCard {
            InfoRow(Icons.Filled.Phone, "Scan the picture", "The quickest way. Point the camera at your parent's screen.")
            Spacer(Modifier.height(14.dp))
            PrimaryButton(if (busy) "Please wait…" else "Scan QR picture", enabled = !busy && deps.repo.isConfigured, onClick = {
                // Some tablets (no rear camera, or the scanner's one-time download not finished yet) throw
                // straight away instead of failing through addOnFailureListener below — without this try/catch
                // that would crash the app instead of just falling back to the typed code.
                try {
                    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                    GmsBarcodeScanning.getClient(context, options).startScan()
                        .addOnSuccessListener { barcode ->
                            val found = PairingRules.codeFromScan(barcode.rawValue)
                            if (found != null) submit(found)
                            else error = "That picture is not a Guardian Flow Kids code. Ask your parent to show the one in the Guardian Flow Parents app."
                        }
                        .addOnFailureListener { error = "The scanner could not open. You can type the code below instead." }
                } catch (e: Exception) {
                    error = "This tablet can't open the scanner (it may have no camera, or need an internet connection the first time). Type the code below instead."
                }
            })
        }
        GfCard {
            InfoRow(Icons.Filled.Lock, "Or type the code", "10 letters and numbers. Spaces and dashes are fine.")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { c -> c.isLetterOrDigit() || c == '-' || c == ' ' }.take(14).uppercase() },
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                placeholder = { Text("ABCDE-12345") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp),
            )
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Use this code", onClick = { submit(code) }, enabled = code.isNotBlank() && !busy && deps.repo.isConfigured)
        }
        if (error != null) {
            GfCard(tint = GfColors.BadSoft, borderColor = GfColors.BadSoft) { Text(error!!, color = GfColors.Bad, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

// ───────────────────────── Waiting for parent ─────────────────────────

@Composable
private fun WaitingScreen(deps: ChildDeps.Deps, onApproved: () -> Unit, onBack: () -> Unit) {
    val prefs = deps.prefs
    val scope = rememberCoroutineScope()
    val pin = prefs.getString("pending_pin", "") ?: ""
    val exp = prefs.getLong("pending_exp", 0L)
    var left by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        var n = 0
        while (true) {
            left = ((exp - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
            if (n % 3 == 0) {
                when (val s = deps.repo.pendingState()) {
                    is ApiResult.Ok -> when (s.value) {
                        PendingState.Approved, PendingState.Active -> { onApproved(); return@LaunchedEffect }
                        PendingState.Missing -> {
                            clearPending(prefs); deps.client.signOutLocal()
                            prefs.edit().putString("notice", "That request ended. Ask your parent for a new code.").apply()
                            onBack(); return@LaunchedEffect
                        }
                        PendingState.Waiting -> {}
                    }
                    is ApiResult.Err -> {}
                }
            }
            if (left <= 0) {
                clearPending(prefs); deps.client.signOutLocal()
                prefs.edit().putString("notice", "That request timed out. Ask your parent for a new code.").apply()
                onBack(); return@LaunchedEffect
            }
            n += 1
            delay(1000)
        }
    }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        ScreenTitle("Tell your parent this number", "Your parent types it on their phone to check this is really you.")
        GfCard {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    pin.chunked(3).joinToString(" "), fontSize = 48.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace, color = GfColors.Navy, letterSpacing = 4.sp,
                )
                Spacer(Modifier.height(8.dp))
                StatusPill("Waiting for your parent · ${PairingRules.formatCountdown(left)}", Tone.Info)
            }
        }
        GfCard {
            Text("Do not share this number with anyone except your parent. Nothing is linked until you both agree.", color = GfColors.Ink)
        }
        GfTextButton("Cancel", onClick = {
            scope.launch {
                deps.repo.decline(); clearPending(prefs)
                prefs.edit().remove("notice").apply()
                onBack()
            }
        })
    }
}

// ───────────────────────── Consent ─────────────────────────

@Composable
private fun ConsentScreen(deps: ChildDeps.Deps, onLinked: () -> Unit, onBack: () -> Unit) {
    val prefs = deps.prefs
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val child = prefs.getString("pending_child", "") ?: ""
    val family = prefs.getString("pending_family", "") ?: ""

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        ScreenTitle("Your parent said yes", "Please read this, then choose.")
        GfCard {
            Text(
                "This phone will be linked to ${if (family.isNotBlank()) "the $family family" else "your family"}" +
                    (if (child.isNotBlank()) " as $child" else "") + ".",
                style = MaterialTheme.typography.titleMedium, color = GfColors.Navy,
            )
            Spacer(Modifier.height(12.dp))
            InfoRow(Icons.Filled.Home, "Your parent can see", "How long each app is used, the battery, and whether this app's switches are on.")
            Spacer(Modifier.height(12.dp))
            InfoRow(Icons.Filled.Lock, "Nobody can see", "Your messages, photos, passwords or what you type. This app does not ask for them.")
        }
        PrimaryButton(if (busy) "Linking…" else "Yes, link this phone", enabled = !busy, onClick = {
            busy = true; error = null
            scope.launch {
                when (val r = deps.repo.confirm()) {
                    is ApiResult.Ok -> {
                        val l = r.value
                        clearPending(prefs)
                        prefs.edit().putBoolean("linked", true).putString("device_id", l.deviceId).putString("child_id", l.childId)
                            .putString("family_id", l.familyId).putString("child_name", l.childName).putString("family_name", family)
                            .remove("notice").apply()
                        onLinked()
                    }
                    is ApiResult.Err -> error = r.message
                }
                busy = false
            }
        })
        SecondaryButton("No, cancel", enabled = !busy, onClick = {
            scope.launch { deps.repo.decline(); clearPending(prefs); prefs.edit().remove("notice").apply(); onBack() }
        })
        if (error != null) GfCard(tint = GfColors.BadSoft, borderColor = GfColors.BadSoft) { Text(error!!, color = GfColors.Bad) }
    }
}

// ───────────────────────── Home ─────────────────────────

private fun dailyText(v: SupervisedView?, names: List<String>): String {
    val lim = v?.dailyLimitMin ?: return "No daily limit is set."
    val week = v.weekly.mapIndexed { i, m -> names[i] + "  " + (if (m >= 1440) "No limit" else durText(m)) }.joinToString("\n")
    return "Today: " + durText(v.usedSeconds / 60) + " used of " + durText(lim) + ".\n\nThe week:\n" + week
}

private fun appsText(v: SupervisedView?): String {
    if (v == null) return "Loading…"
    val blocked = if (v.blockedNames.isEmpty()) "No apps are blocked." else "Blocked:\n" + v.blockedNames.joinToString("\n")
    val limited = if (v.limitedNames.isEmpty()) "" else "\n\nWith a daily limit:\n" + v.limitedNames.joinToString("\n")
    return blocked + limited
}

@Composable
private fun HomeScreen(
    prefs: SharedPreferences,
    adminReceiver: ComponentName,
    resumeTick: Int,
    onFixPermissions: () -> Unit,
    onPreview: (Int) -> Unit,
    onSyncNow: () -> Unit,
) {
    val context = LocalContext.current
    val deps = remember { ChildDeps.get(context) }
    val missing = remember(resumeTick) { PermissionChecks.missingRequired(context, adminReceiver) }
    val child = prefs.getString("child_name", "") ?: ""
    val family = prefs.getString("family_name", "") ?: ""
    var view by remember { mutableStateOf<SupervisedView?>(null) }
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(EnforcementService.isRunning(prefs)) }
    var appsScreen by remember { mutableStateOf(false) }
    var appRows by remember { mutableStateOf<List<AppUsageRow>?>(null) }
    val scope = rememberCoroutineScope()
    var sosConfirm by remember { mutableStateOf(false) }
    var sosSending by remember { mutableStateOf(false) }
    var sosStatus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(resumeTick) {
        EnforcementService.start(context)
        view = deps.repo.supervisedView(prefs.getString("child_id", "") ?: "", prefs.getString("device_id", "") ?: "", cachedFamilyZone(prefs))
    }
    LaunchedEffect(appsScreen) {
        if (appsScreen) appRows = deps.repo.appUsageRows(prefs.getString("child_id", "") ?: "", prefs.getString("device_id", "") ?: "", cachedFamilyZone(prefs))
    }
    LaunchedEffect(Unit) { while (true) { running = EnforcementService.isRunning(prefs); delay(3000) } }
    var detail by remember { mutableStateOf<String?>(null) }

    if (appsScreen) {
        AppUsageScreen((view?.usedSeconds ?: 0) / 60, appRows, onBack = { appsScreen = false })
        return
    }
    val lastSync = remember(resumeTick) { prefs.getLong("last_sync_ms", 0L) }
    val lastText = if (lastSync == 0L) "not yet"
    else Duration.ofMillis(System.currentTimeMillis() - lastSync).toMinutes().let { m -> if (m < 2) "just now" else if (m < 120) "$m min ago" else "${m / 60} h ago" }
    val v = view

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GfLogo(52.dp)
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Parental controls", style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                Text(
                    "Supervised" + (if (child.isNotBlank()) " as $child" else "") + (if (family.isNotBlank()) " · $family family" else ""),
                    style = MaterialTheme.typography.bodySmall, color = GfColors.Muted,
                )
            }
            Box {
                TextButton(onClick = { menu = true }) { Text("⋮", fontSize = 24.sp, color = GfColors.Navy) }
                androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("About supervision") }, onClick = { menu = false; dialog = "about" })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Privacy notice for children") }, onClick = { menu = false; dialog = "privacy" })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Refresh") }, onClick = { menu = false; onSyncNow() })
                }
            }
        }

        // The setup checklist is not shown once everything is on. It only comes back if something gets switched off.
        if (missing.isNotEmpty()) {
            GfCard(tint = GfColors.WarnSoft, borderColor = GfColors.WarnSoft) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Filled.Warning, Tone.Warn, 52.dp)
                    Spacer(Modifier.size(14.dp))
                    Column {
                        Text("Needs attention", style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                        Text("Parental controls cannot work until this is switched on: " + missing.joinToString { it.title }, style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
                    }
                }
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Switch on", onClick = onFixPermissions)
            }
        }

        Text("Supervision", style = MaterialTheme.typography.titleMedium, color = GfColors.Primary)
        GfCard {
            InfoRow(Icons.Filled.Phone, "Signed-in devices", "1 supervised")
            Spacer(Modifier.height(12.dp))
            InfoRow(
                Icons.Filled.Info, "Location sharing",
                when {
                    v == null -> "…"
                    !v.locationSharing -> "Off. Your parent has not turned it on."
                    PermissionChecks.isGranted(context, Perm.LOCATION, adminReceiver) -> "On. Your parent can see where this phone is."
                    else -> "On, but Location is switched off on this phone. Switch it on."
                },
            )
        }

        // Shown on every supervised phone, whether or not a parent has set anything else up - a panic button
        // should never depend on a setting being switched on first.
        GfCard(tint = GfColors.WarnSoft, borderColor = GfColors.WarnSoft) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Filled.Warning, Tone.Warn, 52.dp)
                Spacer(Modifier.size(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Need help right now?", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
                    Text("Sends an alert to your parent straight away, with your location if it's on.", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
                }
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton(if (sosSending) "Sending…" else "SOS - alert my parent", onClick = { if (!sosSending) sosConfirm = true })
            val st = sosStatus
            if (st != null) { Spacer(Modifier.height(8.dp)); Text(st, style = MaterialTheme.typography.bodySmall, color = GfColors.Ink) }
        }

        Text("Screen time today", style = MaterialTheme.typography.titleMedium, color = GfColors.Primary)
        GfCard {
            val usedMin = (v?.usedSeconds ?: 0) / 60
            Text(if (v == null) "…" else "${durText(usedMin)} used", style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy)
            val lim = v?.dailyLimitMin
            if (lim != null) {
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { (usedMin.toFloat() / lim.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
                    color = GfColors.Primary, trackColor = GfColors.SoftBlue,
                )
                Spacer(Modifier.height(4.dp))
                Text("of ${durText(lim)}", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            }
            Spacer(Modifier.height(6.dp))
            Text("Last report to your parent: $lastText", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
        }
        GfCard {
            Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { appsScreen = true }) {
                InfoRow(Icons.Filled.BarChart, "My apps today", "See which apps are blocked, time-limited or unlimited, and how much each was used")
            }
        }

        Text("Screen time controls", style = MaterialTheme.typography.titleMedium, color = GfColors.Primary)
        GfCard {
            Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { detail = "daily" }) { InfoRow(Icons.Filled.Settings, "Daily limit", v?.dailyLimitMin?.let { durText(it) } ?: "Off") }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { detail = "downtime" }) { InfoRow(Icons.Filled.Home, "Downtime", v?.downtime ?: "Off") }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { detail = "school" }) { InfoRow(Icons.Filled.Face, "School time", v?.school ?: "Off") }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { detail = "apps" }) { InfoRow(Icons.Filled.Lock, "Blocked apps", if (v == null) "…" else "${v.blockedApps} of ${v.totalApps} apps") }
            if ((v?.bonusLeftMin ?: 0) > 0) {
                Spacer(Modifier.height(12.dp))
                InfoRow(Icons.Filled.CheckCircle, "Bonus time", durText(v?.bonusLeftMin ?: 0) + " left. Limits are paused.", Tone.Good)
            }
            if (v?.locked == true) {
                Spacer(Modifier.height(12.dp))
                InfoRow(Icons.Filled.Warning, "Phone locked by your parent", "Your parent can unlock it in the Guardian Flow Parents app.", Tone.Warn)
            }
        }
        GfCard(
            tint = if (running) GfColors.GoodSoft else GfColors.WarnSoft,
            borderColor = if (running) GfColors.GoodSoft else GfColors.WarnSoft,
        ) {
            InfoRow(
                if (running) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                if (running) "Rules are on" else "Rules are not running right now",
                if (running) "This phone follows these rules while it is on, even with no internet."
                else "Open this app to switch them back on. Android may stop apps that run in the background.",
                if (running) Tone.Good else Tone.Warn,
            )
        }

        GfCard {
            InfoRow(Icons.Filled.CheckCircle, "What your parent can see", "How long each app is used, the battery, and whether this app is switched on.", Tone.Good)
            Spacer(Modifier.height(12.dp))
            InfoRow(Icons.Filled.Lock, "Not shared", "This app does not ask to read your messages, photos or passwords.")
        }
        Spacer(Modifier.height(8.dp))
    }

    val d = detail
    if (d != null) {
        val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val (title, body) = when (d) {
            "daily" -> "Daily limit" to dailyText(v, names)
            "downtime" -> "Downtime" to (v?.downtime?.let { "Apps are paused every night from $it. Calls still work." } ?: "Downtime is off.")
            "school" -> "School time" to (v?.school?.let { "Apps are paused on school days from $it. Calls still work." } ?: "School time is off.")
            else -> "Blocked and limited apps" to appsText(v)
        }
        AlertDialog(
            onDismissRequest = { detail = null }, title = { Text(title) }, text = { Text(body) },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("OK") } },
        )
    }
    if (dialog == "about") {
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("About supervision") },
            text = { Text("Your parent set up Guardian Flow to help you balance screen time. They can see how long apps are used and set rules like a daily limit. This app stays on this phone. To change or end supervision, talk to your parent.") },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("OK") } },
        )
    }
    if (dialog == "privacy") {
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Privacy notice for children") },
            text = { Text("Your parent can see: how long each app is used, this phone's battery, whether this app is switched on, where this phone is when location sharing is on (this screen tells you when it is on), and sometimes a live picture of what is on your screen, for a few minutes at a time. Your typed passwords always show as dots, even in a live picture, so nobody can see those. This app does not ask for your passwords. If this ever changes, this screen will tell you first.") },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("OK") } },
        )
    }
    if (sosConfirm) {
        AlertDialog(
            onDismissRequest = { if (!sosSending) sosConfirm = false },
            title = { Text("Send SOS?") },
            text = { Text("This tells your parent right away that you need help, and sends your location if it's switched on. Only use this if you really need it.") },
            confirmButton = {
                TextButton(onClick = {
                    sosConfirm = false; sosSending = true; sosStatus = null
                    scope.launch {
                        val loc = try {
                            val lm = context.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
                            listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER)
                                .mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: SecurityException) { null } catch (e: Exception) { null } }
                                .maxByOrNull { it.time }
                        } catch (e: Exception) { null }
                        val r = try { deps.repo.sendSos(loc?.latitude, loc?.longitude) } catch (e: Exception) { ApiResult.Err("network", "No internet right now. Try again, or call someone directly.") }
                        sosSending = false
                        sosStatus = when (r) {
                            is ApiResult.Ok -> if (loc != null) "Sent, with your location." else "Sent. Location wasn't available right now."
                            is ApiResult.Err -> r.message
                        }
                    }
                }) { Text("Send now") }
            },
            dismissButton = { TextButton(onClick = { sosConfirm = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── My apps today ─────────────────────────

/** A read-only look at today's rules, app by app. Nothing on this screen can change anything. */
@Composable
private fun AppUsageScreen(totalUsedMin: Int, rows: List<AppUsageRow>?, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(enabled = true) { onBack() }
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TextButton(onClick = onBack) { Text("‹ Back", color = GfColors.Navy) }
        Text("My apps today", style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
        Text(durText(totalUsedMin) + " used today, across every app.", color = GfColors.Muted)

        if (rows == null) {
            Text("Loading…", color = GfColors.Muted)
        } else if (rows.isEmpty()) {
            Text("No apps to show yet.", color = GfColors.Muted)
        } else {
            val blocked = rows.filter { it.blocked }
            val limited = rows.filter { !it.blocked && it.limitMin != null }
            val unlimited = rows.filter { !it.blocked && it.limitMin == null }

            if (blocked.isNotEmpty()) {
                Text("Blocked", style = MaterialTheme.typography.titleMedium, color = GfColors.Primary)
                GfCard {
                    blocked.forEachIndexed { i, r ->
                        if (i > 0) Spacer(Modifier.height(10.dp))
                        InfoRow(Icons.Filled.Lock, r.name, if (r.usedMin > 0) "Used ${durText(r.usedMin)} before it was blocked today" else "Not opened today", Tone.Bad)
                    }
                }
            }
            if (limited.isNotEmpty()) {
                Text("Time limit", style = MaterialTheme.typography.titleMedium, color = GfColors.Primary)
                GfCard {
                    limited.forEachIndexed { i, r ->
                        if (i > 0) Spacer(Modifier.height(16.dp))
                        val lim = (r.limitMin ?: 1).coerceAtLeast(1)
                        Text(r.name, style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
                        Spacer(Modifier.height(4.dp))
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { (r.usedMin.toFloat() / lim).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
                            color = if (r.usedMin >= lim) GfColors.Warn else GfColors.Primary, trackColor = GfColors.SoftBlue,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("${durText(r.usedMin)} of ${durText(r.limitMin ?: 0)}", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
                    }
                }
            }
            if (unlimited.isNotEmpty()) {
                Text("Unlimited", style = MaterialTheme.typography.titleMedium, color = GfColors.Primary)
                GfCard {
                    unlimited.forEachIndexed { i, r ->
                        if (i > 0) Spacer(Modifier.height(10.dp))
                        InfoRow(Icons.Filled.CheckCircle, r.name, if (r.usedMin > 0) "Used ${durText(r.usedMin)} today" else "Not opened today", Tone.Good)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

// ───────────────────────── Time-up preview ─────────────────────────

@Composable
private fun LockPreview(kind: Int, onClose: () -> Unit) {
    val (title, line) = when (kind) {
        0 -> "Time is up" to "You have used all of today's screen time"
        1 -> "Time for bed" to "Come back in the morning"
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
                "Your parent can change screen time any time in the Guardian Flow Parents app.",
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

