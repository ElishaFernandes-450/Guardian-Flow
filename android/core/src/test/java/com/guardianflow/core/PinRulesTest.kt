package com.guardianflow.core

import com.guardianflow.core.security.PinRules
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinRulesTest {
    @Test fun validPinsAreFourToEightDigits() {
        assertTrue(PinRules.isValid("4829"))
        assertTrue(PinRules.isValid("48291037"))
        assertFalse(PinRules.isValid("123"))
        assertFalse(PinRules.isValid("123456789"))
        assertFalse(PinRules.isValid("12a4"))
        assertFalse(PinRules.isValid(""))
    }

    @Test fun weakPinsAreRejected() {
        listOf("0000", "1111", "1234", "4321", "56789", "9876").forEach { assertTrue(it, PinRules.isWeak(it)) }
        listOf("4829", "1357", "2580", "1212").forEach { assertFalse(it, PinRules.isWeak(it)) }
    }

    @Test fun lockoutGrowsAndStopsAtFifteenMinutes() {
        assertEquals(0, PinRules.lockoutSeconds(0))
        assertEquals(0, PinRules.lockoutSeconds(4))
        assertEquals(30, PinRules.lockoutSeconds(5))
        assertEquals(60, PinRules.lockoutSeconds(6))
        assertEquals(120, PinRules.lockoutSeconds(7))
        assertEquals(240, PinRules.lockoutSeconds(8))
        assertEquals(480, PinRules.lockoutSeconds(9))
        assertEquals(900, PinRules.lockoutSeconds(10))
        assertEquals(900, PinRules.lockoutSeconds(500))
    }

    @Test fun hashIsRepeatableOnlyWithSameSaltAndPin() {
        val salt = PinRules.newSalt()
        val h = PinRules.hash("4829", salt)
        assertEquals(32, h.size)
        assertArrayEquals(h, PinRules.hash("4829", salt))
        assertTrue(PinRules.matches("4829", salt, h))
        assertFalse(PinRules.matches("4830", salt, h))
        assertFalse(PinRules.matches("4829", PinRules.newSalt(), h))
    }

    @Test fun idleLockHappensAtExactlyFiveMinutes() {
        assertFalse(PinRules.idleExpired(299_999, 5))
        assertTrue(PinRules.idleExpired(300_000, 5))
        assertTrue(PinRules.idleExpired(10 * 60_000L, 5))
        assertFalse(PinRules.idleExpired(60_000, 2))
        assertTrue(PinRules.idleExpired(120_000, 2))
    }
}
