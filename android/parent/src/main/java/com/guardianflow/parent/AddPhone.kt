package com.guardianflow.parent

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.pairing.PairingRules
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.ui.GfCard
import com.guardianflow.core.ui.PrimaryButton
import com.guardianflow.core.ui.ScreenTitle
import com.guardianflow.core.ui.StatusPill
import com.guardianflow.core.ui.Tone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

// ───────────────────────── add a phone ─────────────────────────

@Composable
internal fun AddPhoneScreen(
    data: AppData, repo: ParentRepo, existing: ChildRow?,
    onBack: () -> Unit, onDeviceWaiting: (DeviceRow, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var child by remember { mutableStateOf(existing) }
    var code by remember { mutableStateOf<NewCode?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var secondsLeft by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    suspend fun makeCode(c: ChildRow) {
        when (val r = repo.createCode(c.id)) {
            is ApiResult.Ok -> { code = r.value; error = null }
            is ApiResult.Err -> error = r.message
        }
    }

    // Existing child: make the code straight away.
    LaunchedEffect(existing?.id) {
        val c = existing
        if (c != null) { busy = true; makeCode(c); busy = false }
    }

    // Count down, and watch for a phone that has used the code.
    LaunchedEffect(code) {
        val cd = code ?: return@LaunchedEffect
        var polls = 0
        while (true) {
            secondsLeft = Duration.between(Instant.now(), cd.expiresAt).seconds.toInt().coerceAtLeast(0)
            if (polls % 3 == 0) {
                val d = repo.devices()
                if (d is ApiResult.Ok) {
                    val cc = child
                    val waiting = d.value.firstOrNull { it.childId == cc?.id && it.isPending && !it.approved }
                    if (waiting != null && cc != null) { data.devices = d.value; onDeviceWaiting(waiting, cc.name); return@LaunchedEffect }
                }
            }
            polls += 1
            if (secondsLeft <= 0) break
            delay(1000)
        }
    }

    Column(
        Modifier.fillMaxSize().background(com.guardianflow.core.ui.GfBackground).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BackRow(onBack)
        ScreenTitle(
            if (existing == null) "Add a child" else "Link ${existing.name}'s phone",
            "Make a one-time code, then scan it on the child's phone.",
        )
        val c = code
        if (child == null) {
            GfCard {
                Text("Child's first name", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), placeholder = { Text("For example: Sam") },
                )
                Spacer(Modifier.height(14.dp))
                PrimaryButton(if (busy) "Please wait…" else "Make a code", enabled = name.isNotBlank() && !busy, onClick = {
                    val familyId = data.me?.familyId
                    if (familyId == null) { error = "Your family is not set up yet."; return@PrimaryButton }
                    busy = true; error = null
                    scope.launch {
                        when (val r = repo.addChild(familyId, name)) {
                            is ApiResult.Ok -> { child = r.value; makeCode(r.value); data.refresh(repo) }
                            is ApiResult.Err -> error = r.message
                        }
                        busy = false
                    }
                })
            }
        } else if (c == null) {
            GfCard { Text(if (busy) "Making a code…" else "Could not make a code.", color = GfColors.Muted) }
            if (!busy) PrimaryButton("Try again", onClick = { val cc = child; if (cc != null) scope.launch { busy = true; makeCode(cc); busy = false } })
        } else if (secondsLeft <= 0) {
            GfCard(tint = GfColors.WarnSoft, borderColor = GfColors.WarnSoft) {
                Text("This code has expired", style = MaterialTheme.typography.titleMedium, color = GfColors.Warn)
                Spacer(Modifier.height(4.dp))
                Text("Codes last 15 minutes and work only once. Make a new one.", color = GfColors.Ink)
                Spacer(Modifier.height(12.dp))
                PrimaryButton("Make a new code", onClick = { val cc = child; if (cc != null) scope.launch { busy = true; makeCode(cc); busy = false } })
            }
        } else {
            GfCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    QrImage(PairingRules.joinUri(c.code), Modifier.size(220.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        PairingRules.prettyCode(c.code), fontSize = 28.sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace, color = GfColors.Navy, letterSpacing = 2.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    StatusPill("Expires in ${PairingRules.formatCountdown(secondsLeft)}", if (secondsLeft < 120) Tone.Warn else Tone.Info)
                }
            }
            GfCard {
                Text("On ${child?.name ?: "the child"}'s phone", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Open Guardian Flow Kids on the child's phone, tap \"Scan QR picture\" (or type the code). The phone will show a 6-digit number. " +
                        "This screen notices the phone by itself, then asks you to type that number.",
                    color = GfColors.Ink,
                )
            }
        }
        val e = error
        if (e != null) GfCard(tint = GfColors.BadSoft, borderColor = GfColors.BadSoft) { Text(e, color = GfColors.Bad) }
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
                    drawRect(color = Color(0xFF0B1F4B), topLeft = Offset(x * cell, y * cell), size = Size(cell + 0.6f, cell + 0.6f))
                }
            }
        }
    }
}

