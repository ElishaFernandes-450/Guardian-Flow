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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import java.time.LocalDate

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
            Text("Only the numbers you add here are shown — no general emergency-services number, so a young child can't tap it by mistake. ${child.name} taps a number to open the dialer, then taps call. Add up to 5 numbers, such as you and another trusted adult.", color = GfColors.Muted)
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

/** How long a "delivered" session can go without a fresh frame before the parent is warned it may be stale. */
private const val STALE_AFTER_MS = 20_000L
/** How long a "delivered" session can go without a fresh frame before this screen gives up on it as lost. */
private const val LOST_AFTER_MS = 45_000L
/** Backstop in case the child device's own 10-minute cap never gets reported back (process killed, no onDestroy). */
private const val HARD_TIMEOUT_MS = 11 * 60_000L

/**
 * Watch the child's screen live. Starts right away, with no question sent to the child. Android itself still shows its
 * own one-tap "Start now" box on the child's phone before any screen can be captured — that belongs to Android, not
 * to Guardian Flow, and no app can remove it. Only the newest picture exists (about every 2 seconds); nothing is saved.
 * Leaving this page does not stop the sharing — it keeps running (up to 10 minutes) until you tap Stop or it times out.
 */
@Composable
internal fun LiveScreen(child: ChildRow, familyId: String?, deviceId: String?, kidsOld: Boolean, repo: ParentRepo, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val key = deviceId ?: child.id
    var cmdId by rememberSaveable(key) { mutableStateOf(LiveSession.commandId(key)) }
    var status by remember { mutableStateOf<String?>(null) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var frameAt by remember { mutableStateOf<Instant?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // True once a "delivered" session has gone quiet for a while: the only thing that normally flips a
    // delivered command to "completed" is the child device's own service shutting down cleanly, which never
    // happens if that process is killed abnormally (force-stopped, battery-optimization kill, crash). Without
    // this, the screen would keep showing "Live" with a frozen frame forever, with nothing telling the parent
    // the feed has actually died.
    var stale by remember { mutableStateOf(false) }

    LaunchedEffect(cmdId) {
        val id = cmdId
        if (id == null) { LiveSession.clear(key); return@LaunchedEffect }
        LiveSession.set(key, id)
        val started = System.currentTimeMillis()
        var lastFrameMs = started
        stale = false
        while (true) {
            val s = (repo.commandStatus(id) as? ApiResult.Ok)?.value
            status = s
            if (s == "delivered" && familyId != null) {
                val r = repo.liveFrame(familyId, child.id)
                if (r is ApiResult.Ok) {
                    val b = BitmapFactory.decodeByteArray(r.value, 0, r.value.size)?.asImageBitmap()
                    if (b != null) { frame = b; frameAt = Instant.now(); lastFrameMs = System.currentTimeMillis(); stale = false }
                }
            }
            if (s == "completed" || s == "failed" || s == "expired") { LiveSession.clear(key); break }
            if (s == "pending" && System.currentTimeMillis() - started > 130_000L) { status = "expired"; LiveSession.clear(key); break }
            val now = System.currentTimeMillis()
            if (s == "delivered") {
                val quietMs = now - lastFrameMs
                stale = quietMs > STALE_AFTER_MS
                // The child device caps a session at 10 minutes on its own; give it a short grace period, then
                // stop trusting "delivered" even if the server row was never updated.
                if (quietMs > LOST_AFTER_MS || now - started > HARD_TIMEOUT_MS) { status = "lost"; LiveSession.clear(key); break }
            }
            delay(2000)
        }
    }

    FlScreen("Live screen", onBack) {
        FlBlock {
            Text("See ${child.name}'s screen, live", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "This opens right away — ${child.name} is not asked, and nothing is shown on their screen while it runs. If Activity log is turned on and the phone is new enough, there is no notice on the screen at all (Android still keeps one small ongoing notification in their notification shade the whole time this runs — that's an Android rule for any app doing background work like this, and it cannot be switched off). Otherwise Android shows its own one-tap box on ${child.name}'s phone before the screen can be shared; that belongs to Android and cannot be removed either way. A small picture is sent every second or two, nothing is recorded, and it stops by itself after 10 minutes. Leaving this page does not stop it.",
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
                if (stale) Text("Connection may have been lost — the picture has not updated in a while.", color = GfColors.Warn, modifier = Modifier.padding(6.dp))
                else Text("Live" + (frameAt?.let { " · updated " + agoText(it) } ?: ""), color = GfColors.Good, modifier = Modifier.padding(6.dp))
                FlPill("Stop", modifier = Modifier.fillMaxWidth(), danger = true, onClick = {
                    // Setting cmdId to null (rather than only clearing local state) cancels the LaunchedEffect
                    // above right away, since its key changed — otherwise that still-running poll loop would
                    // overwrite this screen's "completed" state with whatever the server still reports (usually
                    // still "delivered" for a moment) and the view would flicker back to "Live" for a second.
                    LiveSession.clear(key)
                    val stoppingDeviceId = deviceId
                    cmdId = null; frame = null; status = "completed"; stale = false
                    scope.launch { repo.stopLive(familyId, child.id, stoppingDeviceId) }
                })
            } else {
                if (waiting) Text("Waiting for ${child.name} to allow it…", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
                if (status == "failed") Text("${child.name} said no, or it could not start. You can ask again.", color = GfColors.Warn, modifier = Modifier.padding(6.dp))
                if (status == "expired") Text("No answer. The Kids app must be open or running on the phone. You can ask again.", color = GfColors.Warn, modifier = Modifier.padding(6.dp))
                if (status == "lost") Text("The connection to ${child.name}'s phone was lost. You can ask again.", color = GfColors.Warn, modifier = Modifier.padding(6.dp))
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

/** Remembers which live-screen session is running for each device, so leaving and reopening the Live screen page picks up where it left off, instead of asking again. */
internal object LiveSession {
    private val byDevice = HashMap<String, String>()
    fun commandId(key: String): String? = byDevice[key]
    fun set(key: String, id: String) { byDevice[key] = id }
    fun clear(key: String) { byDevice.remove(key) }
}

// ───────────────────────── activity log ─────────────────────────

/**
 * A silent text log: which app was open and what the screen's title said (such as a YouTube video title), as plain
 * text. No picture, nothing recorded as video. It fills in only once the child turned on "Activity log" (optional)
 * on their phone, and it updates about every 2 minutes.
 */
@Composable
internal fun ActivityLogScreen(child: ChildRow, familyId: String?, repo: ParentRepo, onBack: () -> Unit) {
    var day by remember { mutableStateOf(LocalDate.now(FamilyZone.current)) }
    var rows by remember(day) { mutableStateOf<List<ActivityRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(day) {
        when (val r = repo.activityLog(child.id, day)) { is ApiResult.Ok -> { rows = r.value; error = null }; is ApiResult.Err -> error = r.message }
    }
    FlScreen("Activity log", onBack) {
        FlBlock {
            Text("What ${child.name} had open", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text("Text only — the app name and the screen's title, sent quietly about every 2 minutes. No picture. Fills in only once Activity log is turned on in ${child.name}'s phone settings.", color = GfColors.Muted)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlPill("← Earlier", onClick = { day = day.minusDays(1) })
            Spacer(Modifier.width(10.dp))
            Text(if (day == LocalDate.now(FamilyZone.current)) "Today" else day.toString(), color = GfColors.Ink, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (day < LocalDate.now(FamilyZone.current)) FlPill("Later →", onClick = { day = day.plusDays(1) })
        }
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
        val list = rows
        if (list == null && e == null) Text("Loading…", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
        else if (list != null && list.isEmpty()) FlBlock { Text("Nothing yet for this day. It only fills in once Activity log is turned on in ${child.name}'s settings.", color = GfColors.Muted) }
        list?.forEach { a ->
            FlBlock {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(repo, familyId, child.id, a.packageId, a.appName, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.appName, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                        if (a.title.isNotBlank()) Text(a.title, color = GfColors.Muted, maxLines = 2)
                    }
                }
                Text(
                    timeRange(a.startedAt, a.endedAt),
                    color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

private fun timeRange(start: Instant, end: Instant): String {
    val zone = java.time.ZoneId.systemDefault()
    val fmt = java.time.format.DateTimeFormatter.ofPattern("h:mm a")
    return start.atZone(zone).format(fmt) + " – " + end.atZone(zone).format(fmt)
}
