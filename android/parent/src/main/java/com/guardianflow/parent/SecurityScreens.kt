package com.guardianflow.parent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.security.PinRules
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.ui.GfLogo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ───────────────────────── the lock screen ─────────────────────────

@Composable
internal fun LockScreen(onSignOutToPassword: () -> Unit) {
    val ctx = LocalContext.current
    val lock = remember { LockSettings.get(ctx) }
    val bioReady = remember { lock.biometric && biometricStatus(ctx) == "ready" }
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var wait by remember { mutableIntStateOf(lock.waitSeconds()) }
    var showPin by remember { mutableStateOf(!bioReady && lock.hasPin) }
    var asked by remember { mutableStateOf(false) }

    // The phone keeps the screen closed to everyone while it is locked: Back only sends the app to the background.
    BackHandler(enabled = true) { ctx.findActivity()?.moveTaskToBack(true) }

    fun tryBiometric() {
        askBiometric(ctx, "Unlock Guardian Flow", onOk = { AppLock.unlock() }, onFail = { message = it })
    }
    LaunchedEffect(Unit) { if (bioReady && !asked) { asked = true; tryBiometric() } }
    LaunchedEffect(wait) { if (wait > 0) { delay(1000); wait = lock.waitSeconds() } }

    Column(
        Modifier.fillMaxSize().background(GfColors.Bg).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(30.dp))
        GfLogo(150.dp)
        Text("Guardian Flow is locked", style = MaterialTheme.typography.headlineMedium, color = GfColors.Ink, textAlign = TextAlign.Center)
        Text("Unlock to see your family's information.", color = GfColors.Muted, textAlign = TextAlign.Center)

        if (bioReady) FlPill("Use fingerprint or face", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { message = null; tryBiometric() })

        if (lock.hasPin) {
            if (!showPin) FlPill("Use my app PIN", modifier = Modifier.fillMaxWidth(), onClick = { showPin = true })
            else {
                OutlinedTextField(
                    value = pin, onValueChange = { pin = it.filter { c -> c.isDigit() }.take(PinRules.MAX_LENGTH) }, singleLine = true,
                    label = { Text("App PIN") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
                )
                FlPill(if (wait > 0) "Wait ${wait}s" else "Unlock", modifier = Modifier.fillMaxWidth(), filled = wait == 0, onClick = {
                    if (wait > 0 || pin.isEmpty()) return@FlPill
                    when (val r = lock.checkPin(pin)) {
                        PinCheck.Ok -> AppLock.unlock()
                        is PinCheck.Wrong -> { message = "That PIN is not right. ${r.triesBeforeWait} tries left before a short wait."; pin = "" }
                        is PinCheck.Wait -> { wait = r.seconds; message = "Too many wrong tries. Please wait."; pin = "" }
                        PinCheck.NoPin -> message = "No PIN is set."
                    }
                })
            }
        }

        val m = message
        if (m != null) Text(m, color = GfColors.Warn, textAlign = TextAlign.Center)

        Spacer(Modifier.height(8.dp))
        Text(
            if (!bioReady && !lock.hasPin) "No fingerprint or PIN is set up, so use your account password."
            else "Forgot your PIN or cannot use the fingerprint?",
            color = GfColors.Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
        )
        FlPill("Sign out and use my password", modifier = Modifier.fillMaxWidth(), onClick = onSignOutToPassword)
    }
}

// ───────────────────────── security settings ─────────────────────────

