package com.guardianflow.core.net

sealed class ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>()
    /** [code] is a short machine word (for example "invalid_credentials"); [message] is safe to show to a person. */
    data class Err(val code: String, val message: String, val httpStatus: Int = 0) : ApiResult<Nothing>()

    val isOk: Boolean get() = this is Ok
}

/** Converts the value inside a successful result; a value that cannot be read becomes a friendly error. */
inline fun <T, R> ApiResult<T>.map(f: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Ok -> try {
        ApiResult.Ok(f(value))
    } catch (e: Exception) {
        ApiResult.Err("bad_response", ErrorText.friendly(null, null, 0))
    }
    is ApiResult.Err -> this
}

/** Turns backend error codes into plain sentences. Pure code, covered by unit tests. */
object ErrorText {
    fun friendly(code: String?, rawMessage: String?, httpStatus: Int): String {
        val c = (code ?: "").lowercase()
        val m = (rawMessage ?: "").lowercase()
        return when {
            c == "invalid_credentials" || m.contains("invalid login credentials") -> "That email or password is not right."
            c == "email_not_confirmed" || m.contains("email not confirmed") -> "Please confirm your email first. Open the message we sent you, then sign in."
            c == "user_already_exists" || m.contains("already registered") -> "There is already an account with that email. Try signing in."
            c == "weak_password" -> "That password is too easy to guess. Use at least 8 characters with a mix of letters and numbers."
            c == "over_email_send_rate_limit" || c == "over_request_rate_limit" || httpStatus == 429 ->
                "Too many tries for now. Please wait a few minutes and try again."
            c == "otp_expired" || c == "otp_invalid" || m.contains("token has expired or is invalid") -> "That code is wrong or has expired. Ask for a new one."
            c == "mfa_verification_failed" || m.contains("invalid totp code") -> "That 6-digit code is not right. Check the code in your authenticator app and try again."
            c == "mfa_challenge_expired" -> "That code took too long. Please try again."
            c == "same_password" || m.contains("different from the old password") -> "Choose a password you have not used before."
            c == "reauthentication_needed" || m.contains("reauthentication") -> "For safety, please use \"Forgot password\" on the sign-in screen to set a new password."
            c == "anonymous_provider_disabled" -> "This server is not set up for child phones yet. The owner needs to switch on anonymous sign-ins."
            c == "signup_disabled" -> "New accounts are switched off on this server."
            c == "email_not_verified" || m.contains("email_not_verified") -> "Please confirm your email address first."
            m.contains("invalid_or_expired_code") || c == "invalid_or_expired_code" -> "That code is wrong or has expired. Ask your parent for a new one."
            c == "too_many_attempts" || m.contains("too_many_attempts") -> "Too many wrong tries. Please start again."
            c == "device_limit_reached" -> "This family has reached its phone limit."
            c == "already_in_family" || m.contains("already_in_family") -> "This account already has a family."
            c == "child_limit_reached" || m.contains("child_limit_reached") -> "This family has reached its child limit."
            c == "adult_limit_reached" || m.contains("adult_limit_reached") -> "This family has reached its parent limit."
            m.contains("device_limit_reached") -> "This family has reached its phone limit."
            m.contains("device_not_active") -> "This phone is not linked any more. Ask your parent to add it again."
            m.contains("confirmation_mismatch") || m.contains("confirm_email") -> "The email you typed does not match your account."
            m.contains("transfer_admin_first") -> "Make another parent the family admin first, then delete this account."
            c == "42501" || m.contains("forbidden") -> "You are not allowed to do that."
            c == "session_ended" -> "You were signed out. Please sign in again."
            c == "network" -> "Could not reach the server. Check your internet and try again."
            c == "not_configured" -> "This app is not connected to a server yet."
            httpStatus in 500..599 -> "The server had a problem. Please try again in a moment."
            else -> "Something went wrong. Please try again."
        }
    }
}
