package com.guardianflow.parent

import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.net.SupabaseClient
import com.guardianflow.core.net.map
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * The family's configured timezone, learned once per app session from the database and cached here, so "today"
 * means the same thing across this whole app (daily-limit overrides, usage totals, the activity log) as it does
 * in the database and on the child's own phone — instead of each screen silently defaulting to whichever
 * timezone this parent's own device happens to be set to, which can disagree with the family's zone (travel, a
 * misconfigured clock, or a family that spans regions).
 */
object FamilyZone {
    @Volatile var current: ZoneId = ZoneId.systemDefault()
        private set
    fun set(id: String?) {
        current = try { if (id.isNullOrBlank()) ZoneId.systemDefault() else ZoneId.of(id) } catch (e: Exception) { ZoneId.systemDefault() }
    }
}

data class RecoveryStatus(val enrolled: Boolean, val createdAt: String?)
data class RecoveryEnrollment(val secret: String, val otpauthUrl: String, val periodSec: Int)
data class MasterCodeStatus(val isSet: Boolean, val minutes: Int)

data class Me(val email: String?, val verified: Boolean, val familyId: String?, val familyName: String?, val role: String?)
data class ChildRow(val id: String, val name: String, val dailyLimitMinutes: Int?, val locationSharing: Boolean = false)
data class DeviceRow(
    val id: String, val childId: String, val name: String, val status: String,
    val lastSeen: Instant?, val approved: Boolean, val pendingExpires: Instant?, val battery: Int?, val switchesOk: Boolean?,
    val appVersion: String? = null,
) {
    val isPending: Boolean get() = status == "pending"
    val isActive: Boolean get() = status == "active"
}
data class Controls(
    val lockedAt: Instant?, val lockMode: String, val bonusUntil: Instant?,
    val dailyEnabled: Boolean, val weekly: List<Int>, val todayMinutes: Int?, val todayDate: String?,
    val downtimeEnabled: Boolean, val downtimeStart: String, val downtimeEnd: String,
    val schoolEnabled: Boolean, val schoolStart: String, val schoolEnd: String,
    val webFilter: String, val safesearch: String,
    val emergency: List<Pair<String, String>> = emptyList(),
    val monitorCalls: Boolean = false, val monitorMessages: Boolean = false,
    val callsIncoming: Boolean = true, val callsOutgoing: Boolean = true,
    val recordCalls: Boolean = false, val smartAlerts: Boolean = false,
    val blockedWords: List<String> = emptyList(),
    val blockedCategories: List<String> = emptyList(),
) {
    val locked: Boolean get() = lockedAt != null
    fun bonusActive(): Boolean = bonusUntil?.isAfter(Instant.now()) == true
    /** Minutes allowed today, in the family's own timezone (not necessarily this phone's): a one-day change wins over the weekly schedule. */
    fun todayLimit(): Int {
        val today = LocalDate.now(FamilyZone.current)
        return if (todayMinutes != null && todayDate == today.toString()) todayMinutes else weekly[today.dayOfWeek.value - 1]
    }
}
/** The app-category keys the child's phone can report (Android's own Play Store categories), with a label for the parent app. */
object AppCategories {
    val ALL = listOf("games" to "Games", "social" to "Social", "video" to "Video & streaming", "music" to "Music & audio", "news" to "News & reading", "photo" to "Photo & camera", "productivity" to "Productivity", "maps" to "Maps & navigation")
}
data class SessionRow(val id: String, val created: Instant?, val updated: Instant?, val device: String, val ip: String?, val current: Boolean)
data class FamilyMember(val userId: String, val email: String, val name: String?, val role: String, val isMe: Boolean)
data class InviteRow(val id: String, val email: String, val role: String, val status: String, val expires: Instant?)
data class NewInvite(val token: String, val expires: Instant)
data class AccessCode(val code: String, val expires: Instant, val minutes: Int)
data class LocPoint(val lat: Double, val lng: Double, val accuracyM: Double?, val recordedAt: Instant?)
data class InstApp(val packageId: String, val name: String, val firstSeen: Instant?)
data class AppRule(val packageId: String, val rule: String, val minutes: Int?)
data class UsageApp(val name: String, val seconds: Int, val packageId: String? = null)
data class DayTotal(val date: LocalDate, val seconds: Int)
data class Notice(val id: String, val title: String, val body: String, val createdAt: Instant?, val type: String, val severity: String, val childId: String? = null)
data class NewCode(val code: String, val expiresAt: Instant)
data class ActivityRow(val packageId: String, val appName: String, val title: String, val startedAt: Instant, val endedAt: Instant)
data class CallLogRow(val number: String, val direction: String, val startedAt: Instant?, val durationSec: Int?)
data class SmsLogRow(val number: String, val direction: String, val sentAt: Instant?)
data class MessageLogRow(val appName: String, val body: String, val occurredAt: Instant?)
data class NumberRule(val id: String, val number: String, val label: String?, val action: String)
data class ContentAlertRow(val id: String, val appName: String, val risk: String, val category: String, val snippet: String, val screenshotPath: String?, val createdAt: Instant?)
data class CallRecordingRow(val id: String, val number: String?, val startedAt: Instant?, val durationSec: Int?, val audioPath: String, val note: String?)

