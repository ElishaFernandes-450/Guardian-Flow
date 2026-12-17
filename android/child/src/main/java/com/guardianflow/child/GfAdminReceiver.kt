package com.guardianflow.child

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Lets the person turn on "Device administrator" (it only asks for the screen-lock permission).
 * When it is turned off, the family is told straight away. This cannot stop someone from removing the app.
 */
class GfAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Your parent will be told if you turn this off."

    override fun onDisabled(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val d = ChildDeps.get(context.applicationContext)
                    if (d.prefs.getBoolean("linked", false)) {
                        d.repo.client.rpc("report_tamper", JSONObject().put("p_kind", "admin_disabled"))
                        Sync.run(context.applicationContext)
                    }
                }
            } catch (e: Exception) { /* nothing more we can do */ } finally { pending.finish() }
        }
    }
}
