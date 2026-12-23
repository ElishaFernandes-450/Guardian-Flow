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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LocationOn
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
import androidx.compose.material3.IconButton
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

internal enum class Tab { ScreenTime, Controls, Location }

private val AvatarColors = listOf(Color(0xFF1764E8), Color(0xFF0FB5C8), Color(0xFF7A5AF8), Color(0xFFE5484D), Color(0xFFF5A524))
private val NavBg: Color get() = if (GfColors.dark) Color(0xFF0B0D17) else Color(0xFFF3F7FF)
private val NavPill: Color get() = if (GfColors.dark) Color(0xFF2B2E4D) else Color(0xFFBBD3FF)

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

internal enum class Sub { TimeLimits, AppLimits, Schedules, Device, Web, Account, Security, Family, AccessCode, Emergency, ActivityLog, CallsMessages, SmartAlerts, CallRecordings, Notifications }

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    data: AppData, repo: ParentRepo, serverHost: String, tabIndex: Int, onTabIndex: (Int) -> Unit,
    onAddChild: () -> Unit, onAddPhone: (ChildRow) -> Unit, onApprove: (DeviceRow, String) -> Unit,
    onOpen: (String) -> Unit, onSignedOut: () -> Unit,
) {
    val tab = Tab.values()[tabIndex.coerceIn(0, Tab.values().size - 1)]
    var selected by remember { mutableIntStateOf(0) }
    var sub by remember { mutableStateOf<Sub?>(null) }
    var bonusSheet by remember { mutableStateOf(false) }
    var focusPkg by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val drawerState = androidx.compose.material3.rememberDrawerState(androidx.compose.material3.DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val kids = data.children
    val idx = selected.coerceIn(0, (kids.size - 1).coerceAtLeast(0))
    val child = kids.getOrNull(idx)
    var controls by remember(child?.id) { mutableStateOf<Controls?>(null) }

    androidx.activity.compose.BackHandler(enabled = sub != null) { sub = null }
    androidx.activity.compose.BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

    // Keep the screen fresh while it is open.
    LaunchedEffect(Unit) {
        while (true) {
            delay(15000)
            if (!data.refresh(repo)) { onSignedOut(); break }
        }
    }
    LaunchedEffect(child?.id, data.tick) {
        val id = child?.id
        if (id != null) controls = repo.controls(id).orNull()
    }
    fun save(patch: org.json.JSONObject) {
        val id = child?.id ?: return
        scope.launch {
            val r = repo.updateControls(id, patch)
            if (r is ApiResult.Err) saveError = r.message else { saveError = null; controls = repo.controls(id).orNull() }
        }
    }
    fun refreshNow() { scope.launch { if (!data.refresh(repo)) onSignedOut() } }

    val recent = data.notices.count { it.createdAt != null && Duration.between(it.createdAt, Instant.now()).toHours() < 24 }
    val me = data.me

    androidx.compose.material3.ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            androidx.compose.material3.ModalDrawerSheet(drawerContainerColor = GfColors.Sheet) {
                Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GfLogo(64.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Guardian Flow", style = MaterialTheme.typography.titleLarge, color = GfColors.Ink)
                    }
                    Spacer(Modifier.height(12.dp))
                    kids.forEachIndexed { i, k ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(if (i == idx) GfColors.SoftBlue else Color.Transparent)
                                .clickable { selected = i; scope.launch { drawerState.close() } }.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(k.name, AvatarColors[i % AvatarColors.size], 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(k.name, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).clickable { scope.launch { drawerState.close() }; onAddChild() }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(GfColors.SoftBlue), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Add, null, tint = GfColors.Ink) }
                        Spacer(Modifier.width(12.dp))
                        Text("Add child", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(GfColors.SoftBlue))
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                            .clickable { scope.launch { drawerState.close(); repo.familyPause(kids.map { it.id }, lock = true); if (child != null) controls = repo.controls(child.id).orNull() } }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(GfColors.SoftBlue), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Pause, null, tint = GfColors.Ink) }
                        Spacer(Modifier.width(12.dp))
                        Text("Pause everyone now", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                            .clickable { scope.launch { drawerState.close(); repo.familyPause(kids.map { it.id }, lock = false); if (child != null) controls = repo.controls(child.id).orNull() } }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(GfColors.SoftBlue), contentAlignment = Alignment.Center) { Icon(Icons.Filled.PlayArrow, null, tint = GfColors.Ink) }
                        Spacer(Modifier.width(12.dp))
                        Text("Resume everyone", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(GfColors.SoftBlue))
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).clickable { scope.launch { drawerState.close() }; sub = Sub.AccessCode }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(GfColors.SoftBlue), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Pin, null, tint = GfColors.Ink) }
                        Spacer(Modifier.width(12.dp))
                        Text("Parent access code", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).clickable { scope.launch { drawerState.close() }; sub = Sub.Account }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(GfColors.SoftBlue), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Settings, null, tint = GfColors.Ink) }
                        Spacer(Modifier.width(12.dp))
                        Text("Manage family and account", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                TopBar(child?.name ?: "Guardian Flow Parents", idx, recent, me?.email ?: "?",
                    onChip = { scope.launch { drawerState.open() } }, onBell = { sub = Sub.Notifications }, onProfile = { sub = Sub.Account })
                Box(Modifier.weight(1f)) {
                    when (tab) {
                        Tab.ScreenTime ->
                            if (child == null) EmptyHome(data.loaded, data.error, onAddChild)
                            else ScreenTimeTab(
                                child, data, repo, controls,
                                onLock = { on -> scope.launch { val r = repo.lock(child.id, on); if (r is ApiResult.Err) saveError = r.message else { saveError = null; controls = repo.controls(child.id).orNull() } } },
                                onBonus = { bonusSheet = true },
                                onTimeLimits = { sub = Sub.TimeLimits }, onSchedules = { sub = Sub.Schedules }, onDevice = { sub = Sub.Device },
                                onAddPhone = onAddPhone, onApprove = onApprove, error = saveError,
                            )
                        Tab.Controls -> ControlsTab(
                            child, data, repo, onAddChild, onAddPhone, onOpen,
                            onAppLimits = { sub = Sub.AppLimits }, onTimeLimits = { sub = Sub.TimeLimits }, onSchedules = { sub = Sub.Schedules },
                            onWeb = { sub = Sub.Web }, onDevice = { sub = Sub.Device }, onAccessCode = { sub = Sub.AccessCode },
                            onEmergency = { sub = Sub.Emergency }, onActivityLog = { sub = Sub.ActivityLog }, onFocusApp = { focusPkg = it; sub = Sub.AppLimits },
                            onCallsMessages = { sub = Sub.CallsMessages }, onSmartAlerts = { sub = Sub.SmartAlerts }, onCallRecordings = { sub = Sub.CallRecordings },
                            onChildDeleted = { selected = 0 },
                        )
                        Tab.Location -> LocationTab(child, repo, data)
                    }
                }
                BottomNav(tab) { onTabIndex(it.ordinal) }
            }

            // Full-screen pages that open on top of the main screen.
            val s = sub
            val c = controls
            if (s == Sub.Account) {
                Column(Modifier.fillMaxSize().background(GfColors.Bg).statusBarsPadding()) {
                    Box(Modifier.padding(horizontal = 12.dp)) { BackRow(onBack = { sub = null }) }
                    Box(Modifier.weight(1f)) { SettingsTab(data, repo, serverHost, onRefresh = { refreshNow() }, onSignedOut = onSignedOut, onSecurity = { sub = Sub.Security }, onFamily = { sub = Sub.Family }) }
                }
            } else if (s == Sub.Security) {
                SecurityScreen(repo, data.me?.familyId, onSignedOut = onSignedOut, onBack = { sub = null })
            } else if (s == Sub.Family) {
                FamilyScreen(repo, me?.role, me?.familyId, onBack = { sub = null })
            } else if (s == Sub.AccessCode && child != null) {
                AccessCodeScreen(child, repo, onBack = { sub = null })
            } else if (s == Sub.ActivityLog && child != null) {
                ActivityLogScreen(child, me?.familyId, repo, onBack = { sub = null })
            } else if (s == Sub.Notifications) {
                NotificationsScreen(
                    data.notices,
                    onDelete = { n -> data.notices = data.notices.filter { it.id != n.id }; scope.launch { repo.deleteNotice(n.id) } },
                    onClearAll = { val had = data.notices; data.notices = emptyList(); scope.launch { val r = repo.deleteAllNotices(); if (r is ApiResult.Err) data.notices = had } },
                    onApprove = { n ->
                        val cid = n.childId
                        data.notices = data.notices.filter { it.id != n.id }
                        scope.launch { if (cid != null) repo.setBonus(cid, 15); repo.deleteNotice(n.id); if (cid != null && cid == child?.id) controls = repo.controls(cid).orNull() }
                    },
                    onRefresh = { refreshNow() },
                    onBack = { sub = null },
                )
            } else if (s != null && child != null) {
                if (c == null) {
                    FlScreen("Loading", onBack = { sub = null }) {
                        Text(saveError ?: "Loading…", color = GfColors.Muted)
                    }
                } else when (s) {
                    Sub.TimeLimits -> TimeLimitsScreen(child, c, { p -> save(p) }, onAppLimits = { sub = Sub.AppLimits }, onBack = { sub = null })
                    Sub.AppLimits -> AppLimitsScreen(child, me?.familyId ?: "", repo, emptyList(), focus = focusPkg, onBack = { focusPkg = null; sub = null })
                    Sub.Schedules -> SchedulesScreen(child, c, { p -> save(p) }, onBack = { sub = null })
                    Sub.Emergency -> EmergencyScreen(child, c, { list -> scope.launch { val r = repo.setEmergencyContacts(child.id, list); if (r is ApiResult.Err) saveError = r.message else { saveError = null; controls = repo.controls(child.id).orNull() } } }, onBack = { sub = null })
                    Sub.Web -> WebSearchScreen(child, c, { p -> save(p) }, onBack = { sub = null })
                    Sub.Device -> {
                        val dev = data.devices.firstOrNull { it.childId == child.id && it.isActive }
                        if (dev == null) { LaunchedEffect(Unit) { sub = null } }
                        else DeviceSettingsScreen(child, dev, c, repo, { p -> save(p) }, onActivity = { sub = null; onOpen(child.id) }, onChanged = { refreshNow() }, onBack = { sub = null })
                    }
                    Sub.CallsMessages -> CallsMessagesScreen(child, me?.familyId, c, repo, { p -> save(p) }, onBack = { sub = null })
                    Sub.SmartAlerts -> SmartAlertsScreen(child, c, repo, { p -> save(p) }, onBack = { sub = null })
                    Sub.CallRecordings -> CallRecordingsScreen(child, c, repo, onBack = { sub = null })
                    Sub.Account, Sub.Security, Sub.Family, Sub.AccessCode, Sub.ActivityLog, Sub.Notifications -> {}
                }
                val se = saveError
                if (se != null) Box(Modifier.align(Alignment.BottomCenter).padding(16.dp).clip(RoundedCornerShape(14.dp)).background(GfColors.BadSoft).padding(12.dp)) {
                    Text(se, color = GfColors.Bad)
                }
            }
        }
    }

    val bc = controls
    if (bonusSheet && child != null) {
        BonusSheet(
            current = bc?.bonusUntil, onCancel = { bonusSheet = false },
            onDone = { m -> bonusSheet = false; scope.launch { val r = repo.setBonus(child.id, m); if (r is ApiResult.Err) saveError = r.message else { saveError = null; controls = repo.controls(child.id).orNull() } } },
            onRemove = { bonusSheet = false; scope.launch { repo.setBonus(child.id, null); controls = repo.controls(child.id).orNull() } },
        )
    }

}

