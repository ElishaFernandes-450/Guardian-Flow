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
