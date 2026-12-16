package com.guardianflow.parent

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.guardianflow.core.data.DemoChild
import com.guardianflow.core.data.DemoData
import com.guardianflow.core.pairing.PairingRules
import com.guardianflow.core.pairing.PinGuard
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
import kotlinx.coroutines.delay

private sealed class Route {
    object Welcome : Route()
    object SignIn : Route()
    object Children : Route()
    object Alerts : Route()
    object Settings : Route()
    object AddChild : Route()
    data class Approve(val childName: String, val pin: String) : Route()
    data class Detail(val childId: String) : Route()
}

@Composable
fun ParentApp(prefs: SharedPreferences) {
    var route by remember {
        mutableStateOf<Route>(
            when {
                !prefs.getBoolean("welcomed", false) -> Route.Welcome
                !prefs.getBoolean("signed_in", false) -> Route.SignIn
                else -> Route.Children
            }
        )
    }
    val kids = remember { mutableStateListOf<DemoChild>().apply { addAll(DemoData.children()) } }

    Column(Modifier.fillMaxSize()) {
        DemoBanner()
        Box(Modifier.weight(1f)) {
            when (val r = route) {
                Route.Welcome -> WelcomeScreen {
                    prefs.edit().putBoolean("welcomed", true).apply()
                    route = Route.SignIn
                }
                Route.SignIn -> SignInScreen {
                    prefs.edit().putBoolean("signed_in", true).apply()
                    route = Route.Children
                }
                Route.Children, Route.Alerts, Route.Settings -> MainTabs(
                    current = r,
                    onTab = { route = it },
                    kids = kids,
                    onAdd = { route = Route.AddChild },
                    onOpen = { route = Route.Detail(it) },
                    onReset = {
                        prefs.edit().clear().apply()
                        kids.clear(); kids.addAll(DemoData.children())
                        route = Route.Welcome
                    },
                )
                Route.AddChild -> AddChildScreen(
                    onBack = { route = Route.Children },
                    onPhoneJoined = { name, pin -> route = Route.Approve(name, pin) },
                )
                is Route.Approve -> ApproveScreen(
                    childName = r.childName, correctPin = r.pin,
                    onApproved = {
                        kids.add(
                            DemoChild(
                                id = "demo-new-" + (kids.size + 1), name = r.childName + " (demo)", age = 10,
                                deviceName = "New phone (demo)", screenTimeMinutesToday = 0, dailyLimitMinutes = 120,
                                bedtime = "9:00 pm", permissionsOk = false, topApps = emptyList(),
                            )
                        )
                        route = Route.Children
                    },
                    onCancel = { route = Route.Children },
                )
                is Route.Detail -> {
                    val child = kids.firstOrNull { it.id == r.childId }
                    if (child != null) {
                        DetailScreen(child) { route = Route.Children }
                    } else {
                        LaunchedEffect(Unit) { route = Route.Children }
                    }
                }
            }
        }
    }
}

// ───────────────────────── Welcome & sign-in ─────────────────────────

@Composable
private fun WelcomeScreen(onDone: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    val titles = listOf("Welcome to Guardian Flow", "You stay in charge", "Simple and honest")
    val bodies = listOf(
        "A calm place for your family to agree on screen time and keep phones safe.",
        "Every phone that joins needs your approval. You see how apps are used and whether the child app's switches are on.",
        "Your child is told what you can see. This version is a demo with pretend families, so you can try everything safely.",
    )
    val bullets = listOf(
        listOf("Add a child with a QR picture or a short code", "Approve each phone yourself", "See screen time at a glance"),
        listOf("Codes expire after 15 minutes and work once", "You type a 6-digit number from the child's phone", "Too many wrong tries cancels the request"),
        listOf("Demo mode is always marked on screen", "No real data is stored or sent", "Real connection comes in a later version"),
    )
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(14.dp))
            if (page == 0) GfLogo(168.dp) else IconBadge(if (page == 1) Icons.Filled.Lock else Icons.Filled.Info, Tone.Info, 84.dp)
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

