package com.guardianflow.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Pure rules for the app PIN and the idle lock. No Android code here, so they can be tested on any computer. */
object PinRules {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 8
    const val ITERATIONS = 120_000

    fun isValid(pin: String): Boolean = pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

    /** Rejects PINs such as 0000, 1111, 1234 or 4321. */
    fun isWeak(pin: String): Boolean {
        if (pin.isEmpty()) return true
        if (pin.all { it == pin[0] }) return true
        val d = pin.map { it - '0' }
        val up = d.zipWithNext().all { (a, b) -> b - a == 1 }
        val down = d.zipWithNext().all { (a, b) -> a - b == 1 }
        return up || down
    }

    /** After 5 wrong tries in a row the PIN is locked: 30 s, then 60 s, 120 s ... never more than 15 minutes. */
    fun lockoutSeconds(failures: Int): Int {
        if (failures < 5) return 0
        val s = 30L shl minOf(failures - 5, 5)
        return minOf(s, 900L).toInt()
    }

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    /** Slow one-way scrambling of the PIN. The PIN itself is never stored. */
    fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256)).encoded

    fun matches(pin: String, salt: ByteArray, expected: ByteArray): Boolean = MessageDigest.isEqual(hash(pin, salt), expected)

    /** True when nobody has touched the screen for the whole timeout. */
    fun idleExpired(idleMs: Long, timeoutMinutes: Int): Boolean = idleMs >= timeoutMinutes * 60_000L
}
