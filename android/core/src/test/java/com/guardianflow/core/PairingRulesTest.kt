package com.guardianflow.core

import com.guardianflow.core.pairing.PairingRules
import com.guardianflow.core.pairing.PinGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingRulesTest {
    @Test fun alphabetHas32SymbolsAndNoLookAlikes() {
        assertEquals(32, PairingRules.ALPHABET.length)
        assertEquals(32, PairingRules.ALPHABET.toSet().size)
        for (c in "ILOU") assertFalse(c in PairingRules.ALPHABET)
    }

    @Test fun normalizeFixesLookAlikesAndStripsSeparators() {
        assertEquals("0011ABCDEF", PairingRules.normalizeCode("oOiI-abc def"))
        assertEquals("1111111111", PairingRules.normalizeCode("llll iiii 11"))
    }

    @Test fun validCodes() {
        assertTrue(PairingRules.isValidCode("ABCDE-12345"))
        assertTrue(PairingRules.isValidCode("abcde 12345"))
        assertTrue(PairingRules.isValidCode("0123456789"))
    }

    @Test fun invalidCodes() {
        assertFalse(PairingRules.isValidCode(""))
        assertFalse(PairingRules.isValidCode("ABCDE1234"))
        assertFalse(PairingRules.isValidCode("ABCDE123456"))
        assertFalse(PairingRules.isValidCode("ABCDEU1234")) // U is not in the alphabet
        assertFalse(PairingRules.isValidCode("ABCDE!2345")) // symbols are dropped, leaving 9 symbols
        assertTrue(PairingRules.isValidCode("ABCDE!23456")) // the database also drops symbols, so this is 10 symbols
    }

    @Test fun prettyCodeSplitsInTheMiddle() {
        assertEquals("ABCDE-12345", PairingRules.prettyCode("abcde12345"))
        assertEquals("ABC", PairingRules.prettyCode("abc"))
    }

    @Test fun scanOnlyAcceptsGuardianFlowLinks() {
        assertEquals("ABCDE12345", PairingRules.codeFromScan("guardianflow://join?code=ABCDE12345"))
        assertEquals("ABCDE12345", PairingRules.codeFromScan("  GUARDIANFLOW://join?code=abcde-12345 "))
        assertNull(PairingRules.codeFromScan("https://evil.example/join?code=ABCDE12345"))
        assertNull(PairingRules.codeFromScan("guardianflow://join?code=SHORT"))
        assertNull(PairingRules.codeFromScan(null))
    }

    @Test fun joinUriRoundTrips() {
        val code = "ABCDE12345"
        assertEquals(code, PairingRules.codeFromScan(PairingRules.joinUri(code)))
    }

    @Test fun pinFormat() {
        assertTrue(PairingRules.isValidPin("012345"))
        assertFalse(PairingRules.isValidPin("12345"))
        assertFalse(PairingRules.isValidPin("1234567"))
        assertFalse(PairingRules.isValidPin("12a456"))
    }

    @Test fun randomDemoValuesAreWellFormed() {
        repeat(200) {
            assertTrue(PairingRules.isValidPin(PairingRules.randomDemoPin()))
            assertTrue(PairingRules.isValidCode(PairingRules.randomDemoCode()))
        }
    }

    @Test fun countdownFormat() {
        assertEquals("15:00", PairingRules.formatCountdown(900))
        assertEquals("0:05", PairingRules.formatCountdown(5))
        assertEquals("0:00", PairingRules.formatCountdown(-3))
    }

    @Test fun pinGuardApprovesCorrectPin() {
        val g = PinGuard("123456")
        assertEquals(PinGuard.Result.APPROVED, g.submit("123456"))
        assertEquals(0, g.wrongTries)
    }

    @Test fun pinGuardLocksAfterFiveWrongTries() {
        val g = PinGuard("123456")
        repeat(4) { assertEquals(PinGuard.Result.WRONG, g.submit("000000")) }
        assertEquals(1, g.triesLeft)
        assertEquals(PinGuard.Result.LOCKED, g.submit("000000"))
        assertTrue(g.locked)
        // even the right PIN is refused once locked
        assertEquals(PinGuard.Result.LOCKED, g.submit("123456"))
    }

    @Test fun badFormatDoesNotCountAsATry() {
        val g = PinGuard("123456")
        assertEquals(PinGuard.Result.INVALID_FORMAT, g.submit("12"))
        assertEquals(0, g.wrongTries)
    }
}
