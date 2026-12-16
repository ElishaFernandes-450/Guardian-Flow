package com.guardianflow.core.pairing

import java.security.SecureRandom

/**
 * Pure rules for pairing. They mirror the database (migrations 0006 and 0010):
 * - Codes are 10 symbols from a 32-symbol alphabet (no I, L, O, U).
 * - The database accepts O as 0 and I or L as 1 when a person types a code.
 * - The parent types a 6-digit PIN; 5 wrong tries cancel the request.
 */
object PairingRules {
    const val CODE_LENGTH = 10
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val PIN_LENGTH = 6
    const val MAX_PIN_TRIES = 5
    const val CODE_LIFETIME_SECONDS = 15 * 60
    const val JOIN_PREFIX = "guardianflow://join?code="

    /** Upper-case, drop spaces and dashes, and apply the same look-alike fixes as the database. */
    fun normalizeCode(raw: String): String =
        raw.filter { it.isLetterOrDigit() }
            .uppercase()
            .map { when (it) { 'O' -> '0'; 'I' -> '1'; 'L' -> '1'; else -> it } }
            .joinToString("")

    fun isValidCode(raw: String): Boolean {
        val c = normalizeCode(raw)
        return c.length == CODE_LENGTH && c.all { it in ALPHABET }
    }

    /** Shows a code as XXXXX-XXXXX so it is easy to read out loud. */
    fun prettyCode(code: String): String {
        val c = normalizeCode(code)
        return if (c.length == CODE_LENGTH) c.substring(0, 5) + "-" + c.substring(5) else c
    }

    fun joinUri(code: String): String = JOIN_PREFIX + normalizeCode(code)

    /** Returns the normalised code from a scanned QR text, or null if it is not a Guardian Flow join link. */
    fun codeFromScan(text: String?): String? {
        if (text == null) return null
        val t = text.trim()
        if (!t.startsWith(JOIN_PREFIX, ignoreCase = true)) return null
        val code = normalizeCode(t.substring(JOIN_PREFIX.length))
        return if (isValidCode(code)) code else null
    }

    fun isValidPin(pin: String): Boolean = pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

    /** Demo only: a random 6-digit PIN from the system's secure random generator. */
    fun randomDemoPin(random: SecureRandom = SecureRandom()): String =
        (0 until PIN_LENGTH).joinToString("") { random.nextInt(10).toString() }

    fun randomDemoCode(random: SecureRandom = SecureRandom()): String =
        (0 until CODE_LENGTH).joinToString("") { ALPHABET[random.nextInt(ALPHABET.length)].toString() }

    /** "14:59" style countdown. Never negative. */
    fun formatCountdown(secondsLeft: Int): String {
        val s = secondsLeft.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }
}

/** Counts wrong PIN tries like the database does. After too many wrong tries the request is cancelled. */
class PinGuard(private val correctPin: String, private val maxTries: Int = PairingRules.MAX_PIN_TRIES) {
    enum class Result { APPROVED, WRONG, INVALID_FORMAT, LOCKED }

    var wrongTries: Int = 0
        private set
    var locked: Boolean = false
        private set

    val triesLeft: Int get() = (maxTries - wrongTries).coerceAtLeast(0)

    fun submit(pin: String): Result {
        if (locked) return Result.LOCKED
        if (!PairingRules.isValidPin(pin)) return Result.INVALID_FORMAT
        if (pin == correctPin) return Result.APPROVED
        wrongTries += 1
        if (wrongTries >= maxTries) locked = true
        return if (locked) Result.LOCKED else Result.WRONG
    }
}
