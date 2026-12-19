package com.guardianflow.parent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import com.guardianflow.core.net.MfaEnrollment
import com.guardianflow.core.net.MfaFactor
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.ui.GfLogo
import kotlinx.coroutines.launch

/** Finds the person's verified authenticator-app factor, or null when two-step login is off. */
internal suspend fun ParentRepo.verifiedFactor(): ApiResult<MfaFactor?> =
    when (val r = client.mfaFactors()) {
        is ApiResult.Ok -> ApiResult.Ok(r.value.firstOrNull { it.type == "totp" && it.status == "verified" })
        is ApiResult.Err -> r
    }

// ───────────────────────── forgot password ─────────────────────────

@Composable
internal fun ForgotPasswordScreen(repo: ParentRepo, startEmail: String, onSignedIn: () -> Unit, onBack: () -> Unit) {
    var email by remember { mutableStateOf(startEmail) }
    var sent by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var pass1 by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var good by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler(enabled = true) { onBack() }

    Column(
        Modifier.fillMaxSize().background(GfColors.Bg).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GfLogo(120.dp)
        Text("Forgot your password?", style = MaterialTheme.typography.headlineMedium, color = GfColors.Ink, textAlign = TextAlign.Center)
        if (!sent) {
            Text("Type your email. We will send a 6-digit code to it.", color = GfColors.Muted, textAlign = TextAlign.Center)
            OutlinedTextField(
                value = email, onValueChange = { email = it.take(120) }, singleLine = true, label = { Text("Email") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
            )
            FlPill(if (busy) "Please wait…" else "Send me a code", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                if (busy || !email.contains("@")) return@FlPill
                busy = true; message = null
                scope.launch {
                    when (val r = repo.client.recoverPassword(email)) {
                        is ApiResult.Ok -> { sent = true; good = true; message = "If ${email.trim()} has an account, a code is on its way. It can take a minute." }
                        is ApiResult.Err -> { good = false; message = r.message }
                    }
                    busy = false
                }
            })
        } else {
            Text("Type the 6-digit code from the email and choose a new password.", color = GfColors.Muted, textAlign = TextAlign.Center)
            OutlinedTextField(
                value = code, onValueChange = { code = it.filter { c -> c.isDigit() }.take(8) }, singleLine = true, label = { Text("Code from the email") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pass1, onValueChange = { pass1 = it.take(72) }, singleLine = true, label = { Text("New password (8 or more)") },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pass2, onValueChange = { pass2 = it.take(72) }, singleLine = true, label = { Text("New password again") },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
            )
            FlPill(if (busy) "Please wait…" else "Set new password", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                if (busy) return@FlPill
                when {
                    code.length < 6 -> { good = false; message = "Type the code from the email." }
                    pass1.length < 8 -> { good = false; message = "Use at least 8 characters." }
                    pass1 != pass2 -> { good = false; message = "The two passwords do not match." }
                    else -> {
                        busy = true; message = null
                        scope.launch {
                            val v = repo.client.verifyRecoveryCode(email, code)
                            if (v is ApiResult.Err) { good = false; message = v.message; busy = false; return@launch }
                            val u = repo.client.updatePassword(pass1)
                            if (u is ApiResult.Err) { good = false; message = u.message; repo.client.signOut("local"); busy = false; return@launch }
                            // A password was reset, so any other phone that was signed in is signed out.
                            repo.client.signOut("others")
                            busy = false
                            onSignedIn()
                        }
                    }
                }
            })
            TextButton(onClick = { sent = false; code = ""; message = null }) { Text("Send a new code", color = GfColors.Primary) }
        }
        val m = message
        if (m != null) Text(m, color = if (good) GfColors.Good else GfColors.Bad, textAlign = TextAlign.Center)
        TextButton(onClick = onBack) { Text("Back to sign in", color = GfColors.Primary) }
    }
}

// ───────────────────────── two-step code at sign-in ─────────────────────────