@Composable
internal fun SecurityScreen(repo: ParentRepo, familyId: String?, onSignedOut: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val lock = remember { LockSettings.get(ctx) }
    var tick by remember { mutableIntStateOf(0) }
    var sessions by remember { mutableStateOf(false) }
    var timeoutSheet by remember { mutableStateOf(false) }
    var pinDialog by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var twoStep by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf(false) }
    var changePass by remember { mutableStateOf(false) }
    BackHandler(enabled = sessions || twoStep || recovery) { sessions = false; twoStep = false; recovery = false }

    if (sessions) {
        SessionsScreen(repo, onSignedOut) { sessions = false }
        return
    }
    if (twoStep) {
        TwoStepScreen(repo) { twoStep = false }
        return
    }
    if (recovery && familyId != null) {
        RecoveryCodeScreen(repo, familyId) { recovery = false }
        return
    }

    val timeout = remember(tick) { lock.timeoutMin }
    val leave = remember(tick) { lock.lockOnLeave }
    val bio = remember(tick) { lock.biometric }
    val hasPin = remember(tick) { lock.hasPin }
    val bioStatus = remember(tick) { biometricStatus(ctx) }

    FlScreen("Security", onBack) {
        FlItem("Automatic lock", "Locks when nobody touches the screen for this long", icon = Icons.Filled.Timer, value = "$timeout min", onClick = { timeoutSheet = true })
        FlSwitchBlock("Lock when I leave the app", "Locks as soon as you switch to another app. The screen turning off always locks.", leave, icon = Icons.Filled.ExitToApp) {
            lock.lockOnLeave = it; tick += 1
        }
        FlSwitchBlock(
            "Fingerprint or face unlock",
            if (bioStatus == "ready") "Your phone checks it. Guardian Flow never sees or stores it." else bioStatus,
            bio, icon = Icons.Filled.Fingerprint,
        ) { on ->
            if (!on) { lock.biometric = false; tick += 1; note = null }
            else if (bioStatus != "ready") note = bioStatus
            else askBiometric(ctx, "Turn on fingerprint or face unlock", onOk = { lock.biometric = true; tick += 1; note = null }, onFail = { note = it })
        }
        FlItem("App PIN", if (hasPin) "On. Tap to change or remove it." else "Not set. A PIN is a backup if the fingerprint fails.", icon = Icons.Filled.Pin, onClick = { pinDialog = if (hasPin) "change" else "set" })
        FlItem("Two-step login", "A 6-digit code from an authenticator app when you sign in", icon = Icons.Filled.Security, onClick = { twoStep = true })
        if (familyId != null) {
            FlItem(
                "Phone unlock backup code",
                "If you're ever locked out of your account, use this to unlock your child's phone directly",
                icon = Icons.Filled.VpnKey, onClick = { recovery = true },
            )
        }
        FlItem("Change password", "Choose a new password. Other phones are signed out.", icon = Icons.Filled.Lock, onClick = { changePass = true })
        FlItem("Active sessions", "See where you are signed in and sign out other phones", icon = Icons.Filled.Devices, onClick = { sessions = true })
        val n = note
        if (n != null) Text(n, color = GfColors.Warn, modifier = Modifier.padding(6.dp))
        Spacer(Modifier.height(8.dp))
        Text(
            "Your account password is always the last way in: use \"Sign out and use my password\" on the lock screen.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 6.dp),
        )
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().background(GfColors.WarnSoft, androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).padding(14.dp)) {
            Text(
                "Not built yet: recovery codes for two-step login, security alerts by email, passkeys for the website, and asking for your password again before big changes. Do not rely on them.",
                color = GfColors.Warn, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (changePass) ChangePasswordDialog(repo) { changePass = false }
    if (timeoutSheet) {
        var pick by remember { mutableIntStateOf(timeout) }
        FlSheet("Automatic lock", "Choose how long the app can sit untouched before it locks.", onCancel = { timeoutSheet = false }, onDone = {
            lock.timeoutMin = pick; tick += 1; timeoutSheet = false
        }) {
            LockSettings.TIMEOUTS.forEach { m -> FlRadioBlock("$m minute" + (if (m == 1) "" else "s"), if (m == 5) "Recommended" else null, pick == m) { pick = m } }
        }
    }

    val pd = pinDialog
    if (pd != null) {
        var current by remember(pd) { mutableStateOf("") }
        var a by remember(pd) { mutableStateOf("") }
        var b by remember(pd) { mutableStateOf("") }
        var err by remember(pd) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { pinDialog = null },
            title = { Text(if (pd == "set") "Set an app PIN" else "App PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pd != "set") PinField(current, "Current PIN") { current = it }
                    PinField(a, if (pd == "set") "New PIN (4 to 8 digits)" else "New PIN (leave empty to remove)") { a = it }
                    if (a.isNotEmpty()) PinField(b, "Type the new PIN again") { b = it }
                    val e = err
                    if (e != null) Text(e, color = GfColors.Bad)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pd != "set") {
                        when (val r = lock.checkPin(current)) {
                            PinCheck.Ok -> {}
                            is PinCheck.Wait -> { err = "Too many wrong tries. Wait ${r.seconds}s."; return@TextButton }
                            else -> { err = "The current PIN is not right."; return@TextButton }
                        }
                    }
                    if (a.isEmpty() && pd != "set") { lock.clearPin(); tick += 1; pinDialog = null; return@TextButton }
                    when {
                        !PinRules.isValid(a) -> err = "Use 4 to 8 digits."
                        PinRules.isWeak(a) -> err = "That PIN is too easy to guess. Avoid 1234 or 0000."
                        a != b -> err = "The two PINs do not match."
                        else -> { lock.setPin(a); tick += 1; pinDialog = null }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { pinDialog = null }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── active sessions ─────────────────────────

@Composable
private fun SessionsScreen(repo: ParentRepo, onSignedOut: () -> Unit, onBack: () -> Unit) {
    var list by remember { mutableStateOf<List<SessionRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirmAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) {
        when (val r = repo.sessions()) { is ApiResult.Ok -> { list = r.value; error = null }; is ApiResult.Err -> error = r.message }
    }
    FlScreen("Active sessions", onBack) {
        val e = error
        if (e != null) Text(e, color = GfColors.Bad)
        if (list == null && e == null) Text("Loading…", color = GfColors.Muted)
        list?.forEach { s ->
            FlBlock {
                Text(if (s.current) "This phone" else s.device, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Last active ${agoText(s.updated)} · signed in ${agoText(s.created)}" + (if (s.ip != null) " · ${s.ip}" else ""),
                    color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium,
                )
                if (!s.current) {
                    Spacer(Modifier.height(10.dp))
                    FlPill("Sign out this session", modifier = Modifier.fillMaxWidth(), danger = true, onClick = {
                        scope.launch { val r = repo.revokeSession(s.id); error = (r as? ApiResult.Err)?.message; reload += 1 }
                    })
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        FlPill("Sign out everywhere", modifier = Modifier.fillMaxWidth(), danger = true, onClick = { confirmAll = true })
        Text(
            "A phone you sign out can still show information for a short while (usually up to an hour) until its temporary login pass runs out. It cannot get a new pass.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(6.dp),
        )
    }
    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("Sign out everywhere?") },
            text = { Text("Every phone, including this one, will be signed out. You will need your password to sign in again.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmAll = false
                    scope.launch {
                        val r = repo.client.signOut("global")
                        if (r is ApiResult.Err) error = r.message else onSignedOut()
                    }
                }) { Text("Sign out everywhere", color = GfColors.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun PinField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.filter { c -> c.isDigit() }.take(PinRules.MAX_LENGTH)) }, singleLine = true, label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
}
