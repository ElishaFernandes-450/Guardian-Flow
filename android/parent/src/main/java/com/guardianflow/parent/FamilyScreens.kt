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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guardianflow.core.data.DemoChild
import com.guardianflow.core.data.DemoData
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.ui.GfCard
import com.guardianflow.core.ui.GfLogo
import com.guardianflow.core.ui.ScreenTitle
import com.guardianflow.core.ui.SecondaryButton
import com.guardianflow.core.ui.StatusPill
import com.guardianflow.core.ui.Tone

private enum class Tab { ScreenTime, Controls, Settings }

private val AvatarColors = listOf(Color(0xFF1764E8), Color(0xFF0FB5C8), Color(0xFF7A5AF8), Color(0xFFE5484D), Color(0xFFF5A524))
private val NavBg = Color(0xFFE6ECF8)
private val NavPill = Color(0xFFC9DBFF)

@Composable
internal fun HomeScreen(
    kids: List<DemoChild>,
    locked: SnapshotStateMap<String, Boolean>,
    onAdd: () -> Unit,
    onOpen: (String) -> Unit,
    onReset: () -> Unit,
) {
    var tab by remember { mutableStateOf(Tab.ScreenTime) }
    var selected by remember { mutableIntStateOf(0) }
    var showAlerts by remember { mutableStateOf(false) }
    val idx = selected.coerceIn(0, (kids.size - 1).coerceAtLeast(0))
    val child = kids.getOrNull(idx)
    val needs = kids.filter { !it.permissionsOk }

    Column(Modifier.fillMaxSize().background(GfColors.Bg)) {
        TopBar(kids, idx, needs.size, onPick = { selected = it }, onAdd = onAdd, onBell = { showAlerts = true })
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.ScreenTime -> if (child != null) ScreenTimeTab(child, locked, onOpen) else EmptyTab(onAdd)
                Tab.Controls -> ControlsTab(child, onAdd, onOpen)
                Tab.Settings -> SettingsTab(onReset)
            }
        }
        BottomNav(tab) { tab = it }
    }

    if (showAlerts) {
        AlertDialog(
            onDismissRequest = { showAlerts = false },
            title = { Text("Alerts (pretend)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (needs.isEmpty()) Text("Nothing needs attention.")
                    needs.forEach { Text("• ${it.name}: a switch on the child app is off. Ask them to open Guardian Flow Kids.") }
                    Text("• Leo is close to the daily limit (171 of 180 min).")
                }
            },
            confirmButton = { TextButton(onClick = { showAlerts = false }) { Text("Close") } },
        )
    }
}

// ───────────── top bar ─────────────

@Composable
private fun Avatar(name: String, color: Color, size: Dp = 34.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp)
    }
}

@Composable
private fun TopBar(kids: List<DemoChild>, idx: Int, alertCount: Int, onPick: (Int) -> Unit, onAdd: () -> Unit, onBell: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = kids.getOrNull(idx)?.name?.substringBefore(" (") ?: "Add a child"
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
                kids.forEachIndexed { i, k ->
                    DropdownMenuItem(text = { Text(k.name) }, onClick = { open = false; onPick(i) })
                }
                DropdownMenuItem(text = { Text("Add a child") }, onClick = { open = false; onAdd() })
            }
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.clip(CircleShape).clickable(onClick = onBell).padding(8.dp)) {
            Icon(Icons.Filled.Notifications, contentDescription = "Alerts", tint = GfColors.Ink, modifier = Modifier.size(26.dp))
            if (alertCount > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(GfColors.Bad),
                    contentAlignment = Alignment.Center,
                ) { Text("$alertCount", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            }
        }
        Spacer(Modifier.width(6.dp))
        Avatar("Parent", Color(0xFF5B6B8A), 36.dp)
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
        val hs = listOf(0.45f, 0.9f, 0.65f)
        hs.forEachIndexed { i, h ->
            drawRoundRect(
                color = color,
                topLeft = Offset(i * 2 * w, size.height * (1 - h)),
                size = Size(w * 1.2f, size.height * h),
                cornerRadius = CornerRadius(3f, 3f),
            )
        }
    }
}

// ───────────── screen time tab ─────────────

