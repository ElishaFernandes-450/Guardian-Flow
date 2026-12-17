package com.guardianflow.parent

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.ui.GfCard
import com.guardianflow.core.ui.GfLogo
import com.guardianflow.core.ui.PrimaryButton
import com.guardianflow.core.ui.ScreenTitle
import com.guardianflow.core.ui.SecondaryButton
import com.guardianflow.core.ui.StatusPill
import com.guardianflow.core.ui.Tone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

internal enum class Tab { ScreenTime, Controls, Settings }

private val AvatarColors = listOf(Color(0xFF1764E8), Color(0xFF0FB5C8), Color(0xFF7A5AF8), Color(0xFFE5484D), Color(0xFFF5A524))
private val NavBg = Color(0xFFF3F7FF)
private val NavPill = Color(0xFFBBD3FF)

private fun <T> ApiResult<T>.orNull(): T? = when (this) { is ApiResult.Ok -> value; is ApiResult.Err -> null }

internal fun minutesText(seconds: Int): String {
    val m = seconds / 60
    val h = m / 60
    return when {
        seconds in 1..59 -> "Under 1 min"
        h == 0 -> "$m min"
        m % 60 == 0 -> "$h h"
        else -> "$h h ${m % 60} min"
    }
}

internal fun agoText(t: Instant?): String {
    if (t == null) return "never"
    val s = Duration.between(t, Instant.now()).seconds.coerceAtLeast(0)
    return when {
        s < 90 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> "${s / 3600} h ago"
        else -> "${s / 86400} days ago"
    }
}

private fun isOnline(t: Instant?) = t != null && Duration.between(t, Instant.now()).toMinutes() < 25

// ───────────────────────── home ─────────────────────────

