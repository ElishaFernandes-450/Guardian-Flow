package com.guardianflow.core.net

import android.content.Context

/** Keeps the sign-in tokens. Stored in the app's private storage only (backups are switched off in both apps). */
interface SessionStore {
    var accessToken: String?
    var refreshToken: String?
    var userId: String?
    fun clear()
}

class PrefsSessionStore(context: Context, name: String) : SessionStore {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    override var accessToken: String?
        get() = prefs.getString("access", null)
        set(v) { prefs.edit().putString("access", v).apply() }
    override var refreshToken: String?
        get() = prefs.getString("refresh", null)
        set(v) { prefs.edit().putString("refresh", v).apply() }
    override var userId: String?
        get() = prefs.getString("uid", null)
        set(v) { prefs.edit().putString("uid", v).apply() }
    override fun clear() { prefs.edit().clear().apply() }
}
