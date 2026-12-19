package com.guardianflow.child

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.net.ErrorText
import com.guardianflow.core.net.PrefsSessionStore
import com.guardianflow.core.net.SupabaseClient
import com.guardianflow.core.net.SupabaseConfig
import com.guardianflow.core.net.map
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

object ChildDeps {
    class Deps(val prefs: SharedPreferences, val client: SupabaseClient, val repo: ChildRepo, val host: String)

    @Volatile private var inst: Deps? = null

    fun get(ctx: Context): Deps = inst ?: synchronized(this) {
        inst ?: build(ctx.applicationContext).also { inst = it }
    }

    private fun build(ctx: Context): Deps {
        val prefs = ctx.getSharedPreferences("gf_child", Context.MODE_PRIVATE)
        val cfg = SupabaseConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY)
        val client = SupabaseClient(cfg, PrefsSessionStore(ctx, "gf_child_session"))
        val host = cfg.baseUrl.removePrefix("https://").substringBefore("/").ifEmpty { "not set" }
        return Deps(prefs, client, ChildRepo(client, prefs), host)
    }
}

private const val FAMILY_TZ_KEY = "family_tz"

/**
 * The family's configured timezone, as last learned from the server and cached here, so "today" means the
 * same thing on this phone as it does in the database and on the parent's dashboard — instead of silently
 * falling back to whichever timezone this particular device happens to be set to (which can disagree with the
 * family's own timezone, especially around midnight or when a device's clock/zone is travelling or misconfigured).
 */
fun cachedFamilyZone(prefs: SharedPreferences): ZoneId {
    val id = prefs.getString(FAMILY_TZ_KEY, null) ?: return ZoneId.systemDefault()
    return try { ZoneId.of(id) } catch (e: Exception) { ZoneId.systemDefault() }
}

internal fun cacheFamilyZone(prefs: SharedPreferences, zone: ZoneId) {
    prefs.edit().putString(FAMILY_TZ_KEY, zone.id).apply()
}

data class Redeemed(val deviceId: String, val pin: String, val expiresAtMs: Long, val childName: String, val familyName: String)
data class Linked(val deviceId: String, val childId: String, val familyId: String, val childName: String)

enum class PendingState { Missing, Waiting, Approved, Active }

class ChildRepo(internal val client: SupabaseClient, private val prefs: SharedPreferences) {

    val isConfigured: Boolean get() = client.isConfigured

    /** A random id for this install, kept so a reinstall can replace the same phone. */
    fun installId(): String {
        val existing = prefs.getString("install_id", null)
        if (existing != null) return existing
        val id = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("install_id", id).apply()
        return id
    }

    suspend fun redeem(code: String, deviceName: String, model: String, osVersion: String, appVersion: String): ApiResult<Redeemed> {
        if (!client.isConfigured) return ApiResult.Err("not_configured", ErrorText.friendly("not_configured", null, 0))
        // Always start from a fresh anonymous session so an old, unrelated login can never be reused.
        client.signOutLocal()
        val s = client.signInAnonymously()
        if (s is ApiResult.Err) return s
        val r = client.rpc(
            "redeem_pairing_code",
            JSONObject().put("p_code", code).put("p_device_name", deviceName).put("p_platform", "android")
                .put("p_model", model).put("p_os_version", osVersion).put("p_app_version", appVersion).put("p_install_id", installId()),
        )
        return when (r) {
            is ApiResult.Err -> { client.signOutLocal(); r }
            is ApiResult.Ok -> {
                val o = r.value as? JSONObject
                if (o == null || !o.optBoolean("ok", false)) {
                    client.signOutLocal()
                    val e = o?.optString("error", "") ?: ""
                    ApiResult.Err(e.ifEmpty { "bad_response" }, ErrorText.friendly(e, null, 0))
                } else ApiResult.Ok(
                    Redeemed(
                        o.getString("device_id"), o.getString("pin"),
                        OffsetDateTime.parse(o.getString("expires_at")).toInstant().toEpochMilli(),
                        o.optString("child_name", ""), o.optString("family_name", ""),
                    )
                )
            }
        }
    }