@Composable
private fun SignInScreen(onDone: () -> Unit) {
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(10.dp))
        GfLogo(96.dp)
        ScreenTitle("Sign in", "Demo version: you do not need an email or password.")
        GfCard {
            InfoRow(Icons.Filled.Person, "Demo family", "Two pretend children so you can try the app.")
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Continue with the demo family", onClick = onDone)
        }
        Text(
            "Real sign-in (with extra protection for approving phones) comes with the live version. Please never type a real password in a demo build.",
            style = MaterialTheme.typography.bodySmall, color = GfColors.Muted, textAlign = TextAlign.Center,
        )
    }
}

// ───────────────────────── Main tabs ─────────────────────────

@Composable
private fun MainTabs(
    current: Route,
    onTab: (Route) -> Unit,
    kids: List<DemoChild>,
    onAdd: () -> Unit,
    onOpen: (String) -> Unit,
    onReset: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (current) {
                Route.Alerts -> AlertsScreen(kids)
                Route.Settings -> SettingsScreen(onReset)
                else -> ChildrenScreen(kids, onAdd, onOpen)
            }
        }
        Row(
            Modifier.fillMaxWidth().background(GfColors.Surface).navigationBarsPadding().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TabItem("Children", Icons.Filled.Face, current == Route.Children) { onTab(Route.Children) }
            TabItem("Alerts", Icons.Filled.Notifications, current == Route.Alerts) { onTab(Route.Alerts) }
            TabItem("Settings", Icons.Filled.Settings, current == Route.Settings) { onTab(Route.Settings) }
        }
    }
}

@Composable
private fun TabItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val c = if (selected) GfColors.Primary else GfColors.Muted
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(26.dp))
        Text(label, color = c, style = MaterialTheme.typography.bodySmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun ChildrenScreen(kids: List<DemoChild>, onAdd: () -> Unit, onOpen: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GfLogo(48.dp)
            Spacer(Modifier.size(12.dp))
            Column {
                Text("Your family", style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy)
                Text("Demo family", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
            }
        }
        kids.forEach { k -> ChildCard(k) { onOpen(k.id) } }
        PrimaryButton("Add a child", onClick = onAdd)
    }
}

@Composable
private fun ChildCard(k: DemoChild, onClick: () -> Unit) {
    GfCard(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Filled.Face, Tone.Info, 48.dp)
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(k.name, style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
                Text(k.deviceName, style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
            }
            StatusPill(if (k.permissionsOk) "All set" else "Needs attention", if (k.permissionsOk) Tone.Good else Tone.Warn)
        }
        Spacer(Modifier.height(14.dp))
        UsageBar(k)
    }
}

@Composable
private fun UsageBar(k: DemoChild) {
    val frac = (k.screenTimeMinutesToday.toFloat() / k.dailyLimitMinutes.toFloat()).coerceIn(0f, 1f)
    Row {
        Text("Today ${DemoData.minutesText(k.screenTimeMinutesToday)}", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink, modifier = Modifier.weight(1f))
        Text("of ${DemoData.minutesText(k.dailyLimitMinutes)}", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
    }
    Spacer(Modifier.height(8.dp))
    LinearProgressIndicator(
        progress = { frac },
        modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)),
        color = if (frac > 0.9f) GfColors.Warn else GfColors.Primary,
        trackColor = GfColors.SoftBlue,
    )
}

@Composable
private fun AlertsScreen(kids: List<DemoChild>) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenTitle("Alerts", "Things that need a look. These are pretend examples.")
        val needs = kids.filter { !it.permissionsOk }
        if (needs.isEmpty()) {
            GfCard { InfoRow(Icons.Filled.CheckCircle, "Nothing to do", "All children's switches are on.", Tone.Good) }
        }
        needs.forEach {
            GfCard {
                InfoRow(Icons.Filled.Warning, "${it.name}: a switch is off", "Usage access may have been turned off on the phone. Ask them to open Guardian Flow Kids.", Tone.Warn)
            }
        }
        GfCard {
            InfoRow(Icons.Filled.Info, "Leo is close to the daily limit", "171 of 180 minutes used (pretend).", Tone.Info)
        }
    }
}

