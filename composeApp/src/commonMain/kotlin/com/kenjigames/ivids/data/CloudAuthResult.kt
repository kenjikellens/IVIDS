package com.kenjigames.ivids.data

import kotlinx.serialization.json.JsonObject

/** Sealed outcome returned by [CloudAuthService] authentication, verification, and password reset operations. */
sealed interface CloudAuthResult {
    /** Categorized failure reasons matching Firebase Auth and local session validation states. */
    enum class FailureReason {
        AlreadyRegistered,
        InvalidCredentials,
        Cancelled,
        NoSession,
        InvalidSession,
        Network
    }

    /** Indicates sign-in, registration, or token refresh succeeded with an active [session]. */
    data class Authenticated(
        val session: CloudAccountSession,
        val info: JsonObject = JsonObject(emptyMap()),
        val verificationSent: Boolean = false
    ) : CloudAuthResult

    /** Indicates a password reset email request completed without a transport error. */
    data object PasswordResetSent : CloudAuthResult

    /** Indicates email verification status lookup or resend completed for [email]. */
    data class VerificationStatus(
        val verified: Boolean,
        val email: String,
        val sent: Boolean = false,
        val cooldownRemainingMs: Long = 0L
    ) : CloudAuthResult

    /** Indicates an operation failed due to [reason] and optional Firebase error [code]. */
    data class Failure(
        val reason: FailureReason,
        val code: String? = null
    ) : CloudAuthResult
}