@Composable
internal fun HomeScreen(
    data: AppData, repo: ParentRepo, serverHost: String, tabIndex: Int, onTabIndex: (Int) -> Unit,
    onAddChild: () -> Unit, onAddPhone: (ChildRow) -> Unit, onApprove: (DeviceRow, String) -> Unit,
    onOpen: (String) -> Unit, onSignedOut: () -> Unit,
) {
    val tab = Tab.values()[tabIndex.coerceIn(0, Tab.values().size - 1)]
    var selected by remember { mutableIntStateOf(0) }
    var showNotices by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val kids = data.children
    val idx = selected.coerceIn(0, (kids.size - 1).coerceAtLeast(0))
    val child = kids.getOrNull(idx)

    // Keep the screen fresh while it is open.
    LaunchedEffect(Unit) {
        while (true) {
            delay(15000)
            if (!data.refresh(repo)) { onSignedOut(); break }
        }
    }

    val recent = data.notices.count { it.createdAt != null && Duration.between(it.createdAt, Instant.now()).toHours() < 24 }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(kids, idx, recent, onPick = { selected = it }, onAdd = onAddChild, onBell = { showNotices = true })
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.ScreenTime ->
                    if (child == null) EmptyHome(data.loaded, data.error, onAddChild)
                    else ScreenTimeTab(child, data, repo, onAddPhone, onApprove)
                Tab.Controls -> ControlsTab(child, data, repo, onAddChild, onAddPhone, onOpen) { selected = 0 }
                Tab.Settings -> SettingsTab(data, repo, serverHost, onRefresh = { scope.launch { if (!data.refresh(repo)) onSignedOut() } }, onSignedOut = onSignedOut)
            }
        }
        BottomNav(tab) { onTabIndex(it.ordinal) }
    }

    if (showNotices) {
        AlertDialog(
            onDismissRequest = { showNotices = false },
            title = { Text("Alerts") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (data.notices.isEmpty()) Text("Nothing yet.")
                    data.notices.forEach { n ->
                        Column {
                            Text(n.title, fontWeight = FontWeight.SemiBold)
                            if (n.body.isNotBlank()) Text(n.body, style = MaterialTheme.typography.bodyMedium)
                            Text(agoText(n.createdAt), style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showNotices = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun EmptyHome(loaded: Boolean, error: String?, onAdd: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        GfLogo(150.dp)
        Spacer(Modifier.height(16.dp))
        if (!loaded) {
            Text("Loading…", color = GfColors.Muted)
        } else {
            ScreenTitle("No children yet", "Add your first child, then link their phone.")
            if (error != null) { Spacer(Modifier.height(8.dp)); Text(error, color = GfColors.Bad) }
            Spacer(Modifier.height(16.dp))
            PrimaryButton("Add a child", onClick = onAdd)
        }
    }
}

// ───────────── top bar ─────────────

@Composable
internal fun Avatar(name: String, color: Color, size: Dp = 34.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp)
    }
}

@Composable
private fun TopBar(kids: List<ChildRow>, idx: Int, alertCount: Int, onPick: (Int) -> Unit, onAdd: () -> Unit, onBell: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = kids.getOrNull(idx)?.name ?: "Guardian Flow Parents"
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Color.White).clickable { open = true }.padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(name, AvatarColors[idx % AvatarColors.size])
                Spacer(Modifier.width(10.dp))
                Text(name, style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
                Spacer(Modifier.width(4.dp))
                Text("▾", color = GfColors.Muted)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                kids.forEachIndexed { i, k -> DropdownMenuItem(text = { Text(k.name) }, onClick = { open = false; onPick(i) }) }
                DropdownMenuItem(text = { Text("Add a child") }, onClick = { open = false; onAdd() })
            }
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.clip(CircleShape).clickable(onClick = onBell).padding(8.dp)) {
            Icon(Icons.Filled.Notifications, contentDescription = "Alerts", tint = GfColors.Ink, modifier = Modifier.size(26.dp))
            if (alertCount > 0) {
                Box(Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(GfColors.Bad), contentAlignment = Alignment.Center) {
                    Text("$alertCount", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ───────────── bottom nav ─────────────

@Composable
private fun BottomNav(current: Tab, onTab: (Tab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(NavBg).navigationBarsPadding().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        NavItem("Screen time", current == Tab.ScreenTime, { onTab(Tab.ScreenTime) }) { c -> BarsIcon(c) }
        NavItem("Controls", current == Tab.Controls, { onTab(Tab.Controls) }) { c -> Icon(Icons.Filled.Person, null, tint = c, modifier = Modifier.size(24.dp)) }
        NavItem("Settings", current == Tab.Settings, { onTab(Tab.Settings) }) { c -> Icon(Icons.Filled.Settings, null, tint = c, modifier = Modifier.size(24.dp)) }
    }
}

@Composable
private fun NavItem(label: String, selected: Boolean, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val c = if (selected) GfColors.Navy else GfColors.Muted
    Column(Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.width(64.dp).height(32.dp).clip(RoundedCornerShape(50)).background(if (selected) NavPill else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { icon(c) }
        Spacer(Modifier.height(2.dp))
        Text(label, color = c, style = MaterialTheme.typography.bodySmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun BarsIcon(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val w = size.width / 5f
        listOf(0.45f, 0.9f, 0.65f).forEachIndexed { i, h ->
            drawRoundRect(color = color, topLeft = Offset(i * 2 * w, size.height * (1 - h)), size = Size(w * 1.2f, size.height * h), cornerRadius = CornerRadius(3f, 3f))
        }
    }
}

// ───────────── screen time tab ─────────────

@Composable
private fun ScreenTimeTab(child: ChildRow, data: AppData, repo: ParentRepo, onAddPhone: (ChildRow) -> Unit, onApprove: (DeviceRow, String) -> Unit) {
    val devices = data.devices.filter { it.childId == child.id }
    val device = devices.firstOrNull { it.isActive } ?: devices.firstOrNull { it.isPending }
    var apps by remember(child.id, data.tick) { mutableStateOf<List<UsageApp>?>(null) }
    LaunchedEffect(child.id, data.tick) { apps = repo.usageForDay(child.id, LocalDate.now()).orNull() }
    var showLimit by remember { mutableStateOf(false) }
    var confirmUnlink by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val total = apps?.sumOf { it.seconds } ?: 0

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        com.guardianflow.core.ui.GfGradientCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (apps == null) "…" else if (total == 0) "No data yet" else minutesText(total),
                        fontSize = if (total == 0) 24.sp else 34.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    )
                    Text(
                        if (total == 0) "The phone sends usage about every 15 minutes." else "Time spent today",
                        style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (apps ?: emptyList()).take(3).forEachIndexed { i, a ->
                        Column(
                            Modifier.width(44.dp).height(if (i == 1) 100.dp else 84.dp).clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = 0.22f)),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) { Avatar(a.name, AvatarColors[(i + 2) % AvatarColors.size], 32.dp) }
                    }
                }
            }
        }

        GfCard {
            if (device == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(34.dp).height(58.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFB9C3D6)))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("No phone linked", style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                        Text("Link ${child.name}'s phone to start.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
                    }
                }
                Spacer(Modifier.height(14.dp))
                PrimaryButton("Link a phone", onClick = { onAddPhone(child) })
            } else if (device.isPending) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(34.dp).height(58.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2F3A)))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(device.name, style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                        Text(if (device.approved) "Approved. Waiting for the phone to confirm." else "Waiting for your approval", color = GfColors.Warn, style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (!device.approved) {
                    Spacer(Modifier.height(14.dp))
                    PrimaryButton("Approve this phone", onClick = { onApprove(device, child.name) })
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(34.dp).height(58.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2F3A)))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(device.name, style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                        val online = isOnline(device.lastSeen)
                        Text(
                            if (online) "Online" else "Last seen ${agoText(device.lastSeen)}",
                            color = if (online) GfColors.Good else GfColors.Warn, style = MaterialTheme.typography.titleMedium,
                        )
                        if (device.battery != null) Text("Battery ${device.battery}%", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
                    }
                    when (device.switchesOk) {
                        true -> StatusPill("All set", Tone.Good)
                        false -> StatusPill("Needs attention", Tone.Warn)
                        null -> {}
                    }
                }
                if (device.switchesOk == false) {
                    Spacer(Modifier.height(8.dp))
                    Text("One or more switches are off on the phone. Ask ${child.name} to open Guardian Flow Kids.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink)
                }
                Spacer(Modifier.height(14.dp))
                SecondaryButton("Unlink this phone", onClick = { confirmUnlink = true })
            }
            val ae = actionError
            if (ae != null) { Spacer(Modifier.height(8.dp)); Text(ae, color = GfColors.Bad, style = MaterialTheme.typography.bodyMedium) }
        }

        GfCard {
            SettingRow(
                Icons.Filled.Refresh, "Daily time limit",
                if (child.dailyLimitMinutes == null) "No limit set" else minutesText(child.dailyLimitMinutes * 60),
            ) { showLimit = true }
            Spacer(Modifier.height(4.dp))
            Text(
                "Saved safely. The child phone will start enforcing limits in a later version.",
                style = MaterialTheme.typography.bodySmall, color = GfColors.Muted, modifier = Modifier.padding(start = 58.dp, bottom = 6.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
    }

    if (showLimit) LimitDialog(child, onClose = { showLimit = false }, onSave = { minutes ->
        scope.launch {
            val r = repo.setDailyLimit(child.id, minutes)
            if (r is ApiResult.Err) actionError = r.message else { actionError = null; data.refresh(repo) }
        }
        showLimit = false
    })

    if (confirmUnlink && device != null) {
        AlertDialog(
            onDismissRequest = { confirmUnlink = false },
            title = { Text("Unlink this phone?") },
            text = { Text("${child.name}'s phone will stop being linked. You can link it again with a new code.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnlink = false
                    scope.launch {
                        val r = repo.revoke(device.id)
                        if (r is ApiResult.Err) actionError = r.message else { actionError = null; data.refresh(repo) }
                    }
                }) { Text("Unlink", color = GfColors.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmUnlink = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LimitDialog(child: ChildRow, onClose: () -> Unit, onSave: (Int?) -> Unit) {
    var text by remember { mutableStateOf(child.dailyLimitMinutes?.toString() ?: "") }
    val minutes = text.toIntOrNull()
    val valid = minutes != null && minutes in 0..1440
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Daily limit for ${child.name}") },
        text = {
            Column {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.filter { c -> c.isDigit() }.take(4) }, singleLine = true,
                    label = { Text("Minutes per day") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Spacer(Modifier.height(6.dp))
                Text("Between 0 and 1440 minutes.", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onSave(minutes) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (child.dailyLimitMinutes != null) TextButton(onClick = { onSave(null) }) { Text("Remove limit") }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
    )
}

@Composable
internal fun SettingRow(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(GfColors.SoftBlue), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = GfColors.Primary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
        }
        Icon(Icons.Filled.KeyboardArrowRight, null, tint = GfColors.Muted)
    }
}

// ───────────── controls tab ─────────────

@Composable
private fun ControlsTab(
    child: ChildRow?, data: AppData, repo: ParentRepo, onAddChild: () -> Unit, onAddPhone: (ChildRow) -> Unit,
    onOpen: (String) -> Unit, onChildDeleted: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (child != null) {
            GfCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(child.name, AvatarColors[0], 84.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(child.name, style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                    Text(data.me?.familyName ?: "", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
                }
            }
            GfCard {
                SettingRow(Icons.Filled.Phone, "Apps and screen time", "This week and today's most used apps") { onOpen(child.id) }
                SettingRow(Icons.Filled.Add, "Link another phone", "Make a one-time code and approve it") { onAddPhone(child) }
            }
        }
        GfCard { SettingRow(Icons.Filled.Add, "Add a child", "Create another profile") { onAddChild() } }
        if (child != null) {
            com.guardianflow.core.ui.DangerButton(if (deleting) "Deleting…" else "Delete ${child.name}", enabled = !deleting, onClick = { confirmDelete = true })
            val de = deleteError
            if (de != null) Text(de, color = GfColors.Bad, style = MaterialTheme.typography.bodyMedium)
        }
        GfCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Info, null, tint = GfColors.Primary)
                Spacer(Modifier.width(12.dp))
                Text("Coming next: Bonus time, Lock, app limits, schedules and location. They are not switched on yet.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            }
        }
    }
    if (confirmDelete && child != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${child.name}?") },
            text = { Text("This removes ${child.name}, any linked phone and the saved screen-time records. It cannot be undone. It works even if no phone is linked.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false; deleting = true; deleteError = null
                    scope.launch {
                        val r = repo.deleteChild(child.id)
                        if (r is ApiResult.Err) deleteError = r.message else { data.refresh(repo); onChildDeleted() }
                        deleting = false
                    }
                }) { Text("Delete", color = GfColors.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

// ───────────── settings tab ─────────────

@Composable
private fun SettingsTab(data: AppData, repo: ParentRepo, serverHost: String, onRefresh: () -> Unit, onSignedOut: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    var deleteAccount by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var delError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val me = data.me
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GfLogo(48.dp)
            Spacer(Modifier.width(12.dp))
            Text("Settings", style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy)
        }
        GfCard { SettingRow(Icons.Filled.Person, me?.email ?: "Signed in", "${me?.familyName ?: ""} · ${me?.role ?: ""}".trim(' ', '·')) {} }
        GfCard { SettingRow(Icons.Filled.Refresh, "Refresh now", "Reload children and phones") { onRefresh() } }
        GfCard { SettingRow(Icons.Filled.Info, "About this version", "Guardian Flow Parents 0.4.0 · server $serverHost") {} }
        GfCard { SettingRow(Icons.Filled.Lock, "Privacy promise", "Children are always told what you can see. Nothing is hidden from them.") {} }
        GfCard { SettingRow(Icons.Filled.Warning, "Honest limits", "No app can promise to be unbreakable. It works differently on different phones.") {} }
        SecondaryButton("Sign out", onClick = { confirm = true })
        com.guardianflow.core.ui.DangerButton("Delete my account", onClick = { typed = ""; delError = null; deleteAccount = true })
        Spacer(Modifier.height(8.dp))
    }
    if (deleteAccount) {
        AlertDialog(
            onDismissRequest = { if (!busy) deleteAccount = false },
            title = { Text("Delete your account?") },
            text = {
                Column {
                    Text("This permanently deletes your account, your family, your children and their records. It cannot be undone. Type your email to confirm.")
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(value = typed, onValueChange = { typed = it.take(120) }, singleLine = true, label = { Text("Your email") })
                    val e = delError
                    if (e != null) { Spacer(Modifier.height(8.dp)); Text(e, color = GfColors.Bad, style = MaterialTheme.typography.bodyMedium) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && typed.trim().isNotEmpty(), onClick = {
                    busy = true; delError = null
                    scope.launch {
                        val r = repo.deleteAccount(typed)
                        busy = false
                        if (r is ApiResult.Err) delError = r.message else { deleteAccount = false; onSignedOut() }
                    }
                }) { Text(if (busy) "Deleting…" else "Delete forever", color = GfColors.Bad) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { deleteAccount = false }) { Text("Cancel") } },
        )
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Sign out?") },
            text = { Text("You can sign in again any time. Linked phones keep working.") },
            confirmButton = { TextButton(onClick = { confirm = false; onSignedOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

// ───────────── detail ─────────────

@Composable
internal fun BackRow(onBack: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onBack).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = GfColors.Primary)
        Spacer(Modifier.size(6.dp))
        Text("Back", color = GfColors.Primary, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun DetailScreen(child: ChildRow, data: AppData, repo: ParentRepo, onBack: () -> Unit) {
    val today = LocalDate.now()
    var week by remember(child.id, data.tick) { mutableStateOf<List<DayTotal>?>(null) }
    var apps by remember(child.id, data.tick) { mutableStateOf<List<UsageApp>?>(null) }
    LaunchedEffect(child.id, data.tick) {
        week = repo.usageWeek(child.id, today).orNull()
        apps = repo.usageForDay(child.id, today).orNull()
    }
    val devices = data.devices.filter { it.childId == child.id }
    Column(
        Modifier.fillMaxSize().background(com.guardianflow.core.ui.GfBackground).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BackRow(onBack)
        ScreenTitle(child.name, devices.firstOrNull { it.isActive }?.name ?: "No phone linked")
        GfCard {
            val w = week
            if (w == null) Text("Loading…", color = GfColors.Muted)
            else {
                val t = w.last().seconds
                Text(if (t == 0) "Today: no data yet" else "Today, ${minutesText(t)}", style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy)
                Spacer(Modifier.height(12.dp))
                WeekChart(w.map { it.seconds }, w.map { it.date.dayOfWeek.name.take(3).lowercase().replaceFirstChar { c -> c.uppercase() } })
            }
        }
        GfCard {
            Text("Most used today", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(8.dp))
            val a = apps
            if (a == null) Text("Loading…", color = GfColors.Muted)
            else if (a.isEmpty()) Text("Nothing reported yet.", color = GfColors.Muted)
            else a.take(10).forEachIndexed { i, u ->
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(u.name, AvatarColors[(i + 2) % AvatarColors.size], 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(u.name, Modifier.weight(1f), color = GfColors.Ink)
                    Text(minutesText(u.seconds), color = GfColors.Muted)
                }
            }
        }
        GfCard {
            Text("Rules", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(8.dp))
            Row {
                Text("Daily limit", Modifier.weight(1f), color = GfColors.Ink)
                Text(if (child.dailyLimitMinutes == null) "None" else minutesText(child.dailyLimitMinutes * 60), color = GfColors.Muted)
            }
        }
    }
}

@Composable
private fun WeekChart(values: List<Int>, labels: List<String>) {
    val max = (values.maxOrNull() ?: 1).coerceAtLeast(3600).toFloat()
    Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            val today = i == values.lastIndex
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                Box(
                    Modifier.width(30.dp).height((110f * v / max).coerceAtLeast(4f).dp)
                        .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                        .background(if (today) GfColors.Primary else Color(0xFFBFD6FF))
                )
                Spacer(Modifier.height(6.dp))
                Text(labels.getOrElse(i) { "" }, style = MaterialTheme.typography.bodySmall, color = GfColors.Muted, textAlign = TextAlign.Center)
            }
        }
    }
}