@Composable
private fun SettingsScreen(onReset: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenTitle("Settings")
        GfCard {
            InfoRow(Icons.Filled.Info, "About this version", "Guardian Flow 0.1.0 (demo). Pretend data only.")
        }
        GfCard {
            InfoRow(Icons.Filled.Lock, "Privacy promise", "Children are always told what you can see. This app never hides monitoring from them.")
        }
        GfCard {
            InfoRow(Icons.Filled.Phone, "Honest limits", "No app can promise to be unbreakable. Guardian Flow is a helper for families, and works differently on different phones.")
        }
        SecondaryButton("Start the demo over", onClick = onReset)
    }
}

// ───────────────────────── Child detail ─────────────────────────

@Composable
private fun DetailScreen(k: DemoChild, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BackRow(onBack)
        ScreenTitle(k.name, k.deviceName)
        GfCard { UsageBar(k) }
        GfCard {
            Text("Most used today", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(8.dp))
            if (k.topApps.isEmpty()) Text("Nothing yet.", color = GfColors.Muted)
            k.topApps.forEach { (n, m) ->
                Row(Modifier.padding(vertical = 4.dp)) {
                    Text(n, Modifier.weight(1f), color = GfColors.Ink)
                    Text(DemoData.minutesText(m), color = GfColors.Muted)
                }
            }
        }
        GfCard {
            Text("Rules", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(8.dp))
            Row { Text("Daily limit", Modifier.weight(1f), color = GfColors.Ink); Text(DemoData.minutesText(k.dailyLimitMinutes), color = GfColors.Muted) }
            Spacer(Modifier.height(4.dp))
            Row { Text("Bedtime", Modifier.weight(1f), color = GfColors.Ink); Text(k.bedtime, color = GfColors.Muted) }
            Spacer(Modifier.height(8.dp))
            Text("Changing rules is not available in the demo yet.", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
        }
        GfCard {
            InfoRow(
                if (k.permissionsOk) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                "Child app switches",
                if (k.permissionsOk) "All switches are on." else "One or more switches are off on the phone.",
                if (k.permissionsOk) Tone.Good else Tone.Warn,
            )
        }
    }
}

@Composable
private fun BackRow(onBack: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onBack).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = GfColors.Primary)
        Spacer(Modifier.size(6.dp))
        Text("Back", color = GfColors.Primary, style = MaterialTheme.typography.labelLarge)
    }
}

// ───────────────────────── Add a child ─────────────────────────