private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k, "").ifEmpty { null }
private fun JSONObject.instant(k: String): Instant? = str(k)?.let { try { OffsetDateTime.parse(it).toInstant() } catch (e: Exception) { null } }
private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** Everything the parent app asks the database. The database's own rules decide what is allowed. */
class ParentRepo(val client: SupabaseClient) {

    suspend fun me(): ApiResult<Me> = client.rpc("get_my_context").map { v ->
        val j = v as JSONObject
        Me(j.str("email"), j.optBoolean("email_verified", false), j.str("family_id"), j.str("family_name"), j.str("role"))
    }

    suspend fun createFamily(name: String): ApiResult<String> {
        val r = client.rpc("create_my_family", JSONObject().put("p_name", name.trim())).map { it.toString().trim('"') }
        if (r is ApiResult.Ok) {
            // Make "today" mean the same thing to the database and to the family's phones.
            client.update("families", "id=eq.${r.value}", JSONObject().put("timezone", ZoneId.systemDefault().id))
        }
        return r
    }

    suspend fun children(): ApiResult<List<ChildRow>> =
        client.select("children", "select=id,name,daily_limit_minutes,location_sharing_enabled&order=created_at.asc").map { a ->
            a.objects().map { ChildRow(it.getString("id"), it.getString("name"), if (it.isNull("daily_limit_minutes")) null else it.getInt("daily_limit_minutes"), it.optBoolean("location_sharing_enabled", false)) }
        }

    suspend fun devices(): ApiResult<List<DeviceRow>> =
        client.select("devices", "select=id,child_id,name,status,last_seen_at,approved_at,pending_expires_at,battery_level,permissions,app_version&status=neq.revoked&order=created_at.asc").map { a ->
            val now = Instant.now()
            a.objects().filterNot { o ->
                o.optString("status", "") == "pending" && o.instant("pending_expires_at")?.isBefore(now) == true
            }.map { o ->
                val perms = o.optJSONObject("permissions")
                val ok = if (perms == null || perms.length() == 0) null else perms.keys().asSequence().all { perms.optBoolean(it, false) }
                DeviceRow(
                    o.getString("id"), o.getString("child_id"), o.optString("name", "Phone"), o.optString("status", ""),
                    o.instant("last_seen_at"), !o.isNull("approved_at"), o.instant("pending_expires_at"),
                    if (o.isNull("battery_level")) null else o.getInt("battery_level"), ok, o.str("app_version"),
                )
            }
        }

    suspend fun addChild(familyId: String, name: String): ApiResult<ChildRow> =
        client.insert("children", JSONObject().put("family_id", familyId).put("name", name.trim())).map { a ->
            val o = a.getJSONObject(0)
            ChildRow(o.getString("id"), o.getString("name"), null)
        }

