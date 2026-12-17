package com.guardianflow.parent

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.guardianflow.core.security.PinRules

/**
 * The screen lock for the parent app. Only a real touch of the screen counts as activity.
 * Background refreshes, network calls and notifications never call [touch], so they cannot keep the app unlocked.
 */
object AppLock {
    var locked by mutableStateOf(false)
    /** True once this app process has decided whether to start locked. */
    @Volatile var started = false
    @Volatile private var lastTouch = SystemClock.elapsedRealtime()

    fun touch() { if (!locked) lastTouch = SystemClock.elapsedRealtime() }
    fun idleMs(): Long = SystemClock.elapsedRealtime() - lastTouch
    fun unlock() { lastTouch = SystemClock.elapsedRealtime(); locked = false }
}

sealed class PinCheck {
    object Ok : PinCheck()
    data class Wrong(val triesBeforeWait: Int) : PinCheck()
    data class Wait(val seconds: Int) : PinCheck()
    object NoPin : PinCheck()
}

/** What the parent chose for the lock. Saved on this phone only. The PIN is saved only as a salted one-way hash. */
class LockSettings private constructor(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("gf_parent_lock", Context.MODE_PRIVATE)

    var timeoutMin: Int
        get() = p.getInt("timeout_min", 5).let { if (it in TIMEOUTS) it else 5 }
        set(v) { p.edit().putInt("timeout_min", if (v in TIMEOUTS) v else 5).apply() }
    var lockOnLeave: Boolean
        get() = p.getBoolean("lock_on_leave", false)
        set(v) { p.edit().putBoolean("lock_on_leave", v).apply() }
    var biometric: Boolean
        get() = p.getBoolean("biometric", false)
        set(v) { p.edit().putBoolean("biometric", v).apply() }
    val hasPin: Boolean get() = p.getString("pin_hash", null) != null

    fun setPin(pin: String) {
        val salt = PinRules.newSalt()
        p.edit().putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pin_hash", Base64.encodeToString(PinRules.hash(pin, salt), Base64.NO_WRAP))
            .putInt("pin_fail", 0).putLong("pin_wait_until", 0L).apply()
    }

    fun clearPin() { p.edit().remove("pin_salt").remove("pin_hash").putInt("pin_fail", 0).putLong("pin_wait_until", 0L).apply() }

    fun waitSeconds(): Int = ((p.getLong("pin_wait_until", 0L) - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)

    fun checkPin(pin: String): PinCheck {
        val saltS = p.getString("pin_salt", null); val hashS = p.getString("pin_hash", null)
        if (saltS == null || hashS == null) return PinCheck.NoPin
        val wait = waitSeconds()
        if (wait > 0) return PinCheck.Wait(wait)
        val ok = PinRules.matches(pin, Base64.decode(saltS, Base64.NO_WRAP), Base64.decode(hashS, Base64.NO_WRAP))
        if (ok) { p.edit().putInt("pin_fail", 0).putLong("pin_wait_until", 0L).apply(); return PinCheck.Ok }
        val fails = p.getInt("pin_fail", 0) + 1
        val lock = PinRules.lockoutSeconds(fails)
        p.edit().putInt("pin_fail", fails).putLong("pin_wait_until", if (lock > 0) System.currentTimeMillis() + lock * 1000L else 0L).apply()
        return if (lock > 0) PinCheck.Wait(lock) else PinCheck.Wrong(5 - fails)
    }

    companion object {
        val TIMEOUTS = listOf(1, 2, 5, 10)
        fun get(ctx: Context) = LockSettings(ctx)
    }
}

internal fun Context.findActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is FragmentActivity) return c; c = c.baseContext }
    return null
}

/** Android's own answer to "can this phone check a fingerprint or a strong face unlock?" */
internal fun biometricStatus(ctx: Context): String =
    when (BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
        BiometricManager.BIOMETRIC_SUCCESS -> "ready"
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "Add a fingerprint or face in the phone's Settings first."
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "This phone has no fingerprint or strong face sensor."
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "The sensor is not available right now."
        else -> "This phone cannot use fingerprint or face unlock here."
    }

/**
 * Asks Android to check the fingerprint or face. Android does the check; this app never sees or stores any fingerprint or face data.
 * A pass only unlocks this screen on this phone. It is not a new login with the server.
 */
internal fun askBiometric(ctx: Context, title: String, onOk: () -> Unit, onFail: (String) -> Unit) {
    val act = ctx.findActivity()
    if (act == null) { onFail("Could not open the fingerprint check."); return }
    val prompt = BiometricPrompt(act, ContextCompat.getMainExecutor(act), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onOk() }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { onFail(errString.toString()) }
    })
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle("Guardian Flow Parents")
        .setNegativeButtonText("Use PIN or password")
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        .build()
    prompt.authenticate(info)
}
