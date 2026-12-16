package com.guardianflow.core.net

/**
 * Where the backend lives. Both values are public by design (the "anon" key is protected by
 * the database's row-level security). They are filled in when the app is built.
 * There is NEVER a service-role / secret key in the apps.
 */
data class SupabaseConfig(val url: String, val anonKey: String) {
    val baseUrl: String get() = url.trim().trimEnd('/')

    val isConfigured: Boolean
        get() = baseUrl.startsWith("https://") && baseUrl.length > "https://x.y".length &&
            !baseUrl.contains(" ") && anonKey.trim().length >= 20 &&
            !anonKey.contains("YOUR-") && !baseUrl.contains("YOUR-")
}
