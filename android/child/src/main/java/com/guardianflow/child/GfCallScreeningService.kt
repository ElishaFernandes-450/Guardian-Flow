package com.guardianflow.child

import android.telecom.Call
import android.telecom.CallScreeningService
import org.json.JSONArray

/**
 * Silently declines a call from a number the parent put on the "block" list. Only does anything once the
 * parent has turned this on in Settings (the child granted the "Call blocking" role) - every other call rings
 * normally. Must answer in an instant, so it reads the block list this phone already downloaded in the
 * background (Enforcement.kt's PolicyStore.fetch), never the network, from right inside this call.
 */
class GfCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        val number = try { callDetails.handle?.schemeSpecificPart } catch (e: Exception) { null }
        val blocked = isBlocked(number)
        val response = CallResponseBuilderCompat.build(blocked)
        respondToCall(callDetails, response)
    }

    private fun isBlocked(number: String?): Boolean {
        if (number.isNullOrBlank()) return false
        val norm = normalizePhoneNumber(number)
        if (norm.isBlank()) return false
        return try {
            val prefs = ChildDeps.get(applicationContext).prefs
            val arr = JSONArray(prefs.getString("blocked_numbers", "[]") ?: "[]")
            (0 until arr.length()).any { arr.optString(it) == norm }
        } catch (e: Exception) { false }
    }
}

/** Tiny wrapper so the one API call that needs it stays in one place. */
private object CallResponseBuilderCompat {
    fun build(block: Boolean): CallScreeningService.CallResponse =
        CallScreeningService.CallResponse.Builder()
            .setDisallowCall(block)
            .setRejectCall(block)
            .setSkipNotification(false)
            .setSkipCallLog(false)
            .build()
}