@Composable
internal fun MfaChallengeScreen(repo: ParentRepo, factor: MfaFactor, onDone: () -> Unit, onCancel: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler(enabled = true) { onCancel() }
    Column(
        Modifier.fillMaxSize().background(GfColors.Bg).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(20.dp))
        GfLogo(120.dp)
        Text("Two-step check", style = MaterialTheme.typography.headlineMedium, color = GfColors.Ink)
        Text("Open your authenticator app and type the 6-digit code for Guardian Flow.", color = GfColors.Muted, textAlign = TextAlign.Center)
        OutlinedTextField(
            value = code, onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) }, singleLine = true, label = { Text("6-digit code") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
        )
        FlPill(if (busy) "Please wait…" else "Continue", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
            if (busy || code.length != 6) return@FlPill
            busy = true; error = null
            scope.launch {
                when (val r = repo.client.mfaVerify(factor.id, code)) {
                    is ApiResult.Ok -> onDone()
                    is ApiResult.Err -> { error = r.message; code = "" }
                }
                busy = false
            }
        })
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, textAlign = TextAlign.Center)
        TextButton(onClick = onCancel) { Text("Cancel and sign out", color = GfColors.Primary) }
    }
}

// ───────────────────────── two-step settings ─────────────────────────

@Composable
internal fun TwoStepScreen(repo: ParentRepo, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var factor by remember { mutableStateOf<MfaFactor?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var warn by remember { mutableStateOf(false) }
    var enrollment by remember { mutableStateOf<MfaEnrollment?>(null) }
    var code by remember { mutableStateOf("") }
    var turnOff by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) {
        when (val r = repo.verifiedFactor()) { is ApiResult.Ok -> { factor = r.value; error = null }; is ApiResult.Err -> error = r.message }
        loaded = true
    }
    FlScreen("Two-step login", onBack) {
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
        if (!loaded) Text("Loading…", color = GfColors.Muted)
        val en = enrollment
        if (loaded && en != null) {
            FlBlock {
                Text("Step 1. Add Guardian Flow to your authenticator app", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text("Open an authenticator app (like Google Authenticator), choose \"Enter a setup key\", and type this key:", color = GfColors.Muted)
                Spacer(Modifier.height(8.dp))
                Text(en.secret.chunked(4).joinToString(" "), color = GfColors.Ink, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                FlPill("Copy the key", modifier = Modifier.fillMaxWidth(), light = true, onClick = {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Guardian Flow key", en.secret))
                })
                Spacer(Modifier.height(8.dp))
                FlPill("Open in my authenticator app", modifier = Modifier.fillMaxWidth(), light = true, onClick = {
                    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(en.uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    catch (ex: Exception) { error = "No authenticator app was found. Install one, or type the key by hand." }
                })
            }
            FlBlock {
                Text("Step 2. Type the 6-digit code it shows", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = code, onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) }, singleLine = true, label = { Text("6-digit code") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                FlPill(if (busy) "Please wait…" else "Turn on two-step login", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                    if (busy || code.length != 6) return@FlPill
                    busy = true; error = null
                    scope.launch {
                        when (val r = repo.client.mfaVerify(en.factorId, code)) {
                            is ApiResult.Ok -> { enrollment = null; code = ""; reload += 1 }
                            is ApiResult.Err -> { error = r.message; code = "" }
                        }
                        busy = false
                    }
                })
            }
            FlPill("Cancel", modifier = Modifier.fillMaxWidth(), light = true, onClick = { enrollment = null; code = "" })
        } else if (loaded) {
            if (factor == null) {
                FlBlock {
                    Text("Off", color = GfColors.Warn, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Two-step login asks for a 6-digit code from an app on your phone every time you sign in. It protects your family if someone learns your password.", color = GfColors.Muted)
                }
                FlPill("Turn on", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { warn = true })
            } else {
                FlBlock {
                    Text("On", color = GfColors.Good, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("You need a code from your authenticator app each time you sign in on a new phone or after signing out.", color = GfColors.Muted)
                }
                FlPill("Turn off", modifier = Modifier.fillMaxWidth(), danger = true, onClick = { turnOff = true; code = "" })
            }
        }
    }

    if (warn) {
        AlertDialog(
            onDismissRequest = { warn = false },
            title = { Text("Before you turn this on") },
            text = { Text("If you lose the phone with your authenticator app, you will not be able to sign in. There are no recovery codes yet. Keep the setup key somewhere safe, such as written on paper. Do you want to continue?") },
            confirmButton = {
                TextButton(onClick = {
                    warn = false; error = null
                    scope.launch {
                        // Remove any half-finished setup from before, then start a fresh one with its own name.
                        (repo.client.mfaFactors() as? ApiResult.Ok)?.value?.filter { it.status != "verified" }?.forEach { repo.client.mfaUnenroll(it.id) }
                        when (val r = repo.client.mfaEnroll("Guardian Flow " + System.currentTimeMillis() / 1000L)) {
                            is ApiResult.Ok -> enrollment = r.value
                            is ApiResult.Err -> error = r.message
                        }
                    }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { warn = false }) { Text("Cancel") } },
        )
    }
    val f = factor
    if (turnOff && f != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) turnOff = false },
            title = { Text("Turn off two-step login?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Type the current 6-digit code to confirm it is you.")
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) }, singleLine = true, label = { Text("6-digit code") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && code.length == 6, onClick = {
                    busy = true; error = null
                    scope.launch {
                        val v = repo.client.mfaVerify(f.id, code)
                        if (v is ApiResult.Err) { error = v.message; busy = false; turnOff = false; return@launch }
                        val d = repo.client.mfaUnenroll(f.id)
                        if (d is ApiResult.Err) error = d.message else reload += 1
                        busy = false; turnOff = false; code = ""
                    }
                }) { Text("Turn off", color = GfColors.Bad) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { turnOff = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── phone unlock backup code ─────────────────────────

/**
 * A second, independent authenticator-app code, kept only for the day you can't sign in to this app at
 * all (forgot your password, lost access to your email). Enter it on the child's own phone, on the lock
 * screen, under "Parent access" — it both unlocks the phone right away and lifts today's time limit.
 * It changes every 15 minutes and your child never sees it or any part of how it's made.
 */
@Composable
internal fun RecoveryCodeScreen(repo: ParentRepo, familyId: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var status by remember { mutableStateOf<RecoveryStatus?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var warn by remember { mutableStateOf(false) }
    var enrollment by remember { mutableStateOf<RecoveryEnrollment?>(null) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) {
        when (val r = repo.recoveryStatus(familyId)) { is ApiResult.Ok -> { status = r.value; error = null }; is ApiResult.Err -> error = r.message }
        loaded = true
    }
    FlScreen("Phone unlock backup code", onBack) {
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
        if (!loaded) Text("Loading…", color = GfColors.Muted)
        val en = enrollment
        if (loaded && en != null) {
            if (done) {
                FlBlock {
                    Text("You're set", color = GfColors.Good, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("If you're ever locked out, open this authenticator app and type the code it shows on your child's lock screen, under \"Parent access\".", color = GfColors.Muted)
                }
                FlPill("Done", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { enrollment = null; code = ""; done = false; reload += 1 })
            } else {
                FlBlock {
                    Text("Step 1. Add this to your authenticator app", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Use a different entry than Two-step login — open an authenticator app, choose \"Enter a setup key\", and type this key:", color = GfColors.Muted)
                    Spacer(Modifier.height(8.dp))
                    Text(en.secret.chunked(4).joinToString(" "), color = GfColors.Ink, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(10.dp))
                    FlPill("Copy the key", modifier = Modifier.fillMaxWidth(), light = true, onClick = {
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Guardian Flow unlock key", en.secret))
                    })
                    Spacer(Modifier.height(8.dp))
                    FlPill("Open in my authenticator app", modifier = Modifier.fillMaxWidth(), light = true, onClick = {
                        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(en.otpauthUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        catch (ex: Exception) { error = "No authenticator app was found. Install one, or type the key by hand." }
                    })
                }
                FlBlock {
                    Text("Step 2. Type the code it shows, to make sure it worked", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) }, singleLine = true, label = { Text("6-digit code") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    FlPill(if (busy) "Please wait…" else "Confirm", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                        if (busy || code.length != 6) return@FlPill
                        busy = true; error = null
                        scope.launch {
                            when (val r = repo.recoveryConfirm(familyId, code)) {
                                is ApiResult.Ok -> if (r.value) { done = true; code = "" } else { error = "That's not the current code. Check the app and try again."; code = "" }
                                is ApiResult.Err -> { error = r.message; code = "" }
                            }
                            busy = false
                        }
                    })
                }
                FlPill("Cancel", modifier = Modifier.fillMaxWidth(), light = true, onClick = { enrollment = null; code = "" })
            }
        } else if (loaded) {
            val st = status
            if (st == null || !st.enrolled) {
                FlBlock {
                    Text("Not set up", color = GfColors.Warn, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Set this up once, and you can always get back in and unlock your child's phone directly from it \u2014 even if you've forgotten your Guardian Flow password. You'll need your own authenticator app (the same kind used for Two-step login).", color = GfColors.Muted)
                }
                FlPill("Set up", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { warn = true })
            } else {
                FlBlock {
                    Text("Set up", color = GfColors.Good, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Open your authenticator app for the code, and type it on your child's lock screen under \"Parent access\" if you're ever locked out. It changes every 15 minutes.", color = GfColors.Muted)
                }
                FlPill("Replace with a new code", modifier = Modifier.fillMaxWidth(), light = true, onClick = { warn = true })
            }
        }
    }

    if (warn) {
        AlertDialog(
            onDismissRequest = { warn = false },
            title = { Text("Before you continue") },
            text = { Text("Setting this up (or replacing it) makes any older unlock code for this family stop working right away. Keep the new setup key somewhere safe \u2014 if you lose the authenticator app too, this backup way in stops working until you set it up again. Continue?") },
            confirmButton = {
                TextButton(onClick = {
                    warn = false; error = null
                    scope.launch {
                        when (val r = repo.recoveryEnroll(familyId)) {
                            is ApiResult.Ok -> enrollment = r.value
                            is ApiResult.Err -> error = r.message
                        }
                    }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { warn = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── change password ─────────────────────────

@Composable
internal fun ChangePasswordDialog(repo: ParentRepo, onClose: () -> Unit) {
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Change password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!done) {
                    OutlinedTextField(value = p1, onValueChange = { p1 = it.take(72) }, singleLine = true, label = { Text("New password (8 or more)") },
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    OutlinedTextField(value = p2, onValueChange = { p2 = it.take(72) }, singleLine = true, label = { Text("New password again") },
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                }
                val m = msg
                if (m != null) Text(m, color = if (done) GfColors.Good else GfColors.Bad)
            }
        },
        confirmButton = {
            if (done) TextButton(onClick = onClose) { Text("OK") }
            else TextButton(enabled = !busy, onClick = {
                when {
                    p1.length < 8 -> msg = "Use at least 8 characters."
                    p1 != p2 -> msg = "The two passwords do not match."
                    else -> {
                        busy = true; msg = null
                        scope.launch {
                            when (val r = repo.client.updatePassword(p1)) {
                                is ApiResult.Ok -> { repo.client.signOut("others"); done = true; msg = "Password changed. Other phones were signed out." }
                                is ApiResult.Err -> msg = r.message
                            }
                            busy = false
                        }
                    }
                }
            }) { Text("Save") }
        },
        dismissButton = { if (!done) TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") } },
    )
}