    /** Removes the child, their linked phones and their saved screen-time records. Only a family admin may do this. */
    suspend fun deleteChild(childId: String): ApiResult<Unit> =
        client.delete("children", "id=eq.$childId")

    /** Permanently deletes the signed-in account. The database needs the account's own email typed to confirm. */
    suspend fun deleteAccount(confirmEmail: String): ApiResult<Unit> =
        client.rpc("delete_my_account", JSONObject().put("p_confirm_email", confirmEmail.trim())).map { Unit }

    suspend fun createCode(childId: String): ApiResult<NewCode> =
        client.rpc("create_pairing_code", JSONObject().put("p_child_id", childId)).map { v ->
            val o = if (v is JSONArray) v.getJSONObject(0) else v as JSONObject
            NewCode(o.getString("pairing_code"), OffsetDateTime.parse(o.getString("code_expires_at")).toInstant())
        }

    /** ok=true when approved. Otherwise [error] is a short word and [attemptsLeft] may be set. */
    data class Approval(val ok: Boolean, val error: String?, val attemptsLeft: Int?)

    suspend fun approve(deviceId: String, pin: String): ApiResult<Approval> =
        client.rpc("approve_device_pairing", JSONObject().put("p_device_id", deviceId).put("p_pin", pin)).map { v ->
            val o = v as JSONObject
            Approval(o.optBoolean("ok", false), o.str("error"), if (o.has("attempts_left")) o.optInt("attempts_left") else null)
        }

    suspend fun revoke(deviceId: String): ApiResult<Unit> =
        client.rpc("revoke_device", JSONObject().put("p_device_id", deviceId)).map { Unit }

    suspend fun setDailyLimit(childId: String, minutes: Int?): ApiResult<Unit> =
        client.update("children", "id=eq.$childId", JSONObject().put("daily_limit_minutes", minutes ?: JSONObject.NULL))

    suspend fun usageForDay(childId: String, day: LocalDate): ApiResult<List<UsageApp>> =
        client.select("app_usage_daily", "select=app_name,seconds,package_id&child_id=eq.$childId&usage_date=eq.$day").map { a ->
            // One row per device, not per app - a child with more than one linked device (or one that was
            // reinstalled, which gets a new device row) can have the same app split across two rows for the
            // same day. Merge by package_id so each app only ever shows once, with its total time across every
            // device, before applying the order/limit the screen expects.
            val byPkg = LinkedHashMap<String, UsageApp>()
            a.objects().forEach { o ->
                val pkg = o.str("package_id") ?: ""
                val name = o.getString("app_name")
                val secs = o.getInt("seconds")
                val existing = byPkg[pkg]
                byPkg[pkg] = if (existing == null) UsageApp(name, secs, pkg) else existing.copy(seconds = existing.seconds + secs)
            }
            byPkg.values.sortedByDescending { it.seconds }
        }

    /** Total seconds per day for the last [days] days, oldest first, with zero for days without data. */
    suspend fun usageWeek(childId: String, today: LocalDate, days: Int = 7): ApiResult<List<DayTotal>> {
        val from = today.minusDays((days - 1).toLong())
        return client.select("app_usage_daily", "select=usage_date,seconds&child_id=eq.$childId&usage_date=gte.$from").map { a ->
            val sums = HashMap<LocalDate, Int>()
            a.objects().forEach { o ->
                val d = LocalDate.parse(o.getString("usage_date"))
                sums[d] = (sums[d] ?: 0) + o.getInt("seconds")
            }
            (0 until days).map { i -> val d = from.plusDays(i.toLong()); DayTotal(d, sums[d] ?: 0) }
        }
    }

    // ───────── controls saved for each child (the Kids app will obey them in a later build) ─────────

