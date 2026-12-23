package com.guardianflow.parent

import android.content.SharedPreferences
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.net.SignUpOutcome
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.ui.GfCard
import com.guardianflow.core.ui.GfLogo
import com.guardianflow.core.ui.GfTextButton
import com.guardianflow.core.ui.IconBadge
import com.guardianflow.core.ui.PrimaryButton
import com.guardianflow.core.ui.ScreenTitle
import com.guardianflow.core.ui.SecondaryButton
import com.guardianflow.core.ui.StepDots
import com.guardianflow.core.ui.Tone
import com.guardianflow.core.security.PinRules
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal sealed class Screen {
    object Boot : Screen()
    object Welcome : Screen()
    object NotConnected : Screen()
    object Auth : Screen()
    object FamilySetup : Screen()
    object Setup : Screen()
    object ControlsChecklist : Screen()
    object Home : Screen()
    data class AddPhone(val child: ChildRow?) : Screen()
    data class Approve(val device: DeviceRow, val childName: String) : Screen()
    data class Detail(val childId: String) : Screen()
}

/** Everything the screens show, loaded from the database. Nothing here is made up. */
internal class AppData {
    var me by mutableStateOf<Me?>(null)
    var children by mutableStateOf<List<ChildRow>>(emptyList())
    var devices by mutableStateOf<List<DeviceRow>>(emptyList())
    var notices by mutableStateOf<List<Notice>>(emptyList())
    var loaded by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var tick by mutableIntStateOf(0)

    /** Returns false if the session has ended and the person must sign in again. */
    suspend fun refresh(repo: ParentRepo): Boolean {
        val c = repo.children()
        val d = repo.devices()
        val n = repo.notices()
        if ((c is ApiResult.Err && c.code == "session_ended") || (d is ApiResult.Err && d.code == "session_ended")) return false
        if (c is ApiResult.Ok) children = c.value
        if (d is ApiResult.Ok) devices = d.value
        if (n is ApiResult.Ok) notices = n.value
        error = (c as? ApiResult.Err)?.message ?: (d as? ApiResult.Err)?.message
        loaded = true
        tick += 1
        return true
    }
}

