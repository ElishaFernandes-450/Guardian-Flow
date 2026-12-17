package com.guardianflow.parent

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.theme.GfColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant

// ───────────────────────── app icons ─────────────────────────

internal object IconCache {
    private val ok = HashMap<String, ImageBitmap>()
    private val missUntil = HashMap<String, Long>()
    fun get(k: String): ImageBitmap? = ok[k]
    fun put(k: String, b: ImageBitmap) { ok[k] = b }
    fun missing(k: String) = (missUntil[k] ?: 0L) > System.currentTimeMillis()
    fun markMissing(k: String) { missUntil[k] = System.currentTimeMillis() + 120_000L }
}

/** The app's real icon, sent by the child's phone. Until it arrives, the first letter is shown. */
@Composable
internal fun AppIcon(repo: ParentRepo, familyId: String?, childId: String, pkg: String?, name: String, size: Dp) {
    val key = "$childId/$pkg"
    var bmp by remember(key) { mutableStateOf(IconCache.get(key)) }
    LaunchedEffect(key) {
        if (bmp == null && !pkg.isNullOrBlank() && !familyId.isNullOrBlank() && !IconCache.missing(key)) {
            when (val r = repo.client.downloadObject("app-icons", "$familyId/$childId/$pkg.png")) {
                is ApiResult.Ok -> {
                    val b = BitmapFactory.decodeByteArray(r.value, 0, r.value.size)?.asImageBitmap()
                    if (b != null) { IconCache.put(key, b); bmp = b } else IconCache.markMissing(key)
                }
                is ApiResult.Err -> IconCache.markMissing(key)
            }
        }
    }
    val b = bmp
    if (b != null) Image(bitmap = b, contentDescription = name, modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)))
    else Avatar(name, Color(0xFF3F425F), size)
}

/** A row for a well-known app (YouTube, Chrome, Play Store). Tapping it opens the limit sheet for that app. */
@Composable
internal fun AppShortcut(repo: ParentRepo, familyId: String?, childId: String, title: String, subtitle: String, pkg: String, onClick: () -> Unit) {
    FlBlock(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(repo, familyId, childId, pkg, title, 40.dp)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = GfColors.Ink)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            }
            Icon(Icons.Filled.KeyboardArrowRight, null, tint = GfColors.Muted)
        }
    }
}

// ───────────────────────── emergency contacts ─────────────────────────

