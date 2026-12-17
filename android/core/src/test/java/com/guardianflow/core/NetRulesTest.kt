package com.guardianflow.core

import com.guardianflow.core.net.ErrorText
import com.guardianflow.core.net.SupabaseConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetRulesTest {
    private val key = "a".repeat(40)

    @Test fun configNeedsHttpsAndKey() {
        assertTrue(SupabaseConfig("https://abc.supabase.co", key).isConfigured)
        assertTrue(SupabaseConfig("https://abc.supabase.co/", key).isConfigured)
        assertEquals("https://abc.supabase.co", SupabaseConfig("https://abc.supabase.co/", key).baseUrl)
    }

    @Test fun configRefusesBadValues() {
        assertFalse(SupabaseConfig("", "").isConfigured)
        assertFalse(SupabaseConfig("http://abc.supabase.co", key).isConfigured) // no plain http
        assertFalse(SupabaseConfig("https://abc.supabase.co", "short").isConfigured)
        assertFalse(SupabaseConfig("https://YOUR-PROJECT.supabase.co", key).isConfigured)
        assertFalse(SupabaseConfig("https://abc.supabase.co", "YOUR-ANON-OR-PUBLISHABLE-KEY-1234").isConfigured)
        assertFalse(SupabaseConfig("https://abc .supabase.co", key).isConfigured)
    }

    @Test fun friendlyMessages() {
        assertTrue(ErrorText.friendly("invalid_credentials", null, 400).contains("not right"))
        assertTrue(ErrorText.friendly(null, "Email not confirmed", 400).contains("confirm your email"))
        assertTrue(ErrorText.friendly("42501", "forbidden", 403).contains("not allowed"))
        assertTrue(ErrorText.friendly(null, null, 429).contains("Too many"))
        assertTrue(ErrorText.friendly("network", null, 0).contains("internet"))
        assertTrue(ErrorText.friendly("anonymous_provider_disabled", null, 422).contains("anonymous"))
        assertTrue(ErrorText.friendly(null, null, 503).contains("server"))
        assertTrue(ErrorText.friendly("zzz", "weird", 418).startsWith("Something went wrong"))
    }

    @Test fun limitAndAccountMessages() {
        assertTrue(ErrorText.friendly("P0001", "child_limit_reached", 400).contains("child limit"))
        assertTrue(ErrorText.friendly("P0001", "device_limit_reached", 400).contains("phone limit"))
        assertTrue(ErrorText.friendly("P0001", "confirmation_mismatch", 400).contains("does not match"))
        assertTrue(ErrorText.friendly("P0001", "transfer_admin_first", 400).contains("another parent"))
    }

    @Test fun friendlyMessagesNeverLeakRawServerText() {
        val m = ErrorText.friendly("zzz", "SELECT secret FROM users", 400)
        assertFalse(m.contains("SELECT"))
    }
}
