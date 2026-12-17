package com.guardianflow.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A two-step login method (an authenticator app). */
data class MfaFactor(val id: String, val type: String, val status: String, val name: String)

/** What the person types into their authenticator app to finish setup. */
data class MfaEnrollment(val factorId: String, val secret: String, val uri: String)

/** Result of creating an account. */
sealed class SignUpOutcome {
    object SignedIn : SignUpOutcome()
    object NeedsEmailConfirmation : SignUpOutcome()
}

/**
 * Small, dependency-free client for Supabase Auth (GoTrue) and the database API (PostgREST).
 * Everything goes over HTTPS with the public "anon" key plus the signed-in person's own token;
 * the database's row-level security decides what each person may see or change.
 */
class SupabaseClient(private val cfg: SupabaseConfig, private val store: SessionStore) {

    val isConfigured: Boolean get() = cfg.isConfigured
    val hasSession: Boolean get() = store.accessToken != null && store.refreshToken != null
    val userId: String? get() = store.userId

    fun signOutLocal() = store.clear()

    /**
     * Ends the login on the server, not only on this phone. [scope]: "local" = this phone, "global" = every phone,
     * "others" = every phone except this one. For "local" this phone always forgets its login, even if the server could not be reached.
     */
    suspend fun signOut(scope: String = "local"): ApiResult<Unit> {
        val hadToken = store.accessToken != null && cfg.isConfigured
        val r = if (hadToken) raw("POST", "/auth/v1/logout?scope=$scope", "{}", useSession = true) else null
        val ok = r == null || (r is Raw.Http && (r.status in 200..299 || r.status == 401))
        if (scope == "local" || (scope == "global" && ok)) store.clear()
        return when {
            ok -> ApiResult.Ok(Unit)
            r is Raw.Http -> r.toErr()
            else -> ApiResult.Err("network", ErrorText.friendly("network", null, 0))
        }
    }

    // ───────── auth ─────────

    suspend fun signUp(email: String, password: String): ApiResult<SignUpOutcome> {
        val body = JSONObject().put("email", email.trim()).put("password", password)
        return when (val r = raw("POST", "/auth/v1/signup", body.toString(), useSession = false)) {
            is Raw.Fail -> r.toErr()
            is Raw.Http -> {
                if (r.status !in 200..299) return r.toErr()
                val j = parseObject(r.text)
                if (j != null && j.has("access_token")) { saveSession(j); ApiResult.Ok(SignUpOutcome.SignedIn) }
                else ApiResult.Ok(SignUpOutcome.NeedsEmailConfirmation)
            }
        }
    }

    suspend fun signIn(email: String, password: String): ApiResult<Unit> {
        val body = JSONObject().put("email", email.trim()).put("password", password)
        return sessionCall("/auth/v1/token?grant_type=password", body.toString())
    }

    // ───────── password reset and two-step login ─────────

    /** Asks the server to email a reset code. The server answers the same way whether or not the email has an account. */
    suspend fun recoverPassword(email: String): ApiResult<Unit> =
        when (val r = raw("POST", "/auth/v1/recover", JSONObject().put("email", email.trim()).toString(), useSession = false)) {
            is Raw.Fail -> r.toErr()
            is Raw.Http -> if (r.status in 200..299) ApiResult.Ok(Unit) else r.toErr()
        }

    /** Checks the emailed code. If it is right, this phone is signed in so a new password can be set. */
    suspend fun verifyRecoveryCode(email: String, code: String): ApiResult<Unit> =
        sessionCall("/auth/v1/verify", JSONObject().put("type", "recovery").put("email", email.trim()).put("token", code.trim()).toString())

    suspend fun updatePassword(newPassword: String): ApiResult<Unit> =
        authed("PUT", "/auth/v1/user", JSONObject().put("password", newPassword).toString()) { Unit }