@Composable
internal fun EmergencyScreen(child: ChildRow, c: Controls, save: (List<Pair<String, String>>) -> Unit, onBack: () -> Unit) {
    var add by remember { mutableStateOf(false) }
    FlScreen("Emergency contacts", onBack) {
        FlBlock {
            Text("Numbers ${child.name} sees under EMERGENCY on the lock screen.", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text("The phone's emergency number (112) is always shown too. ${child.name} taps a number to open the dialer, then taps call. Add up to 5 numbers, such as you and another trusted adult.", color = GfColors.Muted)
        }
        c.emergency.forEachIndexed { i, (name, number) ->
            FlBlock {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Call, null, tint = GfColors.Ink)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name.ifBlank { number }, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                        if (name.isNotBlank()) Text(number, color = GfColors.Muted)
                    }
                    TextButton(onClick = { save(c.emergency.filterIndexed { j, _ -> j != i }) }) { Text("Remove", color = GfColors.Bad) }
                }
            }
        }
        if (c.emergency.size < 5) FlPill("Add a number", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { add = true })
        SavedOnlyNote()
    }
    if (add) {
        var name by remember { mutableStateOf("") }
        var number by remember { mutableStateOf("") }
        val clean = number.filterIndexed { i, ch -> ch.isDigit() || (i == 0 && ch == '+') }
        AlertDialog(
            onDismissRequest = { add = false },
            title = { Text("Add a number") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(30) }, singleLine = true, label = { Text("Name (like Mum)") })
                    OutlinedTextField(
                        value = number, onValueChange = { number = it.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' }.take(20) }, singleLine = true,
                        label = { Text("Phone number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = clean.count { it.isDigit() } >= 3, onClick = {
                    save(c.emergency + (name.trim() to clean)); add = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { add = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── live screen ─────────────────────────

/**
 * Ask to watch the child's screen. The child sees a question and must allow it, and a red bar shows the whole time.
 * Only the newest picture exists (about every 2 seconds) and it is deleted when sharing ends.
 */
@Composable
internal fun LiveScreen(child: ChildRow, familyId: String?, deviceId: String?, kidsOld: Boolean, repo: ParentRepo, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var cmdId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var frameAt by remember { mutableStateOf<Instant?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // Leaving this screen stops the sharing.
    DisposableEffect(Unit) {
        onDispose {
            val id = cmdId
            if (id != null && familyId != null && deviceId != null) CoroutineScope(Dispatchers.IO).launch { repo.stopLive(familyId, child.id, deviceId) }
        }
    }

    LaunchedEffect(cmdId) {
        val id = cmdId ?: return@LaunchedEffect
        val started = System.currentTimeMillis()
        while (true) {
            val s = (repo.commandStatus(id) as? ApiResult.Ok)?.value
            status = s
            if (s == "delivered" && familyId != null) {
                val r = repo.liveFrame(familyId, child.id)
                if (r is ApiResult.Ok) {
                    val b = BitmapFactory.decodeByteArray(r.value, 0, r.value.size)?.asImageBitmap()
                    if (b != null) { frame = b; frameAt = Instant.now() }
                }
            }
            if (s == "completed" || s == "failed" || s == "expired") break
            if (s == "pending" && System.currentTimeMillis() - started > 130_000L) { status = "expired"; break }
            delay(2000)
        }
    }

    FlScreen("Live screen", onBack) {
        FlBlock {
            Text("See ${child.name}'s screen, live", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "${child.name} gets a question and must tap Allow. While it runs, a red bar stays on their screen and they can stop it any time. A small picture is sent about every 2 seconds. Nothing is recorded, and the last picture is deleted when it ends. It stops by itself after 10 minutes.",
                color = GfColors.Muted,
            )
        }
        if (kidsOld) Text("The Kids app on this phone is old. Install the newest Kids app first.", color = GfColors.Warn, modifier = Modifier.padding(6.dp))
        if (familyId == null || deviceId == null) {
            FlBlock { Text("${child.name}'s phone is not linked yet.", color = GfColors.Muted) }
        } else {
            val live = status == "delivered"
            val waiting = cmdId != null && (status == null || status == "pending")
            if (live) {
                val f = frame
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                    if (f != null) Image(bitmap = f, contentDescription = "${child.name}'s screen", modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
                    else Text("Waiting for the first picture…", color = GfColors.Muted, modifier = Modifier.padding(40.dp))
                }
                Text("Live" + (frameAt?.let { " · updated " + agoText(it) } ?: ""), color = GfColors.Good, modifier = Modifier.padding(6.dp))
                FlPill("Stop", modifier = Modifier.fillMaxWidth(), danger = true, onClick = {
                    scope.launch { repo.stopLive(familyId, child.id, deviceId); frame = null; status = "completed" }
                })
            } else {
                if (waiting) Text("Waiting for ${child.name} to allow it…", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
                if (status == "failed") Text("${child.name} said no, or it could not start. You can ask again.", color = GfColors.Warn, modifier = Modifier.padding(6.dp))
                if (status == "expired") Text("No answer. The Kids app must be open or running on the phone. You can ask again.", color = GfColors.Warn, modifier = Modifier.padding(6.dp))
                if (status == "completed") Text("The sharing ended.", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
                FlPill(if (busy) "Please wait…" else if (waiting) "Asking…" else "Ask to see ${child.name}'s screen", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                    if (busy || waiting) return@FlPill
                    busy = true; error = null; frame = null; status = null
                    scope.launch {
                        when (val r = repo.requestLive(familyId, child.id, deviceId)) { is ApiResult.Ok -> cmdId = r.value; is ApiResult.Err -> error = r.message }
                        busy = false
                    }
                })
            }
        }
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
    }
}
