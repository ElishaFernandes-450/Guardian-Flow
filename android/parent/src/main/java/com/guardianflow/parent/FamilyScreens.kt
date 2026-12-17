package com.guardianflow.parent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.theme.GfColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

// ───────────────────────── parents and guardians ─────────────────────────

@Composable
internal fun FamilyScreen(repo: ParentRepo, myRole: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var members by remember { mutableStateOf<List<FamilyMember>?>(null) }
    var invites by remember { mutableStateOf<List<InviteRow>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var inviteDialog by remember { mutableStateOf(false) }
    var created by remember { mutableStateOf<NewInvite?>(null) }
    var createdFor by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<FamilyMember?>(null) }
    val isAdmin = myRole == "admin"
    LaunchedEffect(reload) {
        when (val r = repo.familyMembers()) { is ApiResult.Ok -> { members = r.value; error = null }; is ApiResult.Err -> error = r.message }
        if (isAdmin) (repo.familyInvites() as? ApiResult.Ok)?.let { invites = it.value.filter { i -> i.status == "pending" } }
    }
    FlScreen("Parents and guardians", onBack) {
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
        if (members == null && e == null) Text("Loading…", color = GfColors.Muted)
        members?.forEach { m ->
            FlBlock {
                Text((m.name?.takeIf { it.isNotBlank() } ?: m.email) + if (m.isMe) " (you)" else "", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                Text((if (m.role == "admin") "Admin" else "Parent") + " · " + m.email, color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium)
                if (isAdmin && !m.isMe) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlPill(if (m.role == "admin") "Make parent" else "Make admin", modifier = Modifier.weight(1f), light = true, onClick = {
                            scope.launch {
                                val r = repo.setMemberRole(m.userId, if (m.role == "admin") "parent" else "admin")
                                error = (r as? ApiResult.Err)?.message; reload += 1
                            }
                        })
                        FlPill("Remove", modifier = Modifier.weight(1f), danger = true, onClick = { removing = m })
                    }
                }
            }
        }
        if (invites.isNotEmpty()) {
            Text("Waiting to join", color = GfColors.Muted, modifier = Modifier.padding(top = 10.dp, start = 6.dp))
            invites.forEach { i ->
                FlBlock {
                    Text(i.email, color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
                    Text((if (i.role == "admin") "Admin" else "Parent") + " · expires " + (i.expires?.let { agoTextFuture(it) } ?: ""), color = GfColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    FlPill("Cancel this invite", modifier = Modifier.fillMaxWidth(), danger = true, onClick = {
                        scope.launch { val r = repo.revokeInvite(i.id); error = (r as? ApiResult.Err)?.message; reload += 1 }
                    })
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (isAdmin) FlPill("Invite a parent or guardian", modifier = Modifier.fillMaxWidth(), filled = true, onClick = { inviteDialog = true })
        else Text("Only an admin can invite or remove parents.", color = GfColors.Muted, modifier = Modifier.padding(6.dp))
        Text(
            "A person you invite must create their own account with the same email, confirm it, then choose \"I have an invite code\" in the Parents app. Only invite people you trust. They will be able to see and change your children's controls.",
            color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(6.dp),
        )
    }

    if (inviteDialog) {
        var email by remember { mutableStateOf("") }
        var role by remember { mutableStateOf("parent") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { inviteDialog = false },
            title = { Text("Invite a parent or guardian") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = email, onValueChange = { email = it.take(120) }, singleLine = true, label = { Text("Their email") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlPill("Parent", modifier = Modifier.weight(1f), filled = role == "parent", light = role != "parent", onClick = { role = "parent" })
                        FlPill("Admin", modifier = Modifier.weight(1f), filled = role == "admin", light = role != "admin", onClick = { role = "admin" })
                    }
                    Text(if (role == "admin") "An admin can also invite and remove parents." else "A parent can manage the children's controls.", color = GfColors.Muted, style = MaterialTheme.typography.bodySmall)
                    val x = err
                    if (x != null) Text(x, color = GfColors.Bad)
                }
            },
            confirmButton = {
                TextButton(enabled = email.contains("@"), onClick = {
                    scope.launch {
                        when (val r = repo.createInvite(email, role)) {
                            is ApiResult.Ok -> { created = r.value; createdFor = email.trim(); inviteDialog = false; reload += 1 }
                            is ApiResult.Err -> err = r.message
                        }
                    }
                }) { Text("Make invite") }
            },
            dismissButton = { TextButton(onClick = { inviteDialog = false }) { Text("Cancel") } },
        )
    }
    val c = created
    if (c != null) {
        AlertDialog(
            onDismissRequest = { created = null },
            title = { Text("Invite ready") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Send this code to $createdFor. It works once and expires in 7 days. Anyone who has it AND signs in with that email can join, so send it privately.")
                    Text(c.token.chunked(8).joinToString(" "), color = GfColors.Ink, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val text = "Guardian Flow invite code for $createdFor:\n${c.token}\n\nSign in with that email in Guardian Flow Parents, then choose \"I have an invite code\"."
                    try { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Send the invite").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
                    created = null
                }) { Text("Share") }
            },
            dismissButton = {
                TextButton(onClick = {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Guardian Flow invite", c.token))
                    created = null
                }) { Text("Copy") }
            },
        )
    }
    val rm = removing
    if (rm != null) {
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${rm.name ?: rm.email}?") },
            text = { Text("They will no longer be able to see or change your family's controls.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch { val r = repo.removeMember(rm.userId); error = (r as? ApiResult.Err)?.message; reload += 1 }
                }) { Text("Remove", color = GfColors.Bad) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

private fun agoTextFuture(t: Instant): String {
    val d = Duration.between(Instant.now(), t)
    return if (d.isNegative) "now" else if (d.toDays() >= 1) "in ${d.toDays()} days" else "in ${d.toHours()} h"
}

// ───────────────────────── parent access code ─────────────────────────

@Composable
internal fun AccessCodeScreen(child: ChildRow, repo: ParentRepo, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var minutes by remember { mutableIntStateOf(30) }
    var code by remember { mutableStateOf<AccessCode?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var left by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(code) {
        val c = code ?: return@LaunchedEffect
        while (true) {
            left = Duration.between(Instant.now(), c.expires).seconds.toInt().coerceAtLeast(0)
            if (left == 0) { code = null; break }
            delay(1000)
        }
    }
    FlScreen("Parent access code", onBack) {
        FlBlock {
            Text("Use this code to unlock ${child.name}'s phone for a short time.", color = GfColors.Ink, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "${child.name} types it on the \"Time is up\" screen. It works once and expires in 30 minutes. Anyone who has the code can give the phone extra time, so only share it with ${child.name} when you decide. The phone needs internet to check it.",
                color = GfColors.Muted,
            )
        }
        FlBlock {
            Text("Unlock for", color = GfColors.Muted)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60).forEach { m -> FlPill(if (m == 60) "1 hr" else "$m min", modifier = Modifier.weight(1f), filled = minutes == m, light = minutes != m, onClick = { minutes = m }) }
            }
        }
        val c = code
        if (c == null) {
            FlPill(if (busy) "Please wait…" else "Make a code", modifier = Modifier.fillMaxWidth(), filled = true, onClick = {
                if (busy) return@FlPill
                busy = true; error = null
                scope.launch {
                    when (val r = repo.createAccessCode(child.id, minutes)) { is ApiResult.Ok -> code = r.value; is ApiResult.Err -> error = r.message }
                    busy = false
                }
            })
        } else {
            FlBlock {
                Text(c.code.chunked(3).joinToString(" "), color = GfColors.Ink, style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(6.dp))
                Text("Expires in %d:%02d · unlocks for %d minutes".format(left / 60, left % 60, c.minutes), color = GfColors.Muted)
            }
            Text("Making a new code cancels this one.", color = GfColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(6.dp))
        }
        val e = error
        if (e != null) Text(e, color = GfColors.Bad, modifier = Modifier.padding(6.dp))
    }
}