@Composable
private fun ScreenTimeTab(k: DemoChild, locked: SnapshotStateMap<String, Boolean>, onOpen: (String) -> Unit) {
    val isLocked = locked[k.id] == true
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Time spent today
        GfCard(modifier = Modifier.clickable { onOpen(k.id) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(DemoData.minutesText(k.screenTimeMinutesToday), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = GfColors.Navy)
                    Text("Time spent today", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    k.topApps.take(3).forEachIndexed { i, (n, _) ->
                        Column(
                            Modifier.width(44.dp).height(if (i == 1) 100.dp else 84.dp).clip(RoundedCornerShape(24.dp)).background(GfColors.SoftBlue),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) { Avatar(n, AvatarColors[(i + 2) % AvatarColors.size], 32.dp) }
                    }
                }
            }
        }
        // Device
        GfCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(34.dp).height(58.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2F3A)))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(k.deviceName.substringBefore(" ("), style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                    val left = (k.dailyLimitMinutes - k.screenTimeMinutesToday).coerceAtLeast(0)
                    Text(
                        if (isLocked) "Locked" else "Unlocked · ${DemoData.minutesText(left)} left",
                        color = if (isLocked) GfColors.Warn else GfColors.Primary, style = MaterialTheme.typography.titleMedium,
                    )
                }
                Icon(Icons.Filled.KeyboardArrowRight, null, tint = GfColors.Muted)
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(50)).background(GfColors.SoftBlue)
                    .clickable { locked[k.id] = !isLocked },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.Lock, null, tint = GfColors.Navy, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isLocked) "Unlock" else "Lock", style = MaterialTheme.typography.labelLarge, color = GfColors.Navy)
            }
            Spacer(Modifier.height(6.dp))
            Text("Demo: the real phone is not locked, because nothing is connected yet.", style = MaterialTheme.typography.bodySmall, color = GfColors.Muted)
        }
        // Limits & schedules
        GfCard {
            SettingRow(Icons.Filled.Refresh, "Time limits", "Daily limit ${DemoData.minutesText(k.dailyLimitMinutes)} · App limits set") { onOpen(k.id) }
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(GfColors.Border))
            Spacer(Modifier.height(4.dp))
            SettingRow(Icons.Filled.DateRange, "Schedules", "Bedtime ${k.bedtime}") { onOpen(k.id) }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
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

@Composable
private fun EmptyTab(onAdd: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        GfLogo(96.dp)
        Spacer(Modifier.height(16.dp))
        ScreenTitle("No children yet", "Add your first child to get started.")
        Spacer(Modifier.height(16.dp))
        com.guardianflow.core.ui.PrimaryButton("Add a child", onClick = onAdd)
    }
}

// ───────────── controls tab ─────────────

@Composable
private fun ControlsTab(k: DemoChild?, onAdd: () -> Unit, onOpen: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GfCard {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(k?.name ?: "?", AvatarColors[0], 84.dp)
                Spacer(Modifier.height(10.dp))
                Text(k?.name ?: "No child selected", style = MaterialTheme.typography.titleLarge, color = GfColors.Navy)
                Text("Demo family", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            }
        }
        GfCard {
            if (k != null) {
                SettingRow(Icons.Filled.Phone, "Apps and screen time", "See what was used and set limits") { onOpen(k.id) }
                SettingRow(
                    if (k.permissionsOk) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                    "Child app switches", if (k.permissionsOk) "All switches are on" else "One or more switches are off",
                ) { onOpen(k.id) }
            }
            SettingRow(Icons.Filled.Add, "Add another phone", "Make a one-time code and approve it", onAdd)
        }
        GfCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Info, null, tint = GfColors.Primary)
                Spacer(Modifier.width(12.dp))
                Text("More controls (websites, app approvals) come in later versions.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
            }
        }
    }
}

// ───────────── settings tab ─────────────

@Composable
private fun SettingsTab(onReset: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GfLogo(48.dp)
            Spacer(Modifier.width(12.dp))
            Text("Settings", style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy)
        }
        GfCard { SettingRow(Icons.Filled.Info, "About this version", "Guardian Flow 0.2.0 (demo). Pretend data only.") {} }
        GfCard { SettingRow(Icons.Filled.Lock, "Privacy promise", "Children are always told what you can see. Nothing is hidden from them.") {} }
        GfCard { SettingRow(Icons.Filled.Phone, "Honest limits", "No app can promise to be unbreakable. It works differently on different phones.") {} }
        SecondaryButton("Start the demo over", onClick = onReset)
    }
}

// ───────────── child detail ─────────────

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
internal fun DetailScreen(k: DemoChild, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(GfColors.Bg).navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BackRow(onBack)
        ScreenTitle(k.name.substringBefore(" ("), k.deviceName)
        GfCard {
            Text("Today, ${DemoData.minutesText(k.screenTimeMinutesToday)}", style = MaterialTheme.typography.headlineMedium, color = GfColors.Navy)
            Spacer(Modifier.height(12.dp))
            WeekChart(DemoData.weekly(k), DemoData.weekDays)
        }
        GfCard {
            Text("Most used today", style = MaterialTheme.typography.titleMedium, color = GfColors.Navy)
            Spacer(Modifier.height(8.dp))
            if (k.topApps.isEmpty()) Text("Nothing yet.", color = GfColors.Muted)
            k.topApps.forEachIndexed { i, (n, m) ->
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(n, AvatarColors[(i + 2) % AvatarColors.size], 36.dp)
                    Spacer(Modifier.width(12.dp))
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(if (k.permissionsOk) "All set" else "Needs attention", if (k.permissionsOk) Tone.Good else Tone.Warn)
                Spacer(Modifier.width(12.dp))
                Text(
                    if (k.permissionsOk) "All child app switches are on." else "A switch is off on the phone.",
                    style = MaterialTheme.typography.bodyMedium, color = GfColors.Ink,
                )
            }
        }
    }
}

@Composable
private fun WeekChart(values: List<Int>, labels: List<String>) {
    val max = (values.maxOrNull() ?: 1).coerceAtLeast(60).toFloat()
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