/** A full page, not a popup, so there's room to scroll through everything rather than a handful at a time.
 *  Each row is tinted by severity so a critical one (an SOS, say) stands out from a routine one at a glance. */
@Composable
internal fun NotificationsScreen(notices: List<Notice>, onDelete: (Notice) -> Unit, onClearAll: () -> Unit, onApprove: (Notice) -> Unit = {}, onRefresh: () -> Unit, onBack: () -> Unit) {
    var confirmClearAll by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("all") }
    fun group(n: Notice) = if (n.type == "extra_time_request") "requests" else if (n.severity == "warning" || n.severity == "critical") "alerts" else "other"
    val shown = if (tab == "all") notices else notices.filter { group(it) == tab }
    FlScreen("Notifications", onBack) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (notices.isEmpty()) "You're all caught up" else "${notices.size} notification${if (notices.size != 1) "s" else ""}",
                color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium,
            )
            Row {
                TextButton(onClick = onRefresh) { Text("Refresh") }
                if (notices.isNotEmpty()) TextButton(onClick = { confirmClearAll = true }) { Text("Clear all", color = GfColors.Bad) }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("all" to "All", "alerts" to "Alerts", "requests" to "Requests", "other" to "Other").forEach { (k, label) ->
                FlPill(label, light = tab != k, onClick = { tab = k })
            }
        }
        Spacer(Modifier.height(4.dp))
        shown.forEach { n ->
            val (bg, dot) = when (n.severity) {
                "critical" -> GfColors.BadSoft to GfColors.Bad
                "warning" -> GfColors.WarnSoft to GfColors.Warn
                else -> GfColors.SoftBlue to GfColors.Muted
            }
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bg).padding(14.dp)) {
                Column {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 7.dp).size(9.dp).clip(CircleShape).background(dot))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(n.title, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                            if (n.body.isNotBlank()) Text(n.body, color = GfColors.Ink, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                            Text(agoText(n.createdAt), color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                        }
                        IconButton(onClick = { onDelete(n) }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.Close, contentDescription = "Delete", tint = GfColors.Muted) }
                    }
                    if (n.type == "extra_time_request") {
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { onDelete(n) }) { Text("Deny", color = GfColors.Bad) }
                            Spacer(Modifier.width(8.dp))
                            FlPill("Approve", filled = true, onClick = { onApprove(n) })
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (shown.isEmpty()) FlBlock { Text(if (notices.isEmpty()) "Nothing here yet. Things like an SOS, a blocked site, or a flagged message will show up here." else "Nothing in this tab.", color = GfColors.Muted) }
        Spacer(Modifier.height(20.dp))
    }
    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Clear all notifications?") },
            text = { Text("This can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmClearAll = false; onClearAll() }) { Text("Clear all", color = GfColors.Bad) } },
            dismissButton = { TextButton(onClick = { confirmClearAll = false }) { Text("Cancel") } },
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
private fun TopBar(name: String, idx: Int, alertCount: Int, email: String, onChip: () -> Unit, onBell: () -> Unit, onProfile: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(GfColors.Surface).clickable(onClick = onChip).padding(start = 6.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(name, AvatarColors[idx % AvatarColors.size], 40.dp)
            Spacer(Modifier.width(10.dp))
            Text(name, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal), color = GfColors.Ink)
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.clip(CircleShape).clickable(onClick = onBell).padding(8.dp)) {
            Icon(Icons.Filled.Notifications, contentDescription = "Alerts", tint = GfColors.Ink, modifier = Modifier.size(28.dp))
            if (alertCount > 0) {
                Box(Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(GfColors.Bad), contentAlignment = Alignment.Center) {
                    Text("$alertCount", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        Box(Modifier.clip(CircleShape).clickable(onClick = onProfile)) { Avatar(email, GfColors.Primary, 44.dp) }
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
        NavItem("Controls", current == Tab.Controls, { onTab(Tab.Controls) }) { c -> Icon(Icons.Filled.SupervisorAccount, null, tint = c, modifier = Modifier.size(24.dp)) }
        NavItem("Location", current == Tab.Location, { onTab(Tab.Location) }) { c -> Icon(Icons.Filled.LocationOn, null, tint = c, modifier = Modifier.size(24.dp)) }
    }
}

@Composable
private fun NavItem(label: String, selected: Boolean, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val c = if (selected) GfColors.Ink else GfColors.Muted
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
private fun ScreenTimeTab(
    child: ChildRow, data: AppData, repo: ParentRepo, c: Controls?,
    onLock: (Boolean) -> Unit, onBonus: () -> Unit, onTimeLimits: () -> Unit, onSchedules: () -> Unit, onDevice: () -> Unit,
    onAddPhone: (ChildRow) -> Unit, onApprove: (DeviceRow, String) -> Unit, error: String?,
) {
    val devices = data.devices.filter { it.childId == child.id }
    val device = devices.firstOrNull { it.isActive } ?: devices.firstOrNull { it.isPending }
    var apps by remember(child.id, data.tick) { mutableStateOf<List<UsageApp>?>(null) }
    LaunchedEffect(child.id, data.tick) { apps = repo.usageForDay(child.id, LocalDate.now(FamilyZone.current)).orNull() }
    val total = apps?.sumOf { it.seconds } ?: 0

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlBlock {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Time spent today", color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (apps == null) "…" else minutesText(total),
                        fontSize = 34.sp, fontWeight = FontWeight.Medium, color = GfColors.Ink,
                    )
                    if (apps != null && total == 0) Text("The phone sends usage about every 15 minutes.", color = GfColors.Muted, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                    (apps ?: emptyList()).take(3).forEach { a -> AppIcon(repo, data.me?.familyId, child.id, a.packageId, a.name, 40.dp) }
                }
            }
            val lim = c?.takeIf { it.dailyEnabled }?.todayLimit()?.takeIf { it < 1440 }
            if (lim != null) {
                Spacer(Modifier.height(10.dp))
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { (total / 60f / lim).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
                    color = GfColors.Primary, trackColor = GfColors.SoftBlue,
                )
                Spacer(Modifier.height(4.dp))
                Text("Daily limit " + durText(lim), color = GfColors.Muted, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (device == null) {
            FlBlock {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(34.dp).height(58.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2F3A)))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("No phone linked", style = MaterialTheme.typography.titleLarge, color = GfColors.Ink)
                        Text("Link ${child.name}'s phone to start.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
                    }
                }
                Spacer(Modifier.height(14.dp))
                PrimaryButton("Link a phone", onClick = { onAddPhone(child) })
            }
        } else if (device.isPending) {
            FlBlock {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(34.dp).height(58.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2F3A)))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(device.name, style = MaterialTheme.typography.titleLarge, color = GfColors.Ink)
                        Text(if (device.approved) "Approved. Waiting for the phone to confirm." else "Waiting for your approval", color = GfColors.Warn, style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (!device.approved) {
                    Spacer(Modifier.height(14.dp))
                    PrimaryButton("Approve this phone", onClick = { onApprove(device, child.name) })
                }
            }
        } else {
            val locked = c?.locked == true
            val bonus = c?.bonusActive() == true
            val bonusLeft = if (bonus) ((c!!.bonusUntil!!.epochSecond - Instant.now().epochSecond) / 60).toInt().coerceAtLeast(1) else 0
            FlBlock(onClick = onDevice) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(34.dp).height(58.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2F3A)))
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(device.name, style = MaterialTheme.typography.titleLarge, color = GfColors.Ink)
                        Text(
                            when { locked -> "Locked"; bonus -> "Bonus time ${durText(bonusLeft)}"; else -> "Unlocked" },
                            color = if (locked) GfColors.Coral else GfColors.Primary, style = MaterialTheme.typography.titleMedium,
                        )
                        val online = isOnline(device.lastSeen)
                        Text(
                            (if (online) "Online" else "Last seen ${agoText(device.lastSeen)}") + (if (device.battery != null) " · ${device.battery}%" else ""),
                            color = GfColors.Muted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Icon(Icons.Filled.KeyboardArrowRight, null, tint = GfColors.Muted)
                }
                if (device.switchesOk == false) {
                    Spacer(Modifier.height(8.dp))
                    Text("One or more switches are off on the phone. Ask ${child.name} to open Guardian Flow Kids.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Warn)
                }
                if (kidsAppIsOld(device.appVersion)) {
                    Spacer(Modifier.height(8.dp))
                    Text("The Kids app on this phone is old (version ${device.appVersion}). Install the newest Kids app so apps, limits and location work.", style = MaterialTheme.typography.bodyMedium, color = GfColors.Warn)
                }
            }
            if (!locked) {
                FlPill(if (bonus) "Bonus time" else "Lock", modifier = Modifier.fillMaxWidth(), light = true, onClick = { if (bonus) onBonus() else onLock(true) })
                if (bonus) FlPill("Lock", modifier = Modifier.fillMaxWidth(), light = true, onClick = { onLock(true) })
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlPill("Bonus time", modifier = Modifier.weight(1f), filled = true, onClick = onBonus)
                    FlPill("Unlock", light = true, onClick = { onLock(false) })
                }
            }
            Text(
                "Lock and Bonus time reach the child's phone within a few seconds. They work only while the Kids app is running with its switches on.",
                color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        if (error != null) Text(error, color = GfColors.Bad, style = MaterialTheme.typography.bodyMedium)

        val dailyText = when {
            c?.dailyEnabled == true -> "Daily limit ${durText(c?.todayLimit() ?: 0)} today"
            else -> "Daily limit and app limits off"
        }
        FlItem("Time limits", subtitle = dailyText, icon = Icons.Filled.Timer, onClick = onTimeLimits)
        val sched = listOfNotNull(if (c?.downtimeEnabled == true) "Downtime on" else null, if (c?.schoolEnabled == true) "School time on" else null)
        FlItem("Schedules", icon = Icons.Filled.Bedtime, subtitle = if (sched.isEmpty()) "Downtime and school time off" else sched.joinToString(" · "), onClick = onSchedules)
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
internal fun SettingRow(icon: ImageVector, title: String, body: String, showArrow: Boolean = true, onClick: () -> Unit) {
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
        // Only a row that actually opens another screen gets the arrow — a row that just shows
        // information, or does its one thing right here with no further screen to go to, shouldn't
        // look like it leads somewhere else.
        if (showArrow) Icon(Icons.Filled.KeyboardArrowRight, null, tint = GfColors.Muted)
    }
}

// ───────────── controls tab ─────────────

@Composable
private fun ControlsTab(
    child: ChildRow?, data: AppData, repo: ParentRepo, onAddChild: () -> Unit, onAddPhone: (ChildRow) -> Unit,
    onOpen: (String) -> Unit, onAppLimits: () -> Unit, onTimeLimits: () -> Unit, onSchedules: () -> Unit,
    onWeb: () -> Unit, onDevice: () -> Unit, onAccessCode: () -> Unit, onEmergency: () -> Unit, onActivityLog: () -> Unit, onFocusApp: (String) -> Unit, onChildDeleted: () -> Unit,
    onCallsMessages: () -> Unit = {}, onSmartAlerts: () -> Unit = {}, onCallRecordings: () -> Unit = {},
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (child != null) {
            FlBlock {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(child.name, AvatarColors[0], 96.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(child.name, style = MaterialTheme.typography.titleLarge, color = GfColors.Ink)
                    Text(data.me?.familyName ?: "", style = MaterialTheme.typography.bodyMedium, color = GfColors.Muted)
                }
            }
            FlItem("Block or limit apps", "Manage installed apps", icon = Icons.Filled.Block, onClick = onAppLimits)
            FlItem("Time limits", "Daily limit and app limits", icon = Icons.Filled.Timer, onClick = onTimeLimits)
            FlItem("Schedules", "Downtime and school time", icon = Icons.Filled.Bedtime, onClick = onSchedules)
            FlItem("Web and search", "Website filter and SafeSearch", icon = Icons.Filled.Public, onClick = onWeb)
            FlItem("Parent access code", "A one-time code that unlocks ${child.name}'s phone for a while", icon = Icons.Filled.Pin, onClick = onAccessCode)
            FlItem("Emergency contacts", "Numbers ${child.name} sees on the lock screen", icon = Icons.Filled.Call, onClick = onEmergency)
            FlItem("Activity log", "A quiet text log of apps and on-screen titles, such as video names", icon = Icons.Filled.History, onClick = onActivityLog)
            FlItem("Calls & messages", "Who called or texted, number blocking, and best-effort call recording", icon = Icons.Filled.Call, onClick = onCallsMessages)
            FlItem("Smart alerts", "Free keyword-based flags for risky chats, with a screengrab", icon = Icons.Filled.Warning, onClick = onSmartAlerts)
            FlItem("Call recordings", "Best-effort recordings, when turned on", icon = Icons.Filled.Mic, onClick = onCallRecordings)
            Text("Popular apps", color = GfColors.Muted, modifier = Modifier.padding(start = 6.dp, top = 10.dp))
            val fam = data.me?.familyId
            AppShortcut(repo, fam, child.id, "YouTube", "Block it or set a daily time limit", "com.google.android.youtube") { onFocusApp("com.google.android.youtube") }
            AppShortcut(repo, fam, child.id, "Chrome", "Block it or set a daily time limit", "com.android.chrome") { onFocusApp("com.android.chrome") }
            AppShortcut(repo, fam, child.id, "Google Play Store", "Block it or set a daily time limit", "com.android.vending") { onFocusApp("com.android.vending") }
            Text("YouTube history, Play and Google account settings belong to Google. They can only be changed in Google's own settings, not from here.", color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(6.dp))
            val dev = data.devices.firstOrNull { it.childId == child.id && it.isActive }
            FlItem("Signed-in devices", dev?.name ?: "No phone linked yet", icon = Icons.Filled.PhoneAndroid, onClick = { if (dev != null) onDevice() else onAddPhone(child) })
            FlItem("Apps and screen time", "This week and today's most used apps", icon = Icons.Filled.BarChart, onClick = { onOpen(child.id) })
            FlItem("Link another phone", "Make a one-time code and approve it", icon = Icons.Filled.AddCircleOutline, onClick = { onAddPhone(child) })
        }
        FlItem("Add a child", "Create another profile", icon = Icons.Filled.PersonAdd, onClick = onAddChild)
        if (child != null) {
            Spacer(Modifier.height(8.dp))
            com.guardianflow.core.ui.DangerButton(if (deleting) "Deleting…" else "Delete ${child.name}", enabled = !deleting, onClick = { confirmDelete = true })
            val de = deleteError
            if (de != null) Text(de, color = GfColors.Bad, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            SavedOnlyNote()
        }
        Spacer(Modifier.height(8.dp))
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
private fun SettingsTab(data: AppData, repo: ParentRepo, serverHost: String, onRefresh: () -> Unit, onSignedOut: () -> Unit, onSecurity: () -> Unit, onFamily: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    var deleteAccount by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var delError by remember { mutableStateOf<String?>(null) }
    var exportAsk by remember { mutableStateOf(false) }
    var exportBusy by remember { mutableStateOf(false) }
    var exportMsg by remember { mutableStateOf<String?>(null) }
    val appCtx = androidx.compose.ui.platform.LocalContext.current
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
        GfCard { SettingRow(Icons.Filled.Person, me?.email ?: "Signed in", "${me?.familyName ?: ""} · ${me?.role ?: ""}".trim(' ', '·'), showArrow = false) {} }
        GfCard { SettingRow(Icons.Filled.Lock, "Security", "Screen lock, fingerprint, PIN, two-step login and signed-in phones") { onSecurity() } }
        GfCard { SettingRow(Icons.Filled.Person, "Parents and guardians", "Invite another parent, change roles, remove someone") { onFamily() } }
        GfCard { SettingRow(Icons.Filled.Share, "Download my family's data", "One file with your children, phones, rules and activity", showArrow = false) { exportAsk = true } }
        val em = exportMsg
        if (em != null) Text(em, color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium)
        GfCard { SettingRow(Icons.Filled.Refresh, "Refresh now", "Reload children and phones", showArrow = false) { onRefresh() } }
        GfCard { SettingRow(Icons.Filled.Info, "About this version", "Guardian Flow Parents 0.11.0 · server $serverHost", showArrow = false) {} }
        GfCard { SettingRow(Icons.Filled.Lock, "Privacy promise", "Children are always told what you can see. Nothing is hidden from them.", showArrow = false) {} }
        GfCard { SettingRow(Icons.Filled.Warning, "Honest limits", "No app can promise to be unbreakable. It works differently on different phones.", showArrow = false) {} }
        SecondaryButton("Sign out", onClick = { confirm = true })
        com.guardianflow.core.ui.DangerButton("Delete my account", onClick = { typed = ""; delError = null; deleteAccount = true })
        Spacer(Modifier.height(8.dp))
    }
    if (exportAsk) {
        AlertDialog(
            onDismissRequest = { if (!exportBusy) exportAsk = false },
            title = { Text("Download your family's data?") },
            text = { Text("This makes one file with your family's information, including where your child's phone was. Only share it with people you trust. It does not include passwords or pairing codes.") },
            confirmButton = {
                TextButton(enabled = !exportBusy, onClick = {
                    exportBusy = true; exportMsg = "Collecting…"
                    scope.launch {
                        try {
                            val json = FamilyExport.build(repo, data.me)
                            FamilyExport.share(appCtx, json)
                            exportMsg = "Your file is ready."
                        } catch (e: Exception) { exportMsg = "Could not make the file. Please try again." }
                        exportBusy = false; exportAsk = false
                    }
                }) { Text(if (exportBusy) "Please wait…" else "Make the file") }
            },
            dismissButton = { TextButton(enabled = !exportBusy, onClick = { exportAsk = false }) { Text("Cancel") } },
        )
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
    val today = LocalDate.now(FamilyZone.current)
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
                    AppIcon(repo, data.me?.familyId, child.id, u.packageId, u.name, 36.dp)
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

private data class ChecklistItem(val title: String, val body: String, val on: Boolean, val toggle: (Boolean) -> Unit)

/**
 * Shown once right after a sign-in (first ever, or after signing out and back in): a single screen of every
 * protection that is currently off, so nothing important gets missed by only opening one settings page at a
 * time. Turn any of them on right here, or skip the whole screen and do it later from Settings.
 */
@Composable
internal fun ControlsChecklistScreen(child: ChildRow, repo: ParentRepo, onDone: () -> Unit) {
    var c by remember(child.id) { mutableStateOf<Controls?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(child.id) { c = repo.controls(child.id).orNull() }
    fun patch(p: org.json.JSONObject) { scope.launch { repo.updateControls(child.id, p); c = repo.controls(child.id).orNull() } }

    FlScreen("Set up ${child.name}'s protection", onBack = onDone) {
        Text(
            "Here's everything you can turn on for ${child.name}. Nothing here is required - skip it and come back from Settings any time.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp),
        )
        val cc = c
        if (cc == null) {
            FlBlock { Text("Loading...", color = GfColors.Muted) }
        } else {
            val items = listOf(
                ChecklistItem("Smart alerts", "Flag risky messages with a screengrab.", cc.smartAlerts) { patch(org.json.JSONObject().put("smart_alerts_enabled", it)) },
                ChecklistItem("Calls & texts", "See who calls and texts this phone.", cc.monitorCalls) { patch(org.json.JSONObject().put("monitor_calls_enabled", it)) },
                ChecklistItem("Messages", "See chat app and browser activity.", cc.monitorMessages) { patch(org.json.JSONObject().put("monitor_messages_enabled", it)) },
                ChecklistItem("Call recording", "Best-effort recording of calls (needs speakerphone).", cc.recordCalls) { patch(org.json.JSONObject().put("record_calls_enabled", it)) },
                ChecklistItem("Location sharing", "See where this phone is.", child.locationSharing) { scope.launch { repo.setLocationSharing(child.id, it) } },
                ChecklistItem("Daily time limit", "Cap how long the phone can be used each day.", cc.dailyEnabled) { patch(org.json.JSONObject().put("daily_limit_enabled", it)) },
                ChecklistItem("Downtime", "Lock the phone automatically at bedtime.", cc.downtimeEnabled) { patch(org.json.JSONObject().put("downtime_enabled", it)) },
            )
            items.forEach { FlSwitchBlock(it.title, it.body, it.on, onChange = it.toggle) }
            val left = items.count { !it.on }
            Spacer(Modifier.height(8.dp))
            Text(
                if (left == 0) "Everything here is turned on." else "$left more you could turn on, any time you like.",
                color = GfColors.Muted, style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onDone) { Text("Skip for now", color = GfColors.Muted) }
            FlPill("Done", filled = true, onClick = onDone)
        }
        Spacer(Modifier.height(16.dp))
    }
}
