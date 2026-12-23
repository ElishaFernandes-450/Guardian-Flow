package com.guardianflow.parent

import android.app.TimePickerDialog
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.theme.GfColors
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

private fun weeklyJson(list: List<Int>): JSONObject =
    JSONObject().put("weekly_limits", JSONObject().also { o -> DayKeys.forEachIndexed { i, k -> o.put(k, list[i]) } })

// ───────────────────────── bonus time ─────────────────────────

@Composable
internal fun BonusSheet(current: Instant?, onCancel: () -> Unit, onDone: (Int) -> Unit, onRemove: () -> Unit) {
    val left = if (current != null && current.isAfter(Instant.now())) ((current.epochSecond - Instant.now().epochSecond) / 60).toInt().coerceAtLeast(1) else 30
    var mins by remember { mutableIntStateOf(left) }
    FlSheet(
        title = if (current != null && current.isAfter(Instant.now())) "Edit bonus time" else "Add bonus time",
        subtitle = "Extra time starting now, for the next ${durText(mins)}.",
        onCancel = onCancel, onDone = { onDone(mins) },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15 to "15 min", 30 to "30 min", 60 to "1 hr").forEach { (m, t) -> FlPill(t, modifier = Modifier.weight(1f), light = true, onClick = { mins = m }) }
        }
        Stepper(mins, step = 5, min = 5, max = 1440) { mins = it }
        if (current != null && current.isAfter(Instant.now())) FlPill("Remove bonus time", modifier = Modifier.fillMaxWidth(), onClick = onRemove)
    }
}

// ───────────────────────── time limits ─────────────────────────

@Composable
internal fun TimeLimitsScreen(child: ChildRow, c: Controls, save: (JSONObject) -> Unit, onAppLimits: () -> Unit, onBack: () -> Unit) {
    var weekly by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = weekly) { weekly = false }
    if (weekly) {
        WeeklyScreen(c, save) { weekly = false }
        return
    }
    FlScreen("Time limits", onBack) {
        FlSwitchBlock("Daily limit", "Set the total time that ${child.name} can spend on their devices daily", c.dailyEnabled, icon = Icons.Filled.Timer) {
            save(JSONObject().put("daily_limit_enabled", it))
        }
        if (c.dailyEnabled) {
            FlItem("Today", value = durText(c.todayLimit()), icon = Icons.Filled.Today, onClick = { sheet = "today" })
            val same = c.weekly.all { it == c.weekly[0] }
            FlItem("Weekly schedule", icon = Icons.Filled.DateRange, subtitle = if (same) "${durText(c.weekly[0])} every day" else "Different on some days", onClick = { sheet = "every" })
        }
        Spacer(Modifier.height(10.dp))
        FlItem("App limits", icon = Icons.Filled.Block, subtitle = "Block, set time limits or choose unlimited time for individual apps", onClick = onAppLimits)
        Spacer(Modifier.height(10.dp))
        Text(
            "Eligible devices will lock when the daily limit is reached. Calls and apps set to unlimited will still be available.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 6.dp),
        )
        SavedOnlyNote()
    }

    if (sheet == "today") {
        var on by remember { mutableStateOf(c.todayLimit() < 1440) }
        var mins by remember { mutableIntStateOf(c.todayLimit().coerceAtMost(1440)) }
        FlSheet("Today", "Changes made here won't affect the weekly schedule", onCancel = { sheet = null }, onDone = {
            // The family's own timezone, not this parent phone's — this date is compared against the child
            // device's own "today" (also in the family's timezone) to decide whether the override still applies.
            save(JSONObject().put("today_limit_minutes", if (on) mins else 1440).put("today_limit_date", LocalDate.now(FamilyZone.current).toString()))
            sheet = null
        }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Daily limit ${if (on) "ON" else "OFF"}", Modifier.weight(1f), color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                FlSwitch(on) { on = it }
            }
            if (on) Stepper(mins, step = 5, min = 5, max = 1435) { mins = it }
        }
    }
    if (sheet == "every") {
        var mins by remember { mutableIntStateOf(c.weekly[0].coerceIn(5, 1435)) }
        FlSheet("Every day", "Monday to Sunday", onCancel = { sheet = null }, onDone = { save(weeklyJson(List(7) { mins })); sheet = null }) {
            Stepper(mins, step = 5, min = 5, max = 1435) { mins = it }
            FlPill("Edit each day", modifier = Modifier.fillMaxWidth(), onClick = { sheet = null; weekly = true })
        }
    }
}

