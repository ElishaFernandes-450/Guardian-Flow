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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.theme.GfColors
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val whenFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a")
private fun whenText(i: Instant?): String = if (i == null) "" else i.atZone(ZoneId.systemDefault()).format(whenFmt)

private fun riskColors(risk: String): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> = when (risk) {
    "high" -> GfColors.Bad to GfColors.BadSoft
    "medium" -> GfColors.Warn to GfColors.WarnSoft
    else -> GfColors.Muted to GfColors.Panel
}

// ───────────────────────── Calls & messages ─────────────────────────

@Composable
internal fun CallsMessagesScreen(child: ChildRow, familyId: String?, c: Controls, repo: ParentRepo, save: (JSONObject) -> Unit, onBack: () -> Unit) {
    var tab by remember { mutableStateOf(0) } // 0 = calls, 1 = texts, 2 = full log (chats + browsing)
    var calls by remember { mutableStateOf<List<CallLogRow>?>(null) }
    var sms by remember { mutableStateOf<List<SmsLogRow>?>(null) }
    var full by remember { mutableStateOf<List<MessageLogRow>?>(null) }
    var rules by remember { mutableStateOf<List<NumberRule>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var addNumber by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun reload() {
        scope.launch { when (val r = repo.callLog(child.id)) { is ApiResult.Ok -> calls = r.value; is ApiResult.Err -> error = r.message } }
        scope.launch { when (val r = repo.smsLog(child.id)) { is ApiResult.Ok -> sms = r.value; is ApiResult.Err -> error = r.message } }
        scope.launch { when (val r = repo.messageLog(child.id)) { is ApiResult.Ok -> full = r.value; is ApiResult.Err -> error = r.message } }
        scope.launch { when (val r = repo.numberRules(child.id)) { is ApiResult.Ok -> rules = r.value; is ApiResult.Err -> error = r.message } }
    }
    LaunchedEffect(child.id) { reload() }

    FlScreen("Calls & messages", onBack) {
        FlBlock {
            Text("You're monitoring ${child.name}", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            Text("Reads this phone's own call and text log — who and when, never a message's words or a call's audio by default.", color = GfColors.Muted)
        }
        FlSwitchBlock("Monitor calls & messages", "Turn off to stop collecting new entries. Nothing already saved is deleted.", c.monitorCalls || c.monitorMessages, icon = Icons.Filled.Call) { on ->
            save(JSONObject().put("monitor_calls_enabled", on).put("monitor_messages_enabled", on))
        }
        if (c.monitorCalls || c.monitorMessages) {
            FlSwitchBlock("Incoming calls", null, c.callsIncoming) { save(JSONObject().put("calls_incoming_enabled", it)) }
            FlSwitchBlock("Outgoing calls", null, c.callsOutgoing) { save(JSONObject().put("calls_outgoing_enabled", it)) }
        }
        FlSwitchBlock(
            "Record calls (best-effort)", "Android itself blocks most apps from recording a call's audio since Android 10. This mostly catches both sides only when speakerphone is on — logged honestly on every recording.",
            c.recordCalls, icon = Icons.Filled.Mic,
        ) { save(JSONObject().put("record_calls_enabled", it)) }
        Spacer(Modifier.height(6.dp))

        Text("Allow or block numbers", style = MaterialTheme.typography.titleMedium, color = GfColors.Primary)
        rules?.forEach { rule ->
            FlBlock {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(rule.label?.takeIf { it.isNotBlank() } ?: rule.number, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                        Text(if (rule.label.isNullOrBlank()) (if (rule.action == "block") "Blocked" else "Allowed") else "${rule.number} · " + (if (rule.action == "block") "Blocked" else "Allowed"), color = if (rule.action == "block") GfColors.Bad else GfColors.Good)
                    }
                    androidx.compose.material3.IconButton(onClick = { scope.launch { repo.removeNumberRule(rule.id); reload() } }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = GfColors.Muted)
                    }
                }
            }
        }
        FlPill("Add a number", onClick = { addNumber = true })

        Spacer(Modifier.height(6.dp))
        Row {
            FlPill("Calls", filled = tab == 0, modifier = Modifier.weight(1f), onClick = { tab = 0 })
            Spacer(Modifier.width(6.dp))
            FlPill("Texts", filled = tab == 1, modifier = Modifier.weight(1f), onClick = { tab = 1 })
            Spacer(Modifier.width(6.dp))
            FlPill("Full log", filled = tab == 2, modifier = Modifier.weight(1f), onClick = { tab = 2 })
        }
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
        when (tab) {
            0 -> {
                val list = calls
                if (list == null) Text("Loading…", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
                else if (list.isEmpty()) FlBlock { Text("No calls logged yet.", color = GfColors.Muted) }
                else list.forEach { row ->
                    FlItem(row.number, (if (row.direction == "missed") "Missed" else row.direction.replaceFirstChar { it.uppercase() }) + (row.durationSec?.let { " · ${it / 60}m ${it % 60}s" } ?: ""), value = whenText(row.startedAt), chevron = false)
                }
            }
            1 -> {
                val list = sms
                if (list == null) Text("Loading…", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
                else if (list.isEmpty()) FlBlock { Text("No texts logged yet.", color = GfColors.Muted) }
                else list.forEach { row -> FlItem(row.number, row.direction.replaceFirstChar { it.uppercase() }, value = whenText(row.sentAt), chevron = false) }
            }
            else -> {
                Text("Every message and website visit this phone has read in a monitored app — not just what Smart Alerts flagged.", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
                val list = full
                if (list == null) Text("Loading…", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
                else if (list.isEmpty()) FlBlock { Text("Nothing logged yet. Turn on \"Monitor calls & messages\" above.", color = GfColors.Muted) }
                else list.forEach { row -> FlItem(row.appName, row.body.take(160), value = whenText(row.occurredAt), chevron = false) }
            }
        }
        SavedOnlyNote()
    }

    if (addNumber) {
        var number by remember { mutableStateOf("") }
        var label by remember { mutableStateOf("") }
        var action by remember { mutableStateOf("block") }
        AlertDialog(
            onDismissRequest = { addNumber = false },
            title = { Text("Add a number") },
            text = {
                Column {
                    OutlinedTextField(value = number, onValueChange = { number = it }, label = { Text("Phone number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Name (optional)") }, singleLine = true)
                    Spacer(Modifier.height(10.dp))
                    Row { FlPill("Block", filled = action == "block", modifier = Modifier.weight(1f), onClick = { action = "block" }); Spacer(Modifier.width(8.dp)); FlPill("Allow", filled = action == "allow", modifier = Modifier.weight(1f), onClick = { action = "allow" }) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = number.trim(); if (n.isNotBlank() && familyId != null) scope.launch { repo.addNumberRule(familyId, child.id, n, label, action); reload() }
                    addNumber = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { addNumber = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── Smart alerts ─────────────────────────

@Composable
internal fun SmartAlertsScreen(child: ChildRow, c: Controls, repo: ParentRepo, save: (JSONObject) -> Unit, onBack: () -> Unit) {
    var rows by remember { mutableStateOf<List<ContentAlertRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<ContentAlertRow?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(child.id) { when (val r = repo.contentAlerts(child.id)) { is ApiResult.Ok -> rows = r.value; is ApiResult.Err -> error = r.message } }

    FlScreen("Smart alerts", onBack) {
        FlBlock {
            Text("Free, keyword-based - not real AI", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            Text("Reads on-screen text in chat, social and AI apps and flags a fixed list of words across self-harm, sexual, drugs, weapons, bullying, illegal-activity and stranger-danger categories. It cannot understand tone or sarcasm, so it will miss things said in a roundabout way and can flag innocent messages too.", color = GfColors.Muted)
        }
        FlSwitchBlock("Smart alerts", "Turn on to flag risky messages with a screengrab.", c.smartAlerts, icon = Icons.Filled.Warning) { save(JSONObject().put("smart_alerts_enabled", it)) }
        Spacer(Modifier.height(6.dp))
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
        val list = rows
        if (list == null && e == null) Text("Loading…", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
        else if (list != null && list.isEmpty()) FlBlock { Text("Nothing flagged yet.", color = GfColors.Muted) }
        list?.forEach { a ->
            val (fg, bg) = riskColors(a.risk)
            FlBlock(onClick = { open = a }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(a.risk.replaceFirstChar { it.uppercase() } + " · " + a.category, color = fg, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(a.appName, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                if (a.snippet.isNotBlank()) Text(a.snippet, color = GfColors.Muted, maxLines = 3)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text(whenText(a.createdAt), color = GfColors.Muted, style = MaterialTheme.typography.bodySmall)
                    if (a.screenshotPath != null) { Spacer(Modifier.width(8.dp)); Icon(Icons.Filled.Visibility, null, tint = GfColors.Muted, modifier = Modifier.height(16.dp)); Text(" Screengrab", color = GfColors.Muted, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        SavedOnlyNote()
    }

    val a = open
    if (a != null) {
        var bitmap by remember(a.id) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
        var shotError by remember(a.id) { mutableStateOf<String?>(null) }
        LaunchedEffect(a.id) {
            val path = a.screenshotPath
            if (path == null) { shotError = "No screengrab was saved for this alert."; return@LaunchedEffect }
            when (val r = repo.alertScreenshot(path)) {
                is ApiResult.Ok -> bitmap = try { BitmapFactory.decodeByteArray(r.value, 0, r.value.size)?.asImageBitmap() } catch (e: Exception) { null }
                is ApiResult.Err -> shotError = r.message
            }
        }
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(a.risk.replaceFirstChar { it.uppercase() } + " · " + a.category) },
            text = {
                Column {
                    if (a.snippet.isNotBlank()) Text(a.snippet, color = GfColors.Ink)
                    Spacer(Modifier.height(10.dp))
                    val b = bitmap
                    val se = shotError
                    when {
                        b != null -> Image(b, contentDescription = "Screengrab", modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillWidth)
                        se != null -> Text(se, color = GfColors.Muted)
                        else -> Text("Loading screengrab…", color = GfColors.Muted)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Close") } },
        )
    }
}

// ───────────────────────── Call recordings ─────────────────────────

@Composable
internal fun CallRecordingsScreen(child: ChildRow, c: Controls, repo: ParentRepo, onBack: () -> Unit) {
    var rows by remember { mutableStateOf<List<CallRecordingRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var playError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(child.id) { when (val r = repo.callRecordings(child.id)) { is ApiResult.Ok -> rows = r.value; is ApiResult.Err -> error = r.message } }

    FlScreen("Call recordings", onBack) {
        FlBlock {
            Text("Best-effort only", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            Text("Android itself has blocked ordinary apps from recording a call's own audio path since Android 10, on most phones. Each recording below is noted honestly: it usually only captures both sides clearly when the phone was on speaker at the time.", color = GfColors.Muted)
        }
        if (!c.recordCalls) Text("Record calls is currently off. Turn it on from Calls & messages.", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
        val e = error ?: playError
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
        val list = rows
        if (list == null && error == null) Text("Loading…", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
        else if (list != null && list.isEmpty()) FlBlock { Text("No recordings yet.", color = GfColors.Muted) }
        list?.forEach { r ->
            FlBlock(onClick = {
                scope.launch {
                    playError = null
                    when (val d = repo.recordingAudio(r.audioPath)) {
                        is ApiResult.Ok -> try {
                            val dir = java.io.File(ctx.cacheDir, "call_audio").also { it.mkdirs() }
                            val f = java.io.File(dir, "${r.id}.m4a"); f.writeBytes(d.value)
                            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                            val i = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "audio/mp4")
                                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            ctx.startActivity(i)
                        } catch (ex: Exception) { playError = "Could not open the recording. Your phone may have no app that plays .m4a audio." }
                        is ApiResult.Err -> playError = d.message
                    }
                }
            }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.number ?: "Unknown number", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                        Text(whenText(r.startedAt) + (r.durationSec?.let { " · ${it / 60}m ${it % 60}s" } ?: ""), color = GfColors.Muted, style = MaterialTheme.typography.bodySmall)
                        if (r.note != null) Text(r.note, color = GfColors.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Filled.Mic, null, tint = GfColors.Muted)
                }
            }
        }
        SavedOnlyNote()
    }
}