@Composable
private fun AddChildScreen(onBack: () -> Unit, onPhoneJoined: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf<String?>(null) }
    var secondsLeft by remember { mutableIntStateOf(PairingRules.CODE_LIFETIME_SECONDS) }

    LaunchedEffect(code) {
        if (code != null) {
            secondsLeft = PairingRules.CODE_LIFETIME_SECONDS
            while (secondsLeft > 0) {
                delay(1000)
                secondsLeft -= 1
            }
        }
    }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BackRow(onBack)
        ScreenTitle("Add a child", "Make a one-time code, then scan it on your child's phone.")
        val c = code
        if (c == null) {
            GfCard {
                Text("Child's first name", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(30) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    placeholder = { Text("For example: Sam") },
                )
                Spacer(Modifier.height(14.dp))
                PrimaryButton("Make a code", onClick = { code = PairingRules.randomDemoCode() }, enabled = name.isNotBlank())
            }
        } else if (secondsLeft <= 0) {
            GfCard(tint = GfColors.WarnSoft, borderColor = GfColors.WarnSoft) {
                Text("This code has expired", style = MaterialTheme.typography.titleMedium, color = GfColors.Warn)
                Spacer(Modifier.height(4.dp))
                Text("Codes last 15 minutes and work only once. Make a new one.", color = GfColors.Ink)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Make a new code", onClick = { code = PairingRules.randomDemoCode() })
            }
        } else {
            GfCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    QrImage(PairingRules.joinUri(c), Modifier.size(220.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        PairingRules.prettyCode(c), fontSize = 28.sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace, color = GfColors.Navy, letterSpacing = 2.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    StatusPill("Expires in ${PairingRules.formatCountdown(secondsLeft)}", if (secondsLeft < 120) Tone.Warn else Tone.Info)
                }
            }
            GfCard {
                Text("On ${name.trim()}'s phone", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
                Spacer(Modifier.height(4.dp))
                Text("Open Guardian Flow Kids, tap \"Scan QR picture\" (or type the code). The phone will show a 6-digit number.", color = GfColors.Ink)
            }
            GfCard(tint = GfColors.WarnSoft, borderColor = GfColors.WarnSoft) {
                Text("Demo only", color = GfColors.Warn, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("No real phone is connected. Tap below to pretend a phone joined and showed its number.", color = GfColors.Ink)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Pretend a phone joined", onClick = { onPhoneJoined(name.trim(), PairingRules.randomDemoPin()) })
            }
        }
    }
}

/** Draws the QR code on a white tile so it scans on any background. */
@Composable
private fun QrImage(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0) }
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Color.White).padding(12.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val n = matrix.width
            val cell = size.width / n
            for (y in 0 until n) for (x in 0 until n) {
                if (matrix.get(x, y)) {
                    drawRect(
                        color = Color(0xFF0B1F4B),
                        topLeft = Offset(x * cell, y * cell),
                        size = Size(cell + 0.6f, cell + 0.6f),
                    )
                }
            }
        }
    }
}

// ───────────────────────── Approve ─────────────────────────

@Composable
private fun ApproveScreen(childName: String, correctPin: String, onApproved: () -> Unit, onCancel: () -> Unit) {
    val guard = remember { PinGuard(correctPin) }
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableIntStateOf(0) } // forces redraw when guard changes
    val locked = guard.locked || wrong < 0

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BackRow(onCancel)
        ScreenTitle("A phone wants to join", "Check that the number below matches the one on $childName's phone, then type it in. Only approve a phone you can see in front of you.")
        GfCard {
            OutlinedTextField(
                value = pin, onValueChange = { pin = it.filter { c -> c in '0'..'9' }.take(PairingRules.PIN_LENGTH) },
                singleLine = true, enabled = !locked, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp), placeholder = { Text("6-digit number") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                textStyle = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 4.sp),
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Approve this phone", enabled = !locked && pin.length == PairingRules.PIN_LENGTH, onClick = {
                when (guard.submit(pin)) {
                    PinGuard.Result.APPROVED -> onApproved()
                    PinGuard.Result.WRONG -> { message = "That number does not match. ${guard.triesLeft} tries left."; pin = "" }
                    PinGuard.Result.LOCKED -> { message = "Too many wrong tries. This request is cancelled. Start again from \"Add a child\"."; pin = "" }
                    PinGuard.Result.INVALID_FORMAT -> message = "Please type all 6 digits."
                }
                wrong += 1
            })
        }
        val m = message
        if (m != null) {
            GfCard(tint = GfColors.BadSoft, borderColor = GfColors.BadSoft) { Text(m, color = GfColors.Bad) }
        }
        if (locked) SecondaryButton("Back to my family", onClick = onCancel)
        GfCard(tint = GfColors.WarnSoft, borderColor = GfColors.WarnSoft) {
            Text("Demo hint", color = GfColors.Warn, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("A real child phone would show the number. In this demo the pretend phone shows:", color = GfColors.Ink, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                correctPin.chunked(3).joinToString("  "), fontSize = 26.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace, color = GfColors.Navy,
            )
        }
    }
}
