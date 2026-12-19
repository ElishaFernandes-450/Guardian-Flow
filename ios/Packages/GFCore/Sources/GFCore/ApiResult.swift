import Foundation

public enum ApiResult<T> {
    case ok(T)
    /// `code` is a short machine word (for example "invalid_credentials"); `message` is safe to show to a person.
    case err(code: String, message: String, httpStatus: Int = 0)

    public var isOk: Bool { if case .ok = self { return true } else { return false } }

    /// Converts the value inside a successful result; a value that cannot be read becomes a friendly error.
    public func map<R>(_ f: (T) throws -> R) -> ApiResult<R> {
        switch self {
        case .ok(let value):
            do { return .ok(try f(value)) }
            catch { return .err(code: "bad_response", message: ErrorText.friendly(code: nil, rawMessage: nil, httpStatus: 0)) }
        case .err(let code, let message, let httpStatus):
            return .err(code: code, message: message, httpStatus: httpStatus)
        }
    }
}

extension ApiResult: Equatable where T: Equatable {}

/// Turns backend error codes into plain sentences. Pure code, covered by unit tests.
/// Mirrors the Android `ErrorText.friendly` word for word, so the same server response
/// reads the same way on either phone.
public enum ErrorText {
    public static func friendly(code: String?, rawMessage: String?, httpStatus: Int) -> String {
        let c = (code ?? "").lowercased()
        let m = (rawMessage ?? "").lowercased()
        switch true {
        case c == "invalid_credentials" || m.contains("invalid login credentials"):
            return "That email or password is not right."
        case c == "email_not_confirmed" || m.contains("email not confirmed"):
            return "Please confirm your email first. Open the message we sent you, then sign in."
        case c == "user_already_exists" || m.contains("already registered"):
            return "There is already an account with that email. Try signing in."
        case c == "weak_password":
            return "That password is too easy to guess. Use at least 8 characters with a mix of letters and numbers."
        case c == "over_email_send_rate_limit" || c == "over_request_rate_limit" || httpStatus == 429:
            return "Too many tries for now. Please wait a few minutes and try again."
        case c == "otp_expired" || c == "otp_invalid" || m.contains("token has expired or is invalid"):
            return "That code is wrong or has expired. Ask for a new one."
        case c == "mfa_verification_failed" || m.contains("invalid totp code"):
            return "That 6-digit code is not right. Check the code in your authenticator app and try again."
        case c == "mfa_challenge_expired":
            return "That code took too long. Please try again."
        case c == "same_password" || m.contains("different from the old password"):
            return "Choose a password you have not used before."
        case c == "reauthentication_needed" || m.contains("reauthentication"):
            return "For safety, please use \"Forgot password\" on the sign-in screen to set a new password."
        case c == "anonymous_provider_disabled":
            return "This server is not set up for child phones yet. The owner needs to switch on anonymous sign-ins."
        case c == "signup_disabled":
            return "New accounts are switched off on this server."
        case c == "email_not_verified" || m.contains("email_not_verified"):
            return "Please confirm your email address first."
        case m.contains("invalid_or_expired_code") || c == "invalid_or_expired_code":
            return "That code is wrong or has expired. Ask your parent for a new one."
        case c == "too_many_attempts" || m.contains("too_many_attempts"):
            return "Too many wrong tries. Please start again."
        case c == "device_limit_reached":
            return "This family has reached its phone limit."
        case c == "already_in_family" || m.contains("already_in_family"):
            return "This account already has a family."
        case c == "child_limit_reached" || m.contains("child_limit_reached"):
            return "This family has reached its child limit."
        case c == "adult_limit_reached" || m.contains("adult_limit_reached"):
            return "This family has reached its parent limit."
        case m.contains("device_limit_reached"):
            return "This family has reached its phone limit."
        case m.contains("device_not_active"):
            return "This phone is not linked any more. Ask your parent to add it again."
        case m.contains("confirmation_mismatch") || m.contains("confirm_email"):
            return "The email you typed does not match your account."
        case m.contains("transfer_admin_first"):
            return "Make another parent the family admin first, then delete this account."
        case c == "42501" || m.contains("forbidden"):
            return "You are not allowed to do that."
        case c == "session_ended":
            return "You were signed out. Please sign in again."
        case c == "network":
            return "Could not reach the server. Check your internet and try again."
        case c == "not_configured":
            return "This app is not connected to a server yet."
        case (500...599).contains(httpStatus):
            return "The server had a problem. Please try again in a moment."
        default:
            return "Something went wrong. Please try again."
        }
    }
}