@Composable
fun ParentApp(prefs: SharedPreferences, repo: ParentRepo, serverHost: String) {
    var screen by remember { mutableStateOf<Screen>(Screen.Boot) }
    val data = remember { AppData() }
    val scope = rememberCoroutineScope()
    var homeTab by remember { mutableIntStateOf(0) }
    var askExit by remember { mutableStateOf(false) }

    // Back button: go to the screen before; on the main screen ask before closing the app.
    androidx.activity.compose.BackHandler(enabled = true) {
        when (screen) {
            is Screen.AddPhone, is Screen.Approve, is Screen.Detail -> { scope.launch { data.refresh(repo) }; screen = Screen.Home }
            Screen.ControlsChecklist -> { prefs.edit().putBoolean("checklist_seen_${data.me?.familyId}", true).apply(); screen = Screen.Home }
            Screen.Home -> if (homeTab != 0) homeTab = 0 else askExit = true
            else -> askExit = true
        }
    }
    if (askExit) com.guardianflow.core.ui.ExitDialog(onCancel = { askExit = false })

    // ───── screen lock: only touches reset the timer; background loading cannot keep the app open ─────
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val lockSettings = remember { LockSettings.get(ctx) }
    val protectedScreen = screen is Screen.Home || screen is Screen.AddPhone || screen is Screen.Approve || screen is Screen.Detail || screen is Screen.ControlsChecklist
    LaunchedEffect(Unit) {
        if (!AppLock.started) { AppLock.started = true; if (repo.client.hasSession) AppLock.locked = true }
        while (true) {
            delay(1000)
            if (repo.client.hasSession && !AppLock.locked && PinRules.idleExpired(AppLock.idleMs(), lockSettings.timeoutMin)) AppLock.locked = true
        }
    }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (!repo.client.hasSession) return@LifecycleEventObserver
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START && PinRules.idleExpired(AppLock.idleMs(), lockSettings.timeoutMin)) AppLock.locked = true
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP && lockSettings.lockOnLeave) AppLock.locked = true
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: android.content.Intent?) { if (repo.client.hasSession) AppLock.locked = true }
        }
        ctx.registerReceiver(receiver, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF))
        onDispose { ctx.unregisterReceiver(receiver) }
    }

    suspend fun route() {
        screen = when {
            !prefs.getBoolean("welcomed", false) -> Screen.Welcome
            !repo.client.isConfigured -> Screen.NotConnected
            !repo.client.hasSession -> Screen.Auth
            parentSetupNeeded(ctx, prefs) -> Screen.Setup
            else -> {
                when (val m = repo.me()) {
                    is ApiResult.Ok -> {
                        data.me = m.value
                        val familyId = m.value.familyId
                        if (familyId == null) Screen.FamilySetup
                        else {
                            (repo.familyTimezone(familyId) as? ApiResult.Ok)?.let { FamilyZone.set(it.value) }
                            data.refresh(repo)
                            // Every fresh sign-in (first open, or after a sign-out), show what still needs turning
                            // on or off for this family - once per sign-in, not every time Home is reached.
                            if (data.children.isNotEmpty() && !prefs.getBoolean("checklist_seen_$familyId", false)) Screen.ControlsChecklist
                            else Screen.Home
                        }
                    }
                    is ApiResult.Err -> if (m.code == "session_ended" || m.httpStatus == 401) { repo.client.signOutLocal(); Screen.Auth } else Screen.Boot
                }
            }
        }
    }
    LaunchedEffect(Unit) { route() }

    /** So the controls checklist comes back next time anyone signs in to this phone - not just the first ever time. */
    fun forgetChecklistSeen() {
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("checklist_seen_") }.forEach { e.remove(it) }
        e.apply()
    }

    Column(Modifier.fillMaxSize().background(com.guardianflow.core.ui.GfBackground)) {
      if (AppLock.locked && protectedScreen) {
        LockScreen(onSignOutToPassword = {
            scope.launch { repo.client.signOut("local"); data.me = null; data.loaded = false; homeTab = 0; AppLock.locked = false; forgetChecklistSeen(); screen = Screen.Auth }
        })
      } else {
        Box(Modifier.weight(1f)) {
            when (val s = screen) {
                Screen.Boot -> BootScreen(onRetry = { scope.launch { route() } })
                Screen.Welcome -> WelcomeScreen { prefs.edit().putBoolean("welcomed", true).apply(); scope.launch { route() } }
                Screen.NotConnected -> NotConnectedScreen()
                Screen.Auth -> AuthScreen(repo) { scope.launch { route() } }
                Screen.Setup -> SetupWizard(onDone = { prefs.edit().putBoolean("parent_setup_done", true).apply(); scope.launch { route() } })
                Screen.FamilySetup -> FamilySetupScreen(repo, onDone = { scope.launch { route() } })
                Screen.Home -> HomeScreen(
                    data = data, repo = repo, serverHost = serverHost,
                    tabIndex = homeTab, onTabIndex = { homeTab = it },
                    onAddChild = { screen = Screen.AddPhone(null) },
                    onAddPhone = { screen = Screen.AddPhone(it) },
                    onApprove = { d, n -> screen = Screen.Approve(d, n) },
                    onOpen = { screen = Screen.Detail(it) },
                    onSignedOut = { scope.launch { repo.client.signOut("local"); data.me = null; data.loaded = false; homeTab = 0; AppLock.locked = false; forgetChecklistSeen(); screen = Screen.Auth } },
                )
                Screen.ControlsChecklist -> ControlsChecklistScreen(
                    child = data.children.first(), repo = repo,
                    onDone = { prefs.edit().putBoolean("checklist_seen_${data.me?.familyId}", true).apply(); screen = Screen.Home },
                )
                is Screen.AddPhone -> AddPhoneScreen(
                    data = data, repo = repo, existing = s.child,
                    onBack = { scope.launch { data.refresh(repo) }; screen = Screen.Home },
                    onDeviceWaiting = { d, n -> screen = Screen.Approve(d, n) },
                )
                is Screen.Approve -> ApproveScreen(
                    repo = repo, device = s.device, childName = s.childName,
                    onDone = { scope.launch { data.refresh(repo) }; screen = Screen.Home },
                )
                is Screen.Detail -> {
                    val child = data.children.firstOrNull { it.id == s.childId }
                    if (child == null) LaunchedEffect(Unit) { screen = Screen.Home }
                    else DetailScreen(child, data, repo, onBack = { screen = Screen.Home })
                }
            }
        }
      }
    }
}