// ───────────────────────── approve ─────────────────────────

@Composable
internal fun ApproveScreen(repo: ParentRepo, device: DeviceRow, childName: String, onDone: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var finished by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Once approved, watch by itself for the child to finish tapping "Link this phone", then go straight back
    // to the dashboard — no need to tap "Back to my family" and refresh it by hand.
    LaunchedEffect(success) {
        if (!success) return@LaunchedEffect
        repeat(90) {
            delay(2000)
            val d = repo.devices()
            if (d is ApiResult.Ok && d.value.any { it.id == device.id && !it.isPending }) { onDone(); return@LaunchedEffect }
        }
    }

    Column(
        Modifier.fillMaxSize().background(com.guardianflow.core.ui.GfBackground).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BackRow(onDone)
        ScreenTitle(
            "A phone wants to join",
            "\"${device.name}\" asked to join as $childName. Type the 6-digit number shown on that phone. Only approve a phone you can see in front of you.",
        )
        if (!success && !finished) {
            GfCard {
                OutlinedTextField(
                    value = pin, onValueChange = { pin = it.filter { c -> c in '0'..'9' }.take(PairingRules.PIN_LENGTH) },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    placeholder = { Text("6-digit number") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    textStyle = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 4.sp),
                )
                Spacer(Modifier.height(14.dp))
                PrimaryButton(if (busy) "Checking…" else "Approve this phone", enabled = !busy && pin.length == PairingRules.PIN_LENGTH, onClick = {
                    busy = true; message = null
                    scope.launch {
                        when (val r = repo.approve(device.id, pin)) {
                            is ApiResult.Ok -> {
                                val a = r.value
                                if (a.ok) { success = true }
                                else when (a.error) {
                                    "wrong_pin" -> { message = "That number does not match. ${a.attemptsLeft ?: 0} tries left."; pin = "" }
                                    "too_many_attempts" -> { message = "Too many wrong tries. This request is cancelled. Make a new code and start again."; finished = true; pin = "" }
                                    else -> { message = "This request has expired or was already handled. Make a new code if the phone is not linked."; finished = true }
                                }
                            }
                            is ApiResult.Err -> message = r.message
                        }
                        busy = false
                    }
                })
            }
        }
        if (success) {
            GfCard(tint = GfColors.GoodSoft, borderColor = GfColors.GoodSoft) {
                Text("Approved", style = MaterialTheme.typography.titleLarge, color = GfColors.Good)
                Spacer(Modifier.height(4.dp))
                Text("Now ask $childName to tap \"Link this phone\" on their screen. It will appear here when it is done.", color = GfColors.Ink)
            }
            PrimaryButton("Back to my family", onClick = onDone)
        }
        val m = message
        if (m != null) GfCard(tint = GfColors.BadSoft, borderColor = GfColors.BadSoft) { Text(m, color = GfColors.Bad) }
        if (finished) PrimaryButton("Back to my family", onClick = onDone)
    }
}