@Composable
private fun WeeklyScreen(c: Controls, save: (JSONObject) -> Unit, onBack: () -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }
    FlScreen("Weekly schedule", onBack) {
        c.weekly.forEachIndexed { i, m -> FlItem(DayShort[i], value = durText(m), onClick = { editing = i }) }
        Spacer(Modifier.height(8.dp))
        SavedOnlyNote()
    }
    val e = editing
    if (e != null) {
        var mins by remember(e) { mutableIntStateOf(c.weekly[e].coerceIn(5, 1435)) }
        var all by remember(e) { mutableStateOf(false) }
        FlSheet(DayLong[e], onCancel = { editing = null }, onDone = {
            save(weeklyJson(if (all) List(7) { mins } else c.weekly.mapIndexed { i, v -> if (i == e) mins else v }))
            editing = null
        }) {
            Stepper(mins, step = 5, min = 5, max = 1435) { mins = it }
            FlCheckRow("Apply to all days of the week", all) { all = it }
        }
    }
}

// ───────────────────────── app limits ─────────────────────────

@Composable
internal fun AppLimitsScreen(child: ChildRow, familyId: String, repo: ParentRepo, usage: List<UsageApp>, focus: String? = null, onBack: () -> Unit) {
    var apps by remember(child.id) { mutableStateOf<List<InstApp>?>(null) }
    var rules by remember(child.id) { mutableStateOf<List<AppRule>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var sort by remember { mutableStateOf("name") }
    var reverse by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("none") }
    var sortMenu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<InstApp?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var usageL by remember(child.id) { mutableStateOf(usage) }
    var blockedCats by remember(child.id) { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(child.id, reload) {
        val u = repo.usageForDay(child.id, LocalDate.now(FamilyZone.current)); if (u is ApiResult.Ok) usageL = u.value
        val a = repo.installedApps(child.id); if (a is ApiResult.Ok) apps = a.value else error = (a as? ApiResult.Err)?.message
        val r = repo.appRules(child.id); if (r is ApiResult.Ok) rules = r.value
        val c = repo.controls(child.id); if (c is ApiResult.Ok) blockedCats = c.value?.blockedCategories ?: emptyList()
    }
    var focusDone by remember(focus) { mutableStateOf(false) }
    LaunchedEffect(apps, focus) {
        val l = apps
        if (focus != null && !focusDone && l != null) { focusDone = true; picked = l.firstOrNull { it.packageId == focus } }
    }
    fun secs(a: InstApp) = usageL.firstOrNull { it.name == a.name }?.seconds ?: 0
    fun ruleOf(a: InstApp) = rules.firstOrNull { it.packageId == a.packageId }
    val list = (apps ?: emptyList()).filter { a ->
        val r = ruleOf(a)
        when (filter) { "blocked" -> r?.rule == "block"; "limits" -> r?.rule == "limit"; "unlimited" -> r?.rule == "allow"; else -> true }
    }.let { l ->
        val sorted = when (sort) {
            "time" -> l.sortedByDescending { secs(it) }
            "recent" -> l.sortedByDescending { it.firstSeen ?: Instant.EPOCH }
            else -> l.sortedBy { it.name.lowercase() }
        }
        if (reverse) sorted.reversed() else sorted
    }

    FlScreen("App limits", onBack) {
        Text("Block by category", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
        Text("Blocks every app of that kind at once, old or new. An app you've separately allowed or limited stays that way.", color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
        AppCategories.ALL.forEach { (key, label) ->
            val on = key in blockedCats
            FlSwitchBlock(label, null, on) { checked ->
                val next = if (checked) blockedCats + key else blockedCats - key
                blockedCats = next
                scope.launch { repo.setBlockedCategories(child.id, next) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Box {
                FlPill(when (sort) { "time" -> "Time spent"; "recent" -> "Recently installed"; else -> "Name" }, light = true, onClick = { sortMenu = true })
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    listOf("time" to "Time spent", "name" to "Name", "recent" to "Recently installed").forEach { (k, t) ->
                        DropdownMenuItem(text = { Text(t) }, onClick = { sort = k; sortMenu = false })
                    }
                    DropdownMenuItem(text = { Text(if (reverse) "Reverse order ✓" else "Reverse order") }, onClick = { reverse = !reverse; sortMenu = false })
                }
            }
            Box {
                FlPill(when (filter) { "blocked" -> "Blocked"; "limits" -> "With limits"; "unlimited" -> "Unlimited time"; else -> "Filter" }, light = true, onClick = { filterMenu = true })
                DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                    listOf("none" to "No filter", "blocked" to "Blocked", "limits" to "With limits", "unlimited" to "Unlimited time").forEach { (k, t) ->
                        DropdownMenuItem(text = { Text(t) }, onClick = { filter = k; filterMenu = false })
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        val err = error
        if (err != null) Text(err, color = GfColors.Bad)
        if (apps == null && err == null) Text("Loading…", color = GfColors.Muted)
        if (apps != null && list.isEmpty()) {
            FlBlock { Text(if (apps!!.isEmpty()) "No apps yet. On the child's phone, open Guardian Flow Kids, tap the three dots (⋮) and tap Refresh. The Kids app must be version 0.7.0 or newer." else "No apps match this filter.", color = GfColors.Muted) }
        }
        list.forEach { a ->
            val r = ruleOf(a)
            val note = when (r?.rule) { "block" -> "Blocked"; "limit" -> "Limit ${durText(r?.minutes ?: 0)}"; "allow" -> "Unlimited time"; else -> null }
            FlBlock(onClick = { picked = a }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(repo, familyId, child.id, a.packageId, a.name, 44.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.name, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal))
                        Text(durText(secs(a) / 60) + (if (note != null) " · $note" else ""), color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SavedOnlyNote()
    }

    val p = picked
    if (p != null) {
        val r = ruleOf(p)
        var allowed by remember(p.packageId) { mutableStateOf(r?.rule != "block") }
        var mode by remember(p.packageId) { mutableStateOf(when (r?.rule) { "limit" -> "limit"; "allow" -> "allow"; else -> "off" }) }
        var mins by remember(p.packageId) { mutableIntStateOf((r?.minutes ?: 30).coerceIn(1, 1440)) }
        FlSheet(p.name, onCancel = { picked = null }, onDone = {
            val rule = if (!allowed) "block" else when (mode) { "limit" -> "limit"; "allow" -> "allow"; else -> null }
            picked = null
            scope.launch {
                val res = repo.setAppRule(familyId, child.id, p, rule, mins)
                error = (res as? ApiResult.Err)?.message
                reload += 1
            }
        }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(repo, familyId, child.id, p.packageId, p.name, 48.dp)
                Spacer(Modifier.width(14.dp))
                Text(p.name, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Allowed", Modifier.weight(1f), color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                FlSwitch(allowed) { allowed = it }
            }
            if (allowed) {
                FlRadioBlock("App limit off", "Device limits will still apply", mode == "off") { mode = "off" }
                FlRadioBlock("Set limit", durText(mins) + " a day", mode == "limit") { mode = "limit" }
                if (mode == "limit") Stepper(mins, step = 5, min = 5, max = 1440) { mins = it }
                FlRadioBlock("Unlimited time", "Not stopped by the daily limit", mode == "allow") { mode = "allow" }
            }
        }
    }
}

// ───────────────────────── schedules ─────────────────────────

internal fun pickRange(ctx: Context, start: String, end: String, onDone: (String, String) -> Unit) {
    fun parse(t: String): Pair<Int, Int> = t.split(":").let { it[0].toInt() to it[1].toInt() }
    fun fmt(h: Int, m: Int) = "%02d:%02d".format(h, m)
    val (sh, sm) = parse(start)
    val d1 = TimePickerDialog(ctx, { _, h, m ->
        val (eh, em) = parse(end)
        val d2 = TimePickerDialog(ctx, { _, h2, m2 -> onDone(fmt(h, m), fmt(h2, m2)) }, eh, em, true)
        d2.setTitle("End time"); d2.show()
    }, sh, sm, true)
    d1.setTitle("Start time"); d1.show()
}

@Composable
internal fun SchedulesScreen(child: ChildRow, c: Controls, save: (JSONObject) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    FlScreen("Schedules", onBack) {
        FlSwitchBlock("Downtime", "Help ${child.name} sleep by limiting access on their devices at night", c.downtimeEnabled, icon = Icons.Filled.Bedtime) {
            save(JSONObject().put("downtime_enabled", it))
        }
        if (c.downtimeEnabled) {
            val pick = { pickRange(ctx, c.downtimeStart, c.downtimeEnd) { s, e -> save(JSONObject().put("downtime_start", s).put("downtime_end", e)) } }
            FlItem("Tonight", icon = Icons.Filled.Schedule, value = "${c.downtimeStart}–${c.downtimeEnd}", onClick = pick)
            FlItem("Weekly schedule", icon = Icons.Filled.DateRange, subtitle = "Every night, ${c.downtimeStart}–${c.downtimeEnd}", onClick = pick)
        }
        Spacer(Modifier.height(8.dp))
        FlSwitchBlock("School time", "Minimise distractions on ${child.name}'s devices during class", c.schoolEnabled, icon = Icons.Filled.School) {
            save(JSONObject().put("school_enabled", it))
        }
        if (c.schoolEnabled) {
            val pick = { pickRange(ctx, c.schoolStart, c.schoolEnd) { s, e -> save(JSONObject().put("school_start", s).put("school_end", e)) } }
            FlItem("Today", icon = Icons.Filled.Schedule, value = "${c.schoolStart}–${c.schoolEnd}", onClick = pick)
            FlItem("Weekly schedule", icon = Icons.Filled.DateRange, subtitle = "Monday–Friday, ${c.schoolStart}–${c.schoolEnd}", onClick = pick)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Eligible devices will be locked during downtime and silenced during school time. Calls will still be available.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 6.dp),
        )
        SavedOnlyNote()
    }
}

// ───────────────────────── web and search ─────────────────────────

@Composable
internal fun WebSearchScreen(child: ChildRow, c: Controls, save: (JSONObject) -> Unit, onBack: () -> Unit) {
    var addWord by remember { mutableStateOf(false) }
    FlScreen("Web and search", onBack) {
        Text("Choose which sites ${child.name} can visit.", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
        FlRadioBlock("Allow all sites", null, c.webFilter == "allow_all") { save(JSONObject().put("web_filter", "allow_all")) }
        FlRadioBlock("Try to block explicit sites", "No filter is perfect, but this should help hide sexually explicit sites", c.webFilter == "explicit") { save(JSONObject().put("web_filter", "explicit")) }
        FlRadioBlock("Only allow approved sites", "You make your own list of approved sites", c.webFilter == "approved_only") { save(JSONObject().put("web_filter", "approved_only")) }
        Text(
            "On top of whichever of these you pick, a free built-in safety check (self-harm, weapons, cracked/pirated software, and so on) always runs, on every site.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(6.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text("SafeSearch", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(6.dp))
        FlRadioBlock("Filter", "Helps filter out explicit images, text and links", c.safesearch == "filter") { save(JSONObject().put("safesearch", "filter")) }
        FlRadioBlock("Blur", "Helps blur explicit images, but explicit text and links may show", c.safesearch == "blur") { save(JSONObject().put("safesearch", "blur")) }
        FlRadioBlock("Off", "Shows all relevant results, even if they're explicit", c.safesearch == "off") { save(JSONObject().put("safesearch", "off")) }
        Spacer(Modifier.height(10.dp))
        Text("Blocked words", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(6.dp))
        Text(
            "On top of a small built-in list of common profanity, add your own words or phrases here. They're checked in chats (when Smart Alerts is on) and in website addresses and searches - always, in every mode above.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(6.dp),
        )
        c.blockedWords.forEachIndexed { i, w ->
            FlBlock {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(w, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { save(JSONObject().put("blocked_words", JSONArray().also { a -> c.blockedWords.filterIndexed { j, _ -> j != i }.forEach { a.put(it) } })) }) {
                        Text("Remove", color = GfColors.Bad)
                    }
                }
            }
        }
        if (c.blockedWords.size < 50) FlPill("Add a word", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { addWord = true })
        Spacer(Modifier.height(8.dp))
        SavedOnlyNote()
    }
    if (addWord) {
        var word by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addWord = false },
            title = { Text("Add a blocked word") },
            text = { OutlinedTextField(value = word, onValueChange = { word = it.take(40) }, singleLine = true, label = { Text("Word or short phrase") }) },
            confirmButton = {
                TextButton(enabled = word.isNotBlank(), onClick = {
                    save(JSONObject().put("blocked_words", JSONArray().also { a -> (c.blockedWords + word.trim().lowercase()).distinct().forEach { a.put(it) } }))
                    addWord = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { addWord = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── device settings ─────────────────────────

@Composable
internal fun DeviceSettingsScreen(
    child: ChildRow, device: DeviceRow, c: Controls, repo: ParentRepo, save: (JSONObject) -> Unit,
    onActivity: () -> Unit, onChanged: () -> Unit, onBack: () -> Unit,
) {
    var rename by remember { mutableStateOf(false) }
    var lockSheet by remember { mutableStateOf(false) }
    var confirmUnlink by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val online = device.lastSeen != null && java.time.Duration.between(device.lastSeen, Instant.now()).toMinutes() < 25
    FlScreen("Device settings", onBack) {
        FlBlock {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(38.dp).height(66.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF2B2F3A)))
                Spacer(Modifier.width(20.dp))
                Column {
                    Text(device.name, color = GfColors.Ink, style = MaterialTheme.typography.titleLarge)
                    Text(
                        (if (device.battery != null) "${device.battery}% · " else "") + (if (online) "Online now" else "Last seen ${agoText(device.lastSeen)}"),
                        color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            FlPill("Edit device name", modifier = Modifier.fillMaxWidth(), onClick = { rename = true })
        }
        FlItem("Activity", icon = Icons.Filled.BarChart, subtitle = "Apps and screen time for ${child.name}", onClick = onActivity)
        FlItem("Lock screen settings", icon = Icons.Filled.Lock, subtitle = if (c.lockMode == "emergency_only") "Emergency calling only" else "Unlimited-time apps", onClick = { lockSheet = true })
        Spacer(Modifier.height(8.dp))
        FlPill("Unlink this phone", modifier = Modifier.fillMaxWidth(), danger = true, onClick = { confirmUnlink = true })
        val e = error
        if (e != null) Text(e, color = GfColors.Bad)
        Spacer(Modifier.height(6.dp))
        Text(
            "Other phone controls (adding users, developer options, date and time, reset) need special device-owner access that this app does not have, so they are not shown.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 6.dp),
        )
        SavedOnlyNote()
    }

    if (rename) {
        var name by remember { mutableStateOf(device.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text("Device name") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(60) }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    rename = false
                    scope.launch {
                        val r = repo.renameDevice(device.id, name)
                        error = (r as? ApiResult.Err)?.message
                        onChanged()
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { rename = false }) { Text("Cancel") } },
        )
    }
    if (lockSheet) {
        var mode by remember { mutableStateOf(c.lockMode) }
        FlSheet("Lock screen settings", "Choose what ${child.name} can use when the device is locked", onCancel = { lockSheet = false }, onDone = {
            save(JSONObject().put("lock_mode", mode)); lockSheet = false
        }) {
            FlRadioBlock("Emergency calling only", "${child.name} will only have access to the phone dial in case they need to contact you", mode == "emergency_only") { mode = "emergency_only" }
            FlRadioBlock("Unlimited-time apps", "${child.name} will be able to use apps that you set as unlimited", mode == "unlimited_apps") { mode = "unlimited_apps" }
        }
    }
    if (confirmUnlink) {
        AlertDialog(
            onDismissRequest = { confirmUnlink = false },
            title = { Text("Unlink this phone?") },
            text = { Text("${child.name}'s phone will stop being linked. You can link it again with a new code.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnlink = false
                    scope.launch {
                        val r = repo.revoke(device.id)
                        if (r is ApiResult.Err) error = r.message else { onChanged(); onBack() }
                    }
                }) { Text("Unlink", color = GfColors.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmUnlink = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── location tab ─────────────────────────

@Composable
internal fun LocationTab(child: ChildRow?, repo: ParentRepo, data: AppData) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var loc by remember(child?.id) { mutableStateOf<LocPoint?>(null) }
    var loaded by remember(child?.id) { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var zones by remember(child?.id) { mutableStateOf<List<ParentRepo.Geofence>>(emptyList()) }
    var addZone by remember { mutableStateOf(false) }
    LaunchedEffect(child?.id, data.tick, reload) {
        val id = child?.id
        if (id != null) { loc = (repo.latestLocation(id) as? ApiResult.Ok)?.value; loaded = true }
        val fam = data.me?.familyId
        if (fam != null) zones = (repo.geofences(fam) as? ApiResult.Ok)?.value ?: emptyList()
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (child == null) {
            FlBlock { Text("Add a child first.", color = GfColors.Muted) }
        } else {
            FlSwitchBlock("Location sharing", "When on, ${child.name}'s phone must keep Location (GPS) switched on and shares where it is with you.", child.locationSharing, icon = Icons.Filled.LocationOn) { on ->
                scope.launch {
                    val r = repo.setLocationSharing(child.id, on)
                    error = (r as? ApiResult.Err)?.message
                    data.refresh(repo)
                }
            }
            val e = error
            if (e != null) Text(e, color = GfColors.Bad)
            if (!child.locationSharing) {
                FlBlock { Text("Location sharing is off. Switch it on above. ${child.name} is told on the Kids app, and the phone must keep GPS on.", color = GfColors.Muted) }
            } else {
                val l = loc
                FlBlock {
                    Text("Last known place", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    if (!loaded) Text("Loading…", color = GfColors.Muted)
                    else if (l == null) Text("No location yet. The phone sends it every few minutes once Location is on and set to \"Allow all the time\". The Kids app must be version 0.7.0 or newer.", color = GfColors.Muted)
                    else {
                        Text("%.5f, %.5f".format(l.lat, l.lng), color = GfColors.Ink, style = MaterialTheme.typography.titleLarge)
                        Text(
                            agoText(l.recordedAt) + (if (l.accuracyM != null) " · accurate to about ${l.accuracyM.toInt()} m" else ""),
                            color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(12.dp))
                        FlPill("Open in Maps", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                            val label = android.net.Uri.encode(child.name)
                            try {
                                ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:${l.lat},${l.lng}?q=${l.lat},${l.lng}($label)")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (ex: Exception) { error = "No maps app was found on this phone." }
                        })
                    }
                    Spacer(Modifier.height(8.dp))
                    FlPill("Refresh", modifier = Modifier.fillMaxWidth(), light = true, onClick = { reload += 1 })
                }
                Text(
                    "The map opens in your own Maps app, so ${child.name}'s position is not sent to anyone else.",
                    color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(6.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text("Safe zones", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(6.dp))
                Text(
                    "Get told when ${child.name} arrives at or leaves a place, like home or school.",
                    color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(6.dp),
                )
                zones.forEach { z ->
                    FlBlock {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(z.name, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                                Text("${z.radiusM} m radius" + (if (z.childId == null) " · every child" else ""), color = GfColors.Muted, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { scope.launch { repo.deleteGeofence(z.id); reload += 1 } }) { Text("Remove", color = GfColors.Bad) }
                        }
                    }
                }
                if (l != null) {
                    FlPill("Add this place as a safe zone", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { addZone = true })
                } else {
                    FlBlock { Text("A safe zone is centred on ${child.name}'s last known place above - wait for one to come in first.", color = GfColors.Muted) }
                }
            }
        }
    }
    if (addZone) {
        val l = loc
        var name by remember { mutableStateOf("") }
        var radius by remember { mutableIntStateOf(200) }
        AlertDialog(
            onDismissRequest = { addZone = false },
            title = { Text("Add a safe zone") },
            text = {
                Column {
                    Text("Centred on ${child?.name ?: "this child"}'s last known place.", color = GfColors.Muted, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name, like \"Home\" or \"School\"") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("Radius: $radius m", color = GfColors.Ink)
                    Stepper(radius, step = 50, min = 50, max = 2000) { radius = it }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && l != null, onClick = {
                    val fam = data.me?.familyId; val cid = child?.id; val point = l
                    if (fam != null && cid != null && point != null) {
                        scope.launch { repo.addGeofence(fam, cid, name.trim(), point.lat, point.lng, radius); reload += 1 }
                    }
                    addZone = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { addZone = false }) { Text("Cancel") } },
        )
    }
}