// ───────────────────────── small screens ─────────────────────────

@Composable
private fun BootScreen(onRetry: () -> Unit) {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(6000); slow = true }
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        GfLogo(160.dp)
        Spacer(Modifier.height(24.dp))
        CircularProgressIndicator(color = GfColors.Primary)
        if (slow) {
            Spacer(Modifier.height(20.dp))
            Text("Taking longer than usual. Check your internet.", color = GfColors.Muted, textAlign = TextAlign.Center)
            GfTextButton("Try again", onClick = onRetry)
        }
    }
}

@Composable
private fun NotConnectedScreen() {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        GfLogo(160.dp)
        ScreenTitle("Not connected yet", "This copy of the app was built without a server address, so it cannot sign anyone in.")
        GfCard {
            Row(verticalAlignment = Alignment.Top) {
                IconBadge(Icons.Filled.Info, Tone.Warn)
                Spacer(Modifier.size(12.dp))
                Text(
                    "The owner needs to add the server address and public key to the build settings, then build the app again. " +
                        "The steps are in the setup guide in the Guardian Flow project.",
                    style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink,
                )
            }
        }
    }
}

@Composable
private fun WelcomeScreen(onDone: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    val titles = listOf("Welcome to Guardian Flow Parents", "You stay in charge", "Simple and honest")
    val bodies = listOf(
        "A calm place for your family to agree on screen time and keep phones safe.",
        "Every phone that joins needs your approval. You see how apps are used and whether the child app's switches are on.",
        "Your child is told what you can see. Guardian Flow works differently on different phones, and no app can promise to be unbreakable.",
    )
    val bullets = listOf(
        listOf("Add a child with a QR picture or a short code", "Approve each phone yourself", "See screen time at a glance"),
        listOf("Codes expire after 15 minutes and work once", "You type a 6-digit number shown on the child's phone", "Too many wrong tries cancels the request"),
        listOf("Your child sees what you can see", "You can unlink a phone any time", "More controls are added step by step"),
    )
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(14.dp))
            if (page == 0) GfLogo(230.dp) else IconBadge(if (page == 1) Icons.Filled.Lock else Icons.Filled.Info, Tone.Info, 84.dp)
            Spacer(Modifier.height(22.dp))
            Text(titles[page], style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(bodies[page], style = MaterialTheme.typography.bodyLarge, color = GfColors.Muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            GfCard {
                bullets[page].forEachIndexed { i, b ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Filled.CheckCircle, null, tint = GfColors.Teal, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(10.dp))
                        Text(b, style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
                    }
                    if (i != bullets[page].lastIndex) Spacer(Modifier.height(10.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        StepDots(3, page)
        Spacer(Modifier.height(14.dp))
        PrimaryButton(if (page == 2) "Get started" else "Next", onClick = { if (page == 2) onDone() else page += 1 })
        if (page > 0) GfTextButton("Back", onClick = { page -= 1 })
    }
}

// ───────────────────────── sign in / create account ─────────────────────────

@Composable
private fun AuthScreen(repo: ParentRepo, onSignedIn: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var good by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) }
    var mfaFactor by remember { mutableStateOf<com.guardianflow.core.net.MfaFactor?>(null) }
    val scope = rememberCoroutineScope()
    val mf = mfaFactor
    if (forgot) { ForgotPasswordScreen(repo, email, onSignedIn = { forgot = false; onSignedIn() }, onBack = { forgot = false }); return }
    if (mf != null) {
        MfaChallengeScreen(repo, mf, onDone = { mfaFactor = null; onSignedIn() }, onCancel = { mfaFactor = null; scope.launch { repo.client.signOut("local") } })
        return
    }

    val emailOk = email.contains("@") && email.contains(".") && email.trim().length >= 6
    val passOk = password.length >= 8
    val canGo = emailOk && passOk && !busy

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(8.dp))
        GfLogo(150.dp)
        ScreenTitle(if (creating) "Create your account" else "Sign in", if (creating) "For the parent. Your children's phones join later." else "Welcome back.")
        GfCard {
            OutlinedTextField(
                value = email, onValueChange = { email = it.take(120) }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), label = { Text("Email") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password, onValueChange = { password = it.take(72) }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), label = { Text("Password (8 or more)") },
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            GfTextButton(if (show) "Hide password" else "Show password", onClick = { show = !show })
            Spacer(Modifier.height(4.dp))
            PrimaryButton(if (busy) "Please wait…" else if (creating) "Create account" else "Sign in", enabled = canGo, onClick = {
                busy = true; message = null
                scope.launch {
                    if (creating) {
                        when (val r = repo.client.signUp(email, password)) {
                            is ApiResult.Ok -> when (r.value) {
                                SignUpOutcome.SignedIn -> onSignedIn()
                                SignUpOutcome.NeedsEmailConfirmation -> {
                                    good = true; creating = false
                                    message = "Almost done. If ${email.trim()} is a new email, we sent a message there. Open it, tap the link to confirm, then sign in here. The page that opens may look empty. That is normal. If you already have an account with this email, no message is sent. Just sign in."
                                }
                            }
                            is ApiResult.Err -> { good = false; message = r.message }
                        }
                    } else {
                        when (val r = repo.client.signIn(email, password)) {
                            is ApiResult.Ok -> when (val f = repo.verifiedFactor()) {
                                is ApiResult.Ok -> if (f.value != null) mfaFactor = f.value else onSignedIn()
                                is ApiResult.Err -> { good = false; message = f.message; repo.client.signOut("local") }
                            }
                            is ApiResult.Err -> { good = false; message = r.message }
                        }
                    }
                    busy = false
                }
            })
        }
        val m = message
        if (m != null) {
            GfCard(tint = if (good) GfColors.GoodSoft else GfColors.BadSoft, borderColor = if (good) GfColors.GoodSoft else GfColors.BadSoft) {
                Text(m, color = if (good) GfColors.Good else GfColors.Bad, style = MaterialTheme.typography.bodyMedium)
            }
        }
        GfTextButton(if (creating) "I already have an account" else "Create a new account", onClick = { creating = !creating; message = null })
        if (!creating) GfTextButton("Forgot password?", onClick = { forgot = true; message = null })
    }
}