    private fun parseControls(o: JSONObject): Controls {
        val w = o.optJSONObject("weekly_limits")
        val keys = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        return Controls(
            lockedAt = o.instant("locked_at"), lockMode = o.optString("lock_mode", "emergency_only"), bonusUntil = o.instant("bonus_until"),
            dailyEnabled = o.optBoolean("daily_limit_enabled", false),
            weekly = keys.map { w?.optInt(it, 120) ?: 120 },
            todayMinutes = if (o.isNull("today_limit_minutes")) null else o.optInt("today_limit_minutes"),
            todayDate = o.str("today_limit_date"),
            downtimeEnabled = o.optBoolean("downtime_enabled", false),
            downtimeStart = (o.str("downtime_start") ?: "21:00").take(5), downtimeEnd = (o.str("downtime_end") ?: "07:00").take(5),
            schoolEnabled = o.optBoolean("school_enabled", false),
            schoolStart = (o.str("school_start") ?: "08:00").take(5), schoolEnd = (o.str("school_end") ?: "15:00").take(5),
            webFilter = o.optString("web_filter", "explicit"), safesearch = o.optString("safesearch", "filter"),
            emergency = (o.optJSONArray("emergency_contacts") ?: JSONArray()).objects().map { it.optString("name", "") to it.optString("number", "") }.filter { it.second.isNotBlank() },
            monitorCalls = o.optBoolean("monitor_calls_enabled", false), monitorMessages = o.optBoolean("monitor_messages_enabled", false),
            callsIncoming = o.optBoolean("calls_incoming_enabled", true), callsOutgoing = o.optBoolean("calls_outgoing_enabled", true),
            recordCalls = o.optBoolean("record_calls_enabled", false), smartAlerts = o.optBoolean("smart_alerts_enabled", false),
            blockedWords = (o.optJSONArray("blocked_words") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optString(it) } },
            blockedCategories = (o.optJSONArray("blocked_categories") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optString(it) } },
        )
    }

    suspend fun controls(childId: String): ApiResult<Controls?> =
        client.select("child_controls", "select=*&child_id=eq.$childId").map { a -> a.objects().firstOrNull()?.let { parseControls(it) } }

    suspend fun updateControls(childId: String, patch: JSONObject): ApiResult<Unit> =
        client.update("child_controls", "child_id=eq.$childId", patch)

    suspend fun setEmergencyContacts(childId: String, list: List<Pair<String, String>>): ApiResult<Unit> =
        updateControls(childId, JSONObject().put("emergency_contacts", JSONArray().also { a -> list.forEach { (n, num) -> a.put(JSONObject().put("name", n).put("number", num)) } }))

    /** The parent's own "Blocked words" list - on top of the app's small built-in profanity baseline, checked
     *  against chat messages and browser addresses/searches on the child's phone either way. */
    suspend fun setBlockedWords(childId: String, words: List<String>): ApiResult<Unit> =
        updateControls(childId, JSONObject().put("blocked_words", JSONArray().also { a -> words.forEach { a.put(it) } }))

    /** Block a whole kind of app (Games, Social, Video...) instead of one at a time. An app the parent has
     *  separately allowed or given its own time limit to is left alone even if its category is blocked. */
    suspend fun setBlockedCategories(childId: String, categories: List<String>): ApiResult<Unit> =
        updateControls(childId, JSONObject().put("blocked_categories", JSONArray().also { a -> categories.forEach { a.put(it) } }))

    // ───────────────────────────────── safe zones (geofences) ─────────────────────────────────
    data class Geofence(val id: String, val childId: String?, val name: String, val lat: Double, val lng: Double, val radiusM: Int, val notifyOn: String, val enabled: Boolean)

    /** [childId] null means "every child in the family". */
    suspend fun geofences(familyId: String): ApiResult<List<Geofence>> =
        client.select("geofences", "select=id,child_id,name,lat,lng,radius_m,notify_on,enabled&family_id=eq.$familyId&order=created_at.desc").map { a ->
            a.objects().map { Geofence(it.getString("id"), if (it.isNull("child_id")) null else it.getString("child_id"), it.optString("name"), it.optDouble("lat"), it.optDouble("lng"), it.optInt("radius_m"), it.optString("notify_on", "both"), it.optBoolean("enabled", true)) }
        }

    suspend fun addGeofence(familyId: String, childId: String?, name: String, lat: Double, lng: Double, radiusM: Int): ApiResult<Unit> =
        client.insert(
            "geofences",
            JSONObject().put("family_id", familyId).put("child_id", childId ?: JSONObject.NULL).put("name", name)
                .put("lat", lat).put("lng", lng).put("radius_m", radiusM).put("notify_on", "both"),
        ).map { Unit }

    suspend fun deleteGeofence(id: String): ApiResult<Unit> = client.delete("geofences", "id=eq.$id")

    suspend fun setGeofenceEnabled(id: String, enabled: Boolean): ApiResult<Unit> =
        client.update("geofences", "id=eq.$id", JSONObject().put("enabled", enabled))

    // ───────────────────────────────── family pause ─────────────────────────────────
    /** One tap to lock every child in the family at once (reuses the same per-child lock every "Lock now" button
     *  already uses) - and one tap to undo it. Matches the per-child lock either way: it does not change bonus
     *  time or any other setting, it only sets/clears locked_at for everyone. */
    suspend fun familyPause(childIds: List<String>, lock: Boolean): ApiResult<Unit> {
        for (id in childIds) {
            val r = updateControls(id, JSONObject().put("locked_at", if (lock) Instant.now().toString() else JSONObject.NULL))
            if (r is ApiResult.Err) return r
        }
        return ApiResult.Ok(Unit)
    }

    // ───────── calls, messages, smart alerts, call recordings ─────────

    suspend fun callLog(childId: String, limit: Int = 100): ApiResult<List<CallLogRow>> =
        client.select("call_log", "select=number,direction,started_at,duration_sec&child_id=eq.$childId&order=started_at.desc&limit=$limit").map { a ->
            a.objects().map { CallLogRow(it.optString("number", ""), it.optString("direction", ""), it.instant("started_at"), if (it.isNull("duration_sec")) null else it.optInt("duration_sec")) }
        }

    suspend fun smsLog(childId: String, limit: Int = 100): ApiResult<List<SmsLogRow>> =
        client.select("sms_log", "select=number,direction,sent_at&child_id=eq.$childId&order=sent_at.desc&limit=$limit").map { a ->
            a.objects().map { SmsLogRow(it.optString("number", ""), it.optString("direction", ""), it.instant("sent_at")) }
        }

    /** The full on-screen text log — every chat/social message and every site visited, not just flagged ones. */
    suspend fun messageLog(childId: String, limit: Int = 150): ApiResult<List<MessageLogRow>> =
        client.select("message_log", "select=app_name,body,occurred_at&child_id=eq.$childId&order=occurred_at.desc&limit=$limit").map { a ->
            a.objects().map { MessageLogRow(it.optString("app_name", ""), it.optString("body", ""), it.instant("occurred_at")) }
        }

    suspend fun numberRules(childId: String): ApiResult<List<NumberRule>> =
        client.select("call_number_rules", "select=id,number,label,action&child_id=eq.$childId&order=created_at.desc").map { a ->
            a.objects().map { NumberRule(it.getString("id"), it.optString("number", ""), it.str("label"), it.optString("action", "block")) }
        }

    suspend fun addNumberRule(familyId: String, childId: String, number: String, label: String?, action: String): ApiResult<Unit> =
        client.insert(
            "call_number_rules",
            JSONObject().put("family_id", familyId).put("child_id", childId).put("number", number.trim())
                .put("label", if (label.isNullOrBlank()) JSONObject.NULL else label.trim()).put("action", action),
        ).map { Unit }

    suspend fun removeNumberRule(id: String): ApiResult<Unit> = client.delete("call_number_rules", "id=eq.$id")

    suspend fun contentAlerts(childId: String, limit: Int = 100): ApiResult<List<ContentAlertRow>> =
        client.select("content_alerts", "select=id,app_name,risk,category,snippet,screenshot_path,created_at&child_id=eq.$childId&order=created_at.desc&limit=$limit").map { a ->
            a.objects().map { ContentAlertRow(it.getString("id"), it.optString("app_name", ""), it.optString("risk", "low"), it.optString("category", ""), it.str("snippet") ?: "", it.str("screenshot_path"), it.instant("created_at")) }
        }

    suspend fun alertScreenshot(path: String): ApiResult<ByteArray> =
        client.downloadObject("content-alerts", path)

    suspend fun callRecordings(childId: String, limit: Int = 100): ApiResult<List<CallRecordingRow>> =
        client.select("call_recordings", "select=id,number,started_at,duration_sec,audio_path,note&child_id=eq.$childId&order=started_at.desc&limit=$limit").map { a ->
            a.objects().map { CallRecordingRow(it.getString("id"), it.str("number"), it.instant("started_at"), if (it.isNull("duration_sec")) null else it.optInt("duration_sec"), it.getString("audio_path"), it.str("note")) }
        }

    suspend fun recordingAudio(path: String): ApiResult<ByteArray> = client.downloadObject("call-recordings", path)

    // ───────── live screen ─────────

    /** The family's own configured timezone, read straight from the database (RLS lets any family member read their own family's row). */
    suspend fun familyTimezone(familyId: String): ApiResult<String?> =
        client.select("families", "select=timezone&id=eq.$familyId").map { a -> a.objects().firstOrNull()?.str("timezone") }

    /** Whether the "forgot your password" phone unlock code is already set up (never returns the code itself). */
    suspend fun recoveryStatus(familyId: String): ApiResult<RecoveryStatus> =
        client.rpc("family_recovery_status", JSONObject().put("fid", familyId)).map { v ->
            val o = v as? JSONObject
            RecoveryStatus(o?.optBoolean("enrolled", false) == true, if (o?.isNull("created_at") == false) o.optString("created_at", "") else null)
        }

    /** Sets up (or replaces) the code. Returns the secret ONCE — show it to the parent, never fetch it again. */
    suspend fun recoveryEnroll(familyId: String): ApiResult<RecoveryEnrollment> =
        client.rpc("family_recovery_enroll", JSONObject().put("fid", familyId)).map { v ->
            val o = v as JSONObject
            RecoveryEnrollment(o.getString("secret"), o.getString("otpauth_url"), o.optInt("period_sec", 900))
        }

    /** Confirms the parent copied the secret into their authenticator app correctly, without unlocking anything. */
    suspend fun recoveryConfirm(familyId: String, code: String): ApiResult<Boolean> =
        client.rpc("family_recovery_confirm", JSONObject().put("fid", familyId).put("code", code)).map { v -> (v as? JSONObject)?.optBoolean("ok", false) == true }

    /** Whether a family-wide master unlock code is set, and how long each use unlocks a phone for. Never returns the code itself. */
    suspend fun masterCodeStatus(familyId: String): ApiResult<MasterCodeStatus> =
        client.rpc("family_master_code_status", JSONObject().put("p_family_id", familyId)).map { v ->
            val o = v as? JSONObject
            MasterCodeStatus(o?.optBoolean("is_set", false) == true, o?.optInt("minutes", 60) ?: 60)
        }

    /** Sets (or replaces) the family's master code - works on any of this family's children's phones until changed. Admin only. */
    suspend fun setMasterCode(familyId: String, code: String, minutes: Int): ApiResult<Unit> =
        client.rpc("set_family_master_code", JSONObject().put("p_family_id", familyId).put("p_code", code).put("p_minutes", minutes)).map { Unit }

    /** Turns the master code off, without affecting per-child access codes. Admin only. */
    suspend fun clearMasterCode(familyId: String): ApiResult<Unit> =
        client.rpc("clear_family_master_code", JSONObject().put("p_family_id", familyId)).map { Unit }

    /** The silent text log: which app was open and what its on-screen title said. No picture is ever part of this. */
    suspend fun activityLog(childId: String, day: LocalDate): ApiResult<List<ActivityRow>> {
        val from = day.atStartOfDay(FamilyZone.current).toInstant()
        val to = from.plusSeconds(86_400)
        return client.select(
            "app_activity_log",
            "select=package_id,app_name,title,started_at,ended_at&child_id=eq.$childId&started_at=gte.$from&started_at=lt.$to&order=started_at.desc&limit=300",
        ).map { a ->
            a.objects().mapNotNull { o ->
                val s = o.instant("started_at"); val e = o.instant("ended_at")
                if (s == null || e == null) null
                else ActivityRow(o.optString("package_id", ""), o.optString("app_name").ifBlank { o.optString("package_id", "") }, o.optString("title", ""), s, e)
            }
        }
    }

    suspend fun lock(childId: String, on: Boolean): ApiResult<Unit> =
        updateControls(childId, JSONObject().put("locked_at", if (on) Instant.now().toString() else JSONObject.NULL))

    /** Giving bonus time also unlocks a manually locked phone, like Family Link. */
    suspend fun setBonus(childId: String, minutes: Int?): ApiResult<Unit> {
        val p = JSONObject().put("bonus_until", if (minutes == null) JSONObject.NULL else Instant.now().plusSeconds(minutes * 60L).toString())
        if (minutes != null) p.put("locked_at", JSONObject.NULL)
        return updateControls(childId, p)
    }

    suspend fun setLocationSharing(childId: String, on: Boolean): ApiResult<Unit> =
        client.update("children", "id=eq.$childId", JSONObject().put("location_sharing_enabled", on))

    suspend fun renameDevice(deviceId: String, name: String): ApiResult<Unit> =
        client.update("devices", "id=eq.$deviceId", JSONObject().put("name", name.trim()))

    suspend fun installedApps(childId: String): ApiResult<List<InstApp>> =
        client.select("installed_apps", "select=package_id,name,first_seen_at&child_id=eq.$childId&uninstalled_at=is.null&order=name.asc").map { a ->
            a.objects().map { InstApp(it.getString("package_id"), it.optString("name", it.getString("package_id")), it.instant("first_seen_at")) }
                .distinctBy { it.packageId }
        }

    suspend fun appRules(childId: String): ApiResult<List<AppRule>> =
        client.select("app_rules", "select=package_id,rule,daily_limit_minutes&child_id=eq.$childId").map { a ->
            a.objects().map { AppRule(it.getString("package_id"), it.getString("rule"), if (it.isNull("daily_limit_minutes")) null else it.getInt("daily_limit_minutes")) }
        }

    /** rule: "block", "limit" (with minutes), "allow" (unlimited) or null to remove the rule. */
    suspend fun setAppRule(familyId: String, childId: String, app: InstApp, rule: String?, minutes: Int?): ApiResult<Unit> {
        val d = client.delete("app_rules", "child_id=eq.$childId&package_id=eq.${java.net.URLEncoder.encode(app.packageId, "UTF-8")}")
        if (d is ApiResult.Err || rule == null) return d
        val row = JSONObject().put("family_id", familyId).put("child_id", childId).put("package_id", app.packageId)
            .put("app_name", app.name.take(120).ifBlank { app.packageId }).put("category", "other").put("rule", rule)
        if (rule == "limit") row.put("daily_limit_minutes", minutes ?: 30)
        return client.insert("app_rules", row).map { Unit }
    }

    suspend fun sessions(): ApiResult<List<SessionRow>> =
        client.rpc("list_my_sessions").map { v ->
            val a = v as? JSONArray ?: JSONArray()
            a.objects().map { o ->
                val ua = o.str("user_agent") ?: ""
                val dev = Regex("\\(([^)]*)\\)").find(ua)?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: ua.ifBlank { "Unknown device" }
                SessionRow(o.getString("id"), o.instant("created_at"), o.instant("updated_at"), dev, o.str("ip"), o.optBoolean("is_current", false))
            }
        }

    suspend fun revokeSession(id: String): ApiResult<Unit> =
        client.rpc("revoke_my_session", JSONObject().put("p_session_id", id)).map { Unit }

    private fun firstRow(v: Any?): JSONObject? = when (v) { is JSONArray -> v.optJSONObject(0); is JSONObject -> v; else -> null }

    suspend fun familyMembers(): ApiResult<List<FamilyMember>> =
        client.rpc("list_family_members").map { v ->
            (v as? JSONArray ?: JSONArray()).objects().map { FamilyMember(it.getString("user_id"), it.optString("email", ""), it.str("display_name"), it.optString("role", "parent"), it.optBoolean("is_me", false)) }
        }

    suspend fun familyInvites(): ApiResult<List<InviteRow>> =
        client.rpc("list_family_invites").map { v ->
            (v as? JSONArray ?: JSONArray()).objects().map { InviteRow(it.getString("id"), it.optString("email", ""), it.optString("role", "parent"), it.optString("status", ""), it.instant("expires_at")) }
        }

    suspend fun createInvite(email: String, role: String): ApiResult<NewInvite> =
        client.rpc("create_family_invite", JSONObject().put("p_email", email.trim()).put("p_role", role)).map { v ->
            val o = firstRow(v)!!
            NewInvite(o.getString("invite_token"), OffsetDateTime.parse(o.getString("invite_expires_at")).toInstant())
        }

    suspend fun revokeInvite(id: String): ApiResult<Unit> = client.rpc("revoke_family_invite", JSONObject().put("p_invite_id", id)).map { Unit }
    suspend fun removeMember(userId: String): ApiResult<Unit> = client.rpc("remove_member", JSONObject().put("p_user_id", userId)).map { Unit }
    suspend fun setMemberRole(userId: String, role: String): ApiResult<Unit> = client.rpc("set_member_role", JSONObject().put("p_user_id", userId).put("p_role", role)).map { Unit }
    suspend fun acceptInvite(token: String): ApiResult<Unit> = client.rpc("accept_family_invite", JSONObject().put("p_token", token.trim())).map { Unit }

    suspend fun createAccessCode(childId: String, minutes: Int): ApiResult<AccessCode> =
        client.rpc("create_access_code", JSONObject().put("p_child_id", childId).put("p_minutes", minutes)).map { v ->
            val o = firstRow(v)!!
            AccessCode(o.getString("code"), OffsetDateTime.parse(o.getString("expires_at")).toInstant(), o.optInt("minutes", minutes))
        }

    suspend fun latestLocation(childId: String): ApiResult<LocPoint?> =
        client.select("latest_child_locations", "select=lat,lng,accuracy_m,recorded_at&child_id=eq.$childId").map { a ->
            a.objects().firstOrNull()?.let { LocPoint(it.getDouble("lat"), it.getDouble("lng"), if (it.isNull("accuracy_m")) null else it.getDouble("accuracy_m"), it.instant("recorded_at")) }
        }

    /** Up to 100 so the Notifications page has something real to scroll through, not just the last handful. */
    suspend fun notices(): ApiResult<List<Notice>> =
        client.select("notifications", "select=id,title,body,created_at,type,severity,child_id&order=created_at.desc&limit=100").map { a ->
            a.objects().map { Notice(it.getString("id"), it.optString("title", ""), it.optString("body", ""), it.instant("created_at"), it.optString("type", "device_event"), it.optString("severity", "info"), if (it.isNull("child_id")) null else it.optString("child_id")) }
        }

    suspend fun deleteNotice(id: String): ApiResult<Unit> = client.delete("notifications", "id=eq.$id")
    suspend fun deleteAllNotices(): ApiResult<Unit> = client.delete("notifications", "id=not.is.null")
}