    suspend fun mfaFactors(): ApiResult<List<MfaFactor>> =
        authed("GET", "/auth/v1/user", null) { text ->
            val a = JSONObject(text).optJSONArray("factors") ?: JSONArray()
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                MfaFactor(it.optString("id", ""), it.optString("factor_type", ""), it.optString("status", ""), it.optString("friendly_name", ""))
            }
        }

    suspend fun mfaEnroll(friendlyName: String): ApiResult<MfaEnrollment> =
        authed("POST", "/auth/v1/factors", JSONObject().put("factor_type", "totp").put("friendly_name", friendlyName).put("issuer", "Guardian Flow").toString()) { text ->
            val j = JSONObject(text)
            val t = j.getJSONObject("totp")
            MfaEnrollment(j.getString("id"), t.getString("secret"), t.getString("uri"))
        }

    /** Checks a 6-digit code. If it is right, this phone's login is upgraded to the stronger two-step level. */
    suspend fun mfaVerify(factorId: String, code: String): ApiResult<Unit> {
        val ch = authed("POST", "/auth/v1/factors/$factorId/challenge", "{}") { text -> JSONObject(text).getString("id") }
        if (ch is ApiResult.Err) return ch
        val challengeId = (ch as ApiResult.Ok).value
        return authed("POST", "/auth/v1/factors/$factorId/verify", JSONObject().put("challenge_id", challengeId).put("code", code.trim()).toString()) { text ->
            saveSession(JSONObject(text)); Unit
        }
    }

    suspend fun mfaUnenroll(factorId: String): ApiResult<Unit> =
        authed("DELETE", "/auth/v1/factors/$factorId", null) { Unit }

    /** A child phone signs in without an email. The database only lets such a session redeem a pairing code. */
    suspend fun signInAnonymously(): ApiResult<Unit> = sessionCall("/auth/v1/signup", "{}")

    private suspend fun sessionCall(path: String, body: String): ApiResult<Unit> =
        when (val r = raw("POST", path, body, useSession = false)) {
            is Raw.Fail -> r.toErr()
            is Raw.Http -> {
                val j = parseObject(r.text)
                if (r.status in 200..299 && j != null && j.has("access_token")) { saveSession(j); ApiResult.Ok(Unit) }
                else r.toErr()
            }
        }

    private fun saveSession(j: JSONObject) {
        store.accessToken = j.optString("access_token", "").ifEmpty { null }
        store.refreshToken = j.optString("refresh_token", "").ifEmpty { null }
        store.userId = j.optJSONObject("user")?.optString("id", "")?.ifEmpty { null }
    }

    private val refreshLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun refresh(): Boolean = refreshLock.withLock {
        refreshInner()
    }

    private suspend fun refreshInner(): Boolean {
        val rt = store.refreshToken ?: return false
        val r = raw("POST", "/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", rt).toString(), useSession = false)
        if (r is Raw.Http && r.status in 200..299) {
            val j = parseObject(r.text)
            if (j != null && j.has("access_token")) { saveSession(j); return true }
        }
        if (r is Raw.Http && (r.status == 400 || r.status == 401 || r.status == 403)) store.clear()
        return false
    }

    // ───────── database ─────────

    /** Calls a database function. Returns the parsed JSON (JSONObject, JSONArray, String, Number, Boolean) or null. */
    suspend fun rpc(name: String, args: JSONObject = JSONObject()): ApiResult<Any?> =
        authed("POST", "/rest/v1/rpc/$name", args.toString()) { text -> parseAny(text) }

    suspend fun select(table: String, query: String): ApiResult<JSONArray> =
        authed("GET", "/rest/v1/$table?$query", null) { text -> JSONArray(text.ifBlank { "[]" }) }

    suspend fun insert(table: String, row: JSONObject): ApiResult<JSONArray> =
        authed("POST", "/rest/v1/$table", row.toString(), prefer = "return=representation") { text -> JSONArray(text.ifBlank { "[]" }) }

    suspend fun upsert(table: String, rows: JSONArray, onConflict: String): ApiResult<Unit> =
        authed("POST", "/rest/v1/$table?on_conflict=$onConflict", rows.toString(), prefer = "resolution=merge-duplicates,return=minimal") { Unit }

    /** Changes rows that match [filter] (for example "id=eq.123"). The database's rules decide if it is allowed. */
    suspend fun update(table: String, filter: String, body: JSONObject): ApiResult<Unit> =
        authed("PATCH", "/rest/v1/$table?$filter", body.toString(), prefer = "return=minimal") { Unit }

    /** Removes rows that match [filter]. The database's rules decide if it is allowed. */
    suspend fun delete(table: String, filter: String): ApiResult<Unit> =
        authed("DELETE", "/rest/v1/$table?$filter", null, prefer = "return=minimal") { Unit }

    private suspend fun <T> authed(
        method: String, path: String, body: String?, prefer: String? = null, parse: (String) -> T,
    ): ApiResult<T> {
        if (!cfg.isConfigured) return notConfigured()
        if (store.accessToken == null) return ApiResult.Err("session_ended", ErrorText.friendly("session_ended", null, 401), 401)
        var r = raw(method, path, body, useSession = true, prefer = prefer)
        if (r is Raw.Http && (r.status == 401 || (r.status == 400 && r.text.contains("JWT")))) {
            if (refresh()) r = raw(method, path, body, useSession = true, prefer = prefer)
            else return ApiResult.Err("session_ended", ErrorText.friendly("session_ended", null, 401), 401)
        }
        return when (r) {
            is Raw.Fail -> r.toErr()
            is Raw.Http -> if (r.status in 200..299) {
                try { ApiResult.Ok(parse(r.text)) } catch (e: Exception) { ApiResult.Err("bad_response", ErrorText.friendly(null, null, 0), r.status) }
            } else r.toErr()
        }
    }

    // ───────── file storage (small pictures) ─────────

    private class Bin(val status: Int, val bytes: ByteArray)

    private suspend fun binary(method: String, path: String, body: ByteArray?, contentType: String?, headers: Map<String, String>): Bin? =
        withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(cfg.baseUrl + path).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 15000; readTimeout = 25000
                    setRequestProperty("apikey", cfg.anonKey)
                    val bearer = store.accessToken ?: (if (cfg.anonKey.startsWith("eyJ")) cfg.anonKey else null)
                    if (bearer != null) setRequestProperty("Authorization", "Bearer " + bearer)
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                    if (body != null) {
                        doOutput = true
                        if (contentType != null) setRequestProperty("Content-Type", contentType)
                        setFixedLengthStreamingMode(body.size)
                        outputStream.use { it.write(body) }
                    }
                }
                val status = conn.responseCode
                val stream = if (status in 200..399) conn.inputStream else conn.errorStream
                Bin(status, stream?.use { it.readBytes() } ?: ByteArray(0))
            } catch (e: IOException) { null } finally { conn?.disconnect() }
        }

    private suspend fun storageCall(method: String, path: String, body: ByteArray?, contentType: String?, headers: Map<String, String>): ApiResult<ByteArray> {
        if (!cfg.isConfigured) return notConfigured()
        if (store.accessToken == null) return ApiResult.Err("session_ended", ErrorText.friendly("session_ended", null, 401), 401)
        var r = binary(method, path, body, contentType, headers) ?: return ApiResult.Err("network", ErrorText.friendly("network", null, 0))
        if (r.status == 401 || (r.status == 400 && String(r.bytes).contains("JWT"))) {
            if (!refresh()) return ApiResult.Err("session_ended", ErrorText.friendly("session_ended", null, 401), 401)
            r = binary(method, path, body, contentType, headers) ?: return ApiResult.Err("network", ErrorText.friendly("network", null, 0))
        }
        return if (r.status in 200..299) ApiResult.Ok(r.bytes) else Raw.Http(r.status, String(r.bytes)).toErr()
    }

    /** Saves a small file, replacing the old one with the same name. */
    suspend fun uploadObject(bucket: String, path: String, bytes: ByteArray, contentType: String): ApiResult<Unit> =
        when (val r = storageCall("POST", "/storage/v1/object/$bucket/$path", bytes, contentType, mapOf("x-upsert" to "true", "cache-control" to "max-age=0"))) {
            is ApiResult.Ok -> ApiResult.Ok(Unit)
            is ApiResult.Err -> r
        }

    suspend fun downloadObject(bucket: String, path: String, fresh: Boolean = false): ApiResult<ByteArray> =
        storageCall("GET", "/storage/v1/object/authenticated/$bucket/$path" + (if (fresh) "?t=" + System.currentTimeMillis() else ""), null, null, mapOf("cache-control" to "no-cache"))

    suspend fun deleteObject(bucket: String, path: String): ApiResult<Unit> =
        when (val r = storageCall("DELETE", "/storage/v1/object/$bucket/$path", null, null, emptyMap())) {
            is ApiResult.Ok -> ApiResult.Ok(Unit)
            is ApiResult.Err -> r
        }

    // ───────── plumbing ─────────

    private sealed class Raw {
        data class Http(val status: Int, val text: String) : Raw() {
            fun toErr(): ApiResult.Err {
                val j = parseObject(text)
                val code = j?.optString("error_code", "")?.ifEmpty { null } ?: j?.optString("code", "")?.ifEmpty { null } ?: j?.optString("error", "")?.ifEmpty { null }
                val msg = j?.optString("msg", "")?.ifEmpty { null } ?: j?.optString("message", "")?.ifEmpty { null } ?: j?.optString("error_description", "")?.ifEmpty { null }
                val c = code ?: "http_$status"
                return ApiResult.Err(c, ErrorText.friendly(code, msg, status), status)
            }
        }
        data class Fail(val e: IOException) : Raw() {
            fun toErr() = ApiResult.Err("network", ErrorText.friendly("network", null, 0))
        }
    }

    private fun <T> notConfigured(): ApiResult<T> = ApiResult.Err("not_configured", ErrorText.friendly("not_configured", null, 0))

    private suspend fun raw(method: String, path: String, body: String?, useSession: Boolean, prefer: String? = null): Raw =
        withContext(Dispatchers.IO) {
            if (!cfg.isConfigured) return@withContext Raw.Fail(IOException("not configured"))
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(cfg.baseUrl + path).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("apikey", cfg.anonKey)
                    // A new-style publishable key (sb_publishable_...) is not a login token, so it goes in "apikey" only.
                    val bearer = (if (useSession) store.accessToken else null) ?: (if (cfg.anonKey.startsWith("eyJ")) cfg.anonKey else null)
                    if (bearer != null) setRequestProperty("Authorization", "Bearer " + bearer)
                    setRequestProperty("Accept", "application/json")
                    if (prefer != null) setRequestProperty("Prefer", prefer)
                    if (body != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                }
                val status = conn.responseCode
                val stream = if (status in 200..399) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                Raw.Http(status, text)
            } catch (e: IOException) {
                Raw.Fail(e)
            } finally {
                conn?.disconnect()
            }
        }

    companion object {
        private fun parseObject(text: String): JSONObject? = try { JSONObject(text) } catch (e: Exception) { null }
        private fun parseAny(text: String): Any? {
            val t = text.trim()
            if (t.isEmpty() || t == "null") return null
            return when (t[0]) {
                '{' -> JSONObject(t)
                '[' -> JSONArray(t)
                '"' -> JSONArray("[$t]").getString(0)
                else -> t
            }
        }
    }
}