// ───────────────────────── family setup ─────────────────────────

@Composable
private fun FamilySetupScreen(repo: ParentRepo, onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        ScreenTitle("Name your family", "This is the group your children's phones will join. You can use any name.")
        GfCard {
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(60) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp), label = { Text("Family name") }, placeholder = { Text("The Smith family") },
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton(if (busy) "Please wait…" else "Create family", enabled = name.isNotBlank() && !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    when (val r = repo.createFamily(name)) {
                        is ApiResult.Ok -> onDone()
                        is ApiResult.Err -> error = r.message
                    }
                    busy = false
                }
            })
        }
        val e = error
        if (e != null) GfCard(tint = GfColors.BadSoft, borderColor = GfColors.BadSoft) { Text(e, color = GfColors.Bad) }
        GfCard {
            Text("Were you invited by another parent?", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(6.dp))
            Text("Sign in with the email they invited, then paste the invite code here.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = invite, onValueChange = { invite = it.filter { c -> !c.isWhitespace() }.take(200) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp), label = { Text("I have an invite code") },
            )
            Spacer(Modifier.height(10.dp))
            SecondaryButton(if (busy) "Please wait…" else "Join with this code", enabled = invite.length >= 20 && !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    when (val r = repo.acceptInvite(invite)) {
                        is ApiResult.Ok -> onDone()
                        is ApiResult.Err -> error = r.message
                    }
                    busy = false
                }
            })
        }
        GfTextButton("Check again", onClick = onDone)
    }
}
