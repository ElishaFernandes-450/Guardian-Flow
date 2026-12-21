package com.guardianflow.child

import android.content.Context
import android.content.SharedPreferences
import android.provider.CallLog
import android.provider.Telephony
import com.guardianflow.core.net.ApiResult
import com.guardianflow.core.perm.Perm
import com.guardianflow.core.perm.PermissionChecks
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Keeps only digits, and only the last 10, so "+1 (555) 123-4567" and "555-123-4567" are recognised as the same number. */
fun normalizePhoneNumber(raw: String?): String {
    val digits = (raw ?: "").filter { it.isDigit() }
    return if (digits.length > 10) digits.takeLast(10) else digits
}

/**
 * Reads new entries from Android's own call log and SMS log since the last check, and queues them for upload.
 * Metadata only - who, when, how long for a call - never a text message's words and never a call's audio.
 * Only runs at all when a parent has turned "Monitor calls & messages" on for this child, and only touches
 * calls/texts this phone's own permission screen allows it to see.
 */
object CallSmsScanner {
    /** True when both the parent wants this and the phone has granted the one permission it needs. */
    fun active(ctx: Context, controls: JSONObject?): Boolean =
        controls != null && (controls.optBoolean("monitor_calls_enabled", false) || controls.optBoolean("monitor_messages_enabled", false)) &&
            PermissionChecks.isGranted(ctx, Perm.CALLS_MESSAGES)

    fun scanCalls(ctx: Context, prefs: SharedPreferences, controls: JSONObject): JSONArray {
        val out = JSONArray()
        if (!controls.optBoolean("monitor_calls_enabled", false)) return out
        if (!PermissionChecks.isGranted(ctx, Perm.CALLS_MESSAGES)) return out
        val since = prefs.getLong("call_log_since", System.currentTimeMillis() - 60_000L)
        var newest = since
        try {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                "${CallLog.Calls.DATE} > ?", arrayOf(since.toString()), "${CallLog.Calls.DATE} ASC",
            )?.use { cur ->
                val incoming = controls.optBoolean("calls_incoming_enabled", true)
                val outgoing = controls.optBoolean("calls_outgoing_enabled", true)
                while (cur.moveToNext()) {
                    val number = cur.getString(0) ?: "unknown"
                    val type = cur.getInt(1)
                    val date = cur.getLong(2)
                    val dur = cur.getInt(3)
                    val direction = when (type) {
                        CallLog.Calls.INCOMING_TYPE -> "incoming"
                        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                        else -> "missed"
                    }
                    if (direction == "incoming" && !incoming) { if (date > newest) newest = date; continue }
                    if (direction == "outgoing" && !outgoing) { if (date > newest) newest = date; continue }
                    out.put(JSONObject().put("number", number).put("direction", direction).put("started_at", date).put("duration", dur))
                    if (date > newest) newest = date
                }
            }
        } catch (e: Exception) { /* permission revoked mid-flight, or this phone's dialer differs - just skip this round */ }
        prefs.edit().putLong("call_log_since", newest).apply()
        return out
    }

    fun scanSms(ctx: Context, prefs: SharedPreferences, controls: JSONObject): JSONArray {
        val out = JSONArray()
        if (!controls.optBoolean("monitor_messages_enabled", false)) return out
        if (!PermissionChecks.isGranted(ctx, Perm.CALLS_MESSAGES)) return out
        val since = prefs.getLong("sms_log_since", System.currentTimeMillis() - 60_000L)
        var newest = since
        try {
            ctx.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.TYPE, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} > ?", arrayOf(since.toString()), "${Telephony.Sms.DATE} ASC",
            )?.use { cur ->
                while (cur.moveToNext()) {
                    val addr = cur.getString(0) ?: "unknown"
                    val type = cur.getInt(1)
                    val date = cur.getLong(2)
                    // Telephony.Sms.MESSAGE_TYPE_INBOX = 1 (incoming), MESSAGE_TYPE_SENT = 2 (outgoing) - others skipped (drafts, etc).
                    val direction = when (type) { 1 -> "incoming"; 2 -> "outgoing"; else -> null } ?: continue
                    out.put(JSONObject().put("number", addr).put("direction", direction).put("sent_at", date))
                    if (date > newest) newest = date
                }
            }
        } catch (e: Exception) { /* skip this round */ }
        prefs.edit().putLong("sms_log_since", newest).apply()
        return out
    }
}

/** Sends any newly-scanned call/SMS metadata rows. Called right after scanCalls/scanSms each pass. */
suspend fun ChildRepo.uploadCallSms(familyId: String, childId: String, deviceId: String, calls: JSONArray, sms: JSONArray): ApiResult<Unit> {
    for (i in 0 until calls.length()) {
        val o = calls.optJSONObject(i) ?: continue
        val row = JSONObject()
            .put("family_id", familyId).put("child_id", childId).put("device_id", deviceId)
            .put("direction", o.optString("direction")).put("number", o.optString("number").take(40))
            .put("started_at", Instant.ofEpochMilli(o.optLong("started_at")).toString())
            .put("duration_sec", o.optInt("duration"))
        val r = client.insert("call_log", row)
        if (r is ApiResult.Err) return r
    }
    for (i in 0 until sms.length()) {
        val o = sms.optJSONObject(i) ?: continue
        val row = JSONObject()
            .put("family_id", familyId).put("child_id", childId).put("device_id", deviceId)
            .put("direction", o.optString("direction")).put("number", o.optString("number").take(40))
            .put("sent_at", Instant.ofEpochMilli(o.optLong("sent_at")).toString())
        val r = client.insert("sms_log", row)
        if (r is ApiResult.Err) return r
    }
    return ApiResult.Ok(Unit)
}