    /** Looks at this phone's own device row (the database only shows it its own). */
    suspend fun pendingState(): ApiResult<PendingState> =
        client.select("devices", "select=id,status,approved_at,pending_expires_at&limit=1").map { a ->
            val o = a.optJSONObject(0)
            when {
                o == null -> PendingState.Missing
                o.optString("status") == "active" -> PendingState.Active
                o.optString("status") == "pending" -> {
                    val exp = if (o.isNull("pending_expires_at")) 0L else OffsetDateTime.parse(o.getString("pending_expires_at")).toInstant().toEpochMilli()
                    if (exp < System.currentTimeMillis()) PendingState.Missing
                    else if (o.isNull("approved_at")) PendingState.Waiting else PendingState.Approved
                }
                else -> PendingState.Missing
            }
        }

    suspend fun confirm(): ApiResult<Linked> {
        val r = client.rpc("confirm_device_pairing")
        return when (r) {
            is ApiResult.Err -> r
            is ApiResult.Ok -> {
                val o = r.value as? JSONObject
                if (o == null || !o.optBoolean("ok", false)) {
                    val e = o?.optString("error", "") ?: ""
                    ApiResult.Err(e.ifEmpty { "bad_response" }, ErrorText.friendly(e, null, 0))
                } else ApiResult.Ok(Linked(o.getString("device_id"), o.getString("child_id"), o.getString("family_id"), o.optString("child_name", "")))
            }
        }
    }

    suspend fun decline(): ApiResult<Unit> {
        val r = client.rpc("decline_device_pairing").map { Unit }
        client.signOutLocal()
        return r
    }

    suspend fun heartbeat(battery: Int?, permissions: JSONObject, appVersion: String, osVersion: String, model: String): ApiResult<Unit> {
        val args = JSONObject().put("p_permissions", permissions).put("p_app_version", appVersion)
            .put("p_os_version", osVersion).put("p_model", model).put("p_synced", true)
        if (battery != null && battery in 0..100) args.put("p_battery", battery)
        return client.rpc("device_heartbeat", args).map { Unit }
    }

    /** The family's time zone, so "today" means the same to the phone and the database. */
    suspend fun timezone(): ZoneId? {
        val r = client.rpc("get_device_context")
        val tz = ((r as? ApiResult.Ok)?.value as? JSONObject)?.optString("timezone", "") ?: ""
        return try { if (tz.isEmpty()) null else ZoneId.of(tz) } catch (e: Exception) { null }
    }

    suspend fun uploadUsage(rows: JSONArray): ApiResult<Unit> =
        if (rows.length() == 0) ApiResult.Ok(Unit) else client.upsert("app_usage_daily", rows, "device_id,usage_date,package_id")

    fun signOutLocal() = client.signOutLocal()
}

/** Adds up how long each app was on screen today. Needs the "Usage access" switch. Reads app names only, never content. */
object UsageCollector {
    fun collect(ctx: Context, zone: ZoneId, familyId: String, childId: String, deviceId: String): JSONArray {
        val out = JSONArray()
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val today = LocalDate.now(zone)
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val stats = usm.queryAndAggregateUsageStats(start, System.currentTimeMillis()) ?: return out
        val pm = ctx.packageManager
        stats.values
            .filter { it.packageName != ctx.packageName && it.totalTimeInForeground >= 60_000L }
            .sortedByDescending { it.totalTimeInForeground }
            .take(40)
            .forEach { u ->
                val label = try { pm.getApplicationLabel(pm.getApplicationInfo(u.packageName, 0)).toString() }
                catch (e: PackageManager.NameNotFoundException) { u.packageName.substringAfterLast('.') }
                out.put(
                    JSONObject()
                        .put("family_id", familyId).put("child_id", childId).put("device_id", deviceId)
                        .put("usage_date", today.toString()).put("package_id", u.packageName.take(200))
                        .put("app_name", label.take(120).ifBlank { u.packageName.take(120) })
                        .put("category", "other").put("seconds", (u.totalTimeInForeground / 1000L).toInt().coerceIn(0, 86400))
                )
            }
        return out
    }
}
