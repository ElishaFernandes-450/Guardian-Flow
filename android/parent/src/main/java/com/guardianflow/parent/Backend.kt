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

data class Me(val email: String?, val verified: Boolean, val familyId: String?, val familyName: String?, val role: String?)
data class ChildRow(val id: String, val name: String, val dailyLimitMinutes: Int?)
data class DeviceRow(
    val id: String, val childId: String, val name: String, val status: String,
    val lastSeen: Instant?, val approved: Boolean, val pendingExpires: Instant?, val battery: Int?, val switchesOk: Boolean?,
) {
    val isPending: Boolean get() = status == "pending"
    val isActive: Boolean get() = status == "active"
}
data class UsageApp(val name: String, val seconds: Int)
data class DayTotal(val date: LocalDate, val seconds: Int)
data class Notice(val title: String, val body: String, val createdAt: Instant?)
data class NewCode(val code: String, val expiresAt: Instant)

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
        client.select("children", "select=id,name,daily_limit_minutes&order=created_at.asc").map { a ->
            a.objects().map { ChildRow(it.getString("id"), it.getString("name"), if (it.isNull("daily_limit_minutes")) null else it.getInt("daily_limit_minutes")) }
        }

    suspend fun devices(): ApiResult<List<DeviceRow>> =
        client.select("devices", "select=id,child_id,name,status,last_seen_at,approved_at,pending_expires_at,battery_level,permissions&status=neq.revoked&order=created_at.asc").map { a ->
            val now = Instant.now()
            a.objects().filterNot { o ->
                o.optString("status", "") == "pending" && o.instant("pending_expires_at")?.isBefore(now) == true
            }.map { o ->
                val perms = o.optJSONObject("permissions")
                val ok = if (perms == null || perms.length() == 0) null else perms.keys().asSequence().all { perms.optBoolean(it, false) }
                DeviceRow(
                    o.getString("id"), o.getString("child_id"), o.optString("name", "Phone"), o.optString("status", ""),
                    o.instant("last_seen_at"), !o.isNull("approved_at"), o.instant("pending_expires_at"),
                    if (o.isNull("battery_level")) null else o.getInt("battery_level"), ok,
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
        client.select("app_usage_daily", "select=app_name,seconds&child_id=eq.$childId&usage_date=eq.$day&order=seconds.desc").map { a ->
            a.objects().map { UsageApp(it.getString("app_name"), it.getInt("seconds")) }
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

    suspend fun notices(): ApiResult<List<Notice>> =
        client.select("notifications", "select=title,body,created_at&order=created_at.desc&limit=20").map { a ->
            a.objects().map { Notice(it.optString("title", ""), it.optString("body", ""), it.instant("created_at")) }
        }
}
