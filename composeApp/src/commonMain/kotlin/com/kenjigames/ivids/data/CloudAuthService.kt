package com.kenjigames.ivids.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Coordinates Firebase REST authentication, RTDB profile synchronization, email verification,
 * and encrypted session persistence through [SecurePreferenceStore].
 */
class CloudAuthService(
    private val secureStore: SecurePreferenceStore,
    private val httpClient: HttpClient = createDefaultClient(),
    private val ownsClient: Boolean = true,
    private val apiKey: String = DEFAULT_API_KEY,
    private val authBaseUrl: String = DEFAULT_AUTH_BASE_URL,
    private val tokenUrl: String = DEFAULT_TOKEN_URL,
    private val databaseUrl: String = DEFAULT_DATABASE_URL,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val languageProvider: () -> String? = { null }
) {
    /** Internal typed exception mapping Firebase REST error codes and local cancellation states. */
    private class AuthException(val code: String) : Exception(code)

    private val refreshMutex = Mutex()
    private val lastResendAtByUid = mutableMapOf<String, Long>()

    @Volatile
    private var sessionGeneration: Long = 0L

    private val _session = MutableStateFlow(readStoredSession())

    /** Observable state flow emitting the currently active or persisted [CloudAccountSession]. */
    val sessionFlow: StateFlow<CloudAccountSession?> = _session.asStateFlow()

    /** Returns the active in-memory session or persisted session metadata without blocking. */
    fun currentSession(): CloudAccountSession? = _session.value

    /** Authenticates an existing user via email and password, syncing RTDB profile metadata. */
    suspend fun signIn(email: String, password: String): CloudAuthResult =
        establishAccount(email = email, username = "", password = password, creating = false)

    /** Registers a new Firebase account, updates its display name and RTDB profile, and requests verification. */
    suspend fun register(email: String, username: String, password: String): CloudAuthResult =
        establishAccount(email = email, username = username, password = password, creating = true)

    /** Requests a Firebase password reset email while suppressing unknown-address enumeration errors. */
    suspend fun resetPassword(email: String): CloudAuthResult {
        return try {
            val payload = buildJsonObject {
                put("requestType", "PASSWORD_RESET")
                put("email", email.trim().lowercase())
            }
            authPost("accounts:sendOobCode", payload)
            CloudAuthResult.PasswordResetSent
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AuthException) {
            if (error.code in setOf("EMAIL_NOT_FOUND", "USER_NOT_FOUND")) {
                CloudAuthResult.PasswordResetSent
            } else {
                CloudAuthResult.Failure(CloudAuthResult.FailureReason.Network, error.code)
            }
        }
    }

    /** Refreshes the active session ID token using the persisted refresh token when needed. */
    suspend fun refreshSession(): CloudAuthResult {
        val generation = sessionGeneration
        return try {
            val session = getValidSession(generation)
            CloudAuthResult.Authenticated(session = session)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AuthException) {
            CloudAuthResult.Failure(mapFailureReason(error.code), error.code)
        }
    }

    /** Queries Firebase `accounts:lookup` for the signed-in user's live email verification state. */
    suspend fun lookupVerification(): CloudAuthResult {
        val generation = sessionGeneration
        return try {
            val session = getValidSession(generation)
            val status = fetchVerificationStatus(session, generation)
            CloudAuthResult.VerificationStatus(
                verified = status.first,
                email = status.second,
                sent = false,
                cooldownRemainingMs = verificationCooldownRemainingMs(session.pushId)
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AuthException) {
            CloudAuthResult.Failure(mapFailureReason(error.code), error.code)
        }
    }

    /** Sends a verification email for the active session unless already verified or within the 60s cooldown. */
    suspend fun resendVerificationEmail(): CloudAuthResult {
        val generation = sessionGeneration
        return try {
            val session = getValidSession(generation)
            val (verified, email) = fetchVerificationStatus(session, generation)
            if (verified) {
                return CloudAuthResult.VerificationStatus(
                    verified = true,
                    email = email,
                    sent = false,
                    cooldownRemainingMs = 0L
                )
            }
            val remaining = verificationCooldownRemainingMs(session.pushId)
            if (remaining > 0L) {
                return CloudAuthResult.VerificationStatus(
                    verified = false,
                    email = email,
                    sent = false,
                    cooldownRemainingMs = remaining
                )
            }
            val payload = buildJsonObject {
                put("requestType", "VERIFY_EMAIL")
                put("idToken", session.idToken)
            }
            authPost("accounts:sendOobCode", payload)
            assertCurrent(generation)
            lastResendAtByUid[session.pushId] = clock()
            CloudAuthResult.VerificationStatus(
                verified = false,
                email = email,
                sent = true,
                cooldownRemainingMs = RESEND_COOLDOWN_MS
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AuthException) {
            CloudAuthResult.Failure(mapFailureReason(error.code), error.code)
        }
    }

    /** Validates any persisted session at startup and clears revoked or malformed credentials. */
    suspend fun restoreSession() {
        val stored = readStoredSession()
        if (stored == null) {
            if (!secureStore.getString(SESSION_KEY).isNullOrBlank()) {
                signOut()
            }
            return
        }
        val generation = sessionGeneration
        try {
            getValidSession(generation)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AuthException) {
            if (error.code in REVOKED_SESSION_CODES) {
                signOut()
            }
        }
    }

    /** Returns remaining verification resend cooldown milliseconds for [uid], or `0` when ready. */
    fun verificationCooldownRemainingMs(uid: String? = _session.value?.pushId): Long {
        if (uid.isNullOrBlank()) return 0L
        val sentAt = lastResendAtByUid[uid] ?: return 0L
        return (sentAt + RESEND_COOLDOWN_MS - clock()).coerceAtLeast(0L)
    }

    /** Invalidates any in-flight sign-in, registration, or verification network call. */
    fun cancelPendingAuthentication() {
        sessionGeneration++
    }

    /** Clears active in-memory and encrypted session state and cancels pending auth requests. */
    fun signOut() {
        sessionGeneration++
        _session.value = null
        lastResendAtByUid.clear()
        secureStore.setString(SESSION_KEY, "")
        secureStore.setString(PROFILE_KEY, "")
    }

    /** Closes the owned Ktor [HttpClient] when this service created it. */
    fun close() {
        if (ownsClient) httpClient.close()
    }

    /** Executes sign-in or registration, optional profile creation, and initial verification email dispatch. */
    private suspend fun establishAccount(
        email: String,
        username: String,
        password: String,
        creating: Boolean
    ): CloudAuthResult {
        val generation = ++sessionGeneration
        _session.value = null
        val normalizedEmail = email.trim().lowercase()
        return try {
            val action = if (creating) "accounts:signUp" else "accounts:signInWithPassword"
            val authPayload = buildJsonObject {
                put("email", normalizedEmail)
                put("password", password)
                put("returnSecureToken", true)
            }
            val authResponse = authPost(action, authPayload)
            assertCurrent(generation)

            val fallbackName = if (creating) username.trim().take(40) else defaultName(normalizedEmail)
            var session = normalizeSession(
                data = authResponse,
                fallbackUsername = fallbackName,
                fallbackEmail = normalizedEmail
            )

            if (creating) {
                val chosenName = username.trim().take(40).ifBlank { fallbackName }
                session = session.copy(username = chosenName)
                try {
                    val updateResponse = authPost(
                        "accounts:update",
                        buildJsonObject {
                            put("idToken", session.idToken)
                            put("displayName", chosenName)
                            put("returnSecureToken", true)
                        }
                    )
                    assertCurrent(generation)
                    session = normalizeSession(
                        data = updateResponse,
                        fallbackUsername = chosenName,
                        fallbackEmail = session.email,
                        previous = session
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: AuthException) {
                    if (error.code == "CANCELLED") throw error
                }
            }

            assertCurrent(generation)
            val syncResult = syncProfileWithDatabase(session)
            session = syncResult.first
            val info = syncResult.second
            assertCurrent(generation)

            var verificationSent = false
            if (creating) {
                try {
                    authPost(
                        "accounts:sendOobCode",
                        buildJsonObject {
                            put("requestType", "VERIFY_EMAIL")
                            put("idToken", session.idToken)
                        }
                    )
                    verificationSent = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: AuthException) {
                    // Verification emails can be re-requested later from AccountScreen.
                }
            }

            assertCurrent(generation)
            _session.value = session
            persistSession(session)
            CloudAuthResult.Authenticated(
                session = session,
                info = info,
                verificationSent = verificationSent
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AuthException) {
            CloudAuthResult.Failure(mapFailureReason(error.code), error.code)
        }
    }

    /** Synchronizes user profile name and accent color with Firebase RTDB, tolerating offline outages. */
    private suspend fun syncProfileWithDatabase(
        initialSession: CloudAccountSession
    ): Pair<CloudAccountSession, JsonObject> {
        var session = initialSession
        var info = JsonObject(emptyMap())
        try {
            val remote = accountGet(session)
            if (remote != null) {
                info = remote
            }
            val remoteProfile = info["profile"] as? JsonObject
            val remoteName = remoteProfile?.text("name")?.trim().orEmpty()
            val remoteColor = remoteProfile?.text("color")?.trim().orEmpty()
            val resolvedColor = remoteColor.takeIf { CloudAccountSession.isValidAccentColor(it) }
                ?: session.accentColor
            if (remoteName.isNotEmpty()) {
                session = session.copy(
                    username = remoteName.take(40),
                    accentColor = resolvedColor
                )
            } else {
                val profileBody = buildJsonObject {
                    put("name", session.username)
                    put("color", resolvedColor)
                }
                accountPut(session, "profile", profileBody)
                val merged = info.toMutableMap()
                merged["profile"] = profileBody
                info = JsonObject(merged)
                session = session.copy(accentColor = resolvedColor)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: AuthException) {
            // Keep local account usable when the RTDB endpoint is temporarily unreachable.
        }
        return session to info
    }

    /** Returns an active session with a non-expired ID token, refreshing coalesced under [refreshMutex]. */
    private suspend fun getValidSession(generation: Long): CloudAccountSession {
        assertCurrent(generation)
        val current = _session.value ?: readStoredSession() ?: throw AuthException("NO_SESSION")
        if (current.hasValidToken(clock())) {
            return current
        }
        return refreshMutex.withLock {
            assertCurrent(generation)
            val latest = _session.value ?: readStoredSession() ?: throw AuthException("NO_SESSION")
            if (latest.hasValidToken(clock())) {
                return@withLock latest
            }
            val url = "${tokenUrl.trimEnd('/')}?key=${apiKey.encodeURLParameter()}"
            val response = executeRequest {
                httpClient.post(url) {
                    timeout { requestTimeoutMillis = TOKEN_REFRESH_TIMEOUT_MS }
                    setBody(
                        FormDataContent(
                            Parameters.build {
                                append("grant_type", "refresh_token")
                                append("refresh_token", latest.refreshToken)
                            }
                        )
                    )
                }
            }
            assertCurrent(generation)
            val refreshed = normalizeSession(
                data = response,
                fallbackUsername = latest.username,
                fallbackEmail = latest.email,
                previous = latest
            )
            if (refreshed.pushId != latest.pushId) {
                throw AuthException("INVALID_SESSION")
            }
            _session.value = refreshed
            persistSession(refreshed)
            refreshed
        }
    }

    /** Fetches verification status and normalized email from Firebase `accounts:lookup`. */
    private suspend fun fetchVerificationStatus(
        session: CloudAccountSession,
        generation: Long
    ): Pair<Boolean, String> {
        val data = authPost(
            "accounts:lookup",
            buildJsonObject { put("idToken", session.idToken) }
        )
        assertCurrent(generation)
        val users = (data["users"] as? JsonArray).orEmpty()
        val matchingUser = users
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it.text("localId") == session.pushId }
            ?: throw AuthException("INVALID_ACCOUNT")
        val verified = (matchingUser["emailVerified"] as? JsonPrimitive)?.booleanOrNull == true
        val resolvedEmail = matchingUser.text("email")?.takeIf { it.isNotBlank() } ?: session.email
        return verified to resolvedEmail
    }

    /** Posts a JSON payload to a Firebase Identity Toolkit [action] endpoint. */
    private suspend fun authPost(action: String, payload: JsonObject): JsonObject {
        val url = "${authBaseUrl.trimEnd('/')}/$action?key=${apiKey.encodeURLParameter()}"
        val locale = languageProvider()?.trim().orEmpty()
        return executeRequest {
            httpClient.post(url) {
                contentType(ContentType.Application.Json)
                if (action == "accounts:sendOobCode" && LOCALE_REGEX.matches(locale)) {
                    header("X-Firebase-Locale", locale)
                }
                setBody(payload.toString())
            }
        }
    }

    /** Reads the user's own RTDB node over HTTPS using their active ID token. */
    private suspend fun accountGet(session: CloudAccountSession): JsonObject? {
        if (!CloudAccountSession.isValidPushId(session.pushId)) {
            throw AuthException("INVALID_ACCOUNT_PATH")
        }
        val url = "${databaseUrl.trimEnd('/')}/users/${session.pushId.encodeURLPathPart()}.json?auth=${session.idToken.encodeURLParameter()}"
        return executeNullableRequest {
            httpClient.get(url)
        }
    }

    /** Writes a whitelisted RTDB [field] (`profile`) under the signed-in user's database node. */
    private suspend fun accountPut(session: CloudAccountSession, field: String, body: JsonObject) {
        if (!CloudAccountSession.isValidPushId(session.pushId) || field !in ALLOWED_RTDB_FIELDS) {
            throw AuthException("INVALID_ACCOUNT_PATH")
        }
        val url = "${databaseUrl.trimEnd('/')}/users/${session.pushId.encodeURLPathPart()}/$field.json?auth=${session.idToken.encodeURLParameter()}"
        executeNullableRequest {
            httpClient.put(url) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
    }

    /** Executes an HTTP call expected to return a JSON object, mapping errors to [AuthException]. */
    private suspend fun executeRequest(block: suspend () -> HttpResponse): JsonObject =
        executeNullableRequest(block) ?: throw AuthException("INVALID_RESPONSE")

    /** Executes an HTTP call returning a nullable JSON object (handling `null` RTDB snapshots). */
    private suspend fun executeNullableRequest(block: suspend () -> HttpResponse): JsonObject? {
        val response = try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            throw AuthException("NETWORK")
        }
        val rawBody = try {
            response.bodyAsText()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            throw AuthException("NETWORK")
        }
        val parsed = runCatching { Json.parseToJsonElement(rawBody) }.getOrNull()
        if (!response.status.isSuccess()) {
            val errorObj = (parsed as? JsonObject)?.get("error") as? JsonObject
            val rawMessage = errorObj?.text("message").orEmpty().substringBefore(':').trim()
            val code = if (ERROR_CODE_REGEX.matches(rawMessage)) rawMessage else "HTTP_${response.status.value}"
            throw AuthException(code)
        }
        if (rawBody.trim() == "null") return null
        return parsed as? JsonObject
    }

    /** Normalizes Identity Toolkit or SecureToken JSON fields into a validated [CloudAccountSession]. */
    private fun normalizeSession(
        data: JsonObject,
        fallbackUsername: String,
        fallbackEmail: String,
        previous: CloudAccountSession? = null
    ): CloudAccountSession {
        val pushId = data.text("localId") ?: data.text("user_id") ?: previous?.pushId.orEmpty()
        val idToken = data.text("idToken") ?: data.text("id_token").orEmpty()
        val refreshToken = data.text("refreshToken") ?: data.text("refresh_token") ?: previous?.refreshToken.orEmpty()
        val lifetimeSeconds = data.longOrString("expiresIn") ?: data.longOrString("expires_in") ?: 0L
        if (!CloudAccountSession.isValidPushId(pushId) || idToken.isBlank() || refreshToken.isBlank() || lifetimeSeconds <= 0L) {
            throw AuthException("INVALID_SESSION")
        }
        val email = data.text("email")?.takeIf { it.isNotBlank() } ?: fallbackEmail.ifBlank { previous?.email.orEmpty() }
        val username = data.text("displayName")?.takeIf { it.isNotBlank() }
            ?: previous?.username?.takeIf { it.isNotBlank() }
            ?: fallbackUsername.ifBlank { defaultName(email) }
        return CloudAccountSession(
            pushId = pushId,
            username = username.take(40),
            email = email,
            refreshToken = refreshToken,
            idToken = idToken,
            expiresAtEpochMs = clock() + lifetimeSeconds * 1000L,
            accentColor = previous?.accentColor ?: CloudAccountSession.DEFAULT_ACCENT_COLOR
        )
    }

    /** Persists session metadata (never the short-lived `idToken`) and profile summary to [secureStore]. */
    private fun persistSession(session: CloudAccountSession) {
        val metadata = buildJsonObject {
            put("version", CloudAccountSession.SESSION_VERSION)
            put("pushId", session.pushId)
            put("refreshToken", session.refreshToken)
            put("email", session.email)
            put("username", session.username)
            put("accentColor", session.accentColor)
        }.toString()
        val profile = buildJsonObject {
            put("id", session.pushId)
            put("name", session.username)
            put("color", session.accentColor)
        }.toString()
        secureStore.setString(SESSION_KEY, metadata)
        secureStore.setString(PROFILE_KEY, profile)
    }

    /** Reads and validates persisted session metadata from [secureStore], returning `null` when absent or corrupt. */
    private fun readStoredSession(): CloudAccountSession? {
        val raw = secureStore.getString(SESSION_KEY)?.takeIf { it.isNotBlank() } ?: return null
        val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val version = (obj["version"] as? JsonPrimitive)?.intOrNull
        val refreshToken = obj.text("refreshToken").orEmpty()
        val pushId = obj.text("pushId").orEmpty()
        val username = obj.text("username") ?: return null
        if (version != CloudAccountSession.SESSION_VERSION || refreshToken.isBlank() || !CloudAccountSession.isValidPushId(pushId)) {
            return null
        }
        val email = obj.text("email").orEmpty()
        val accent = obj.text("accentColor")?.takeIf { CloudAccountSession.isValidAccentColor(it) }
            ?: readStoredProfileColor()
            ?: CloudAccountSession.DEFAULT_ACCENT_COLOR
        return CloudAccountSession(
            pushId = pushId,
            username = username,
            email = email,
            refreshToken = refreshToken,
            idToken = "",
            expiresAtEpochMs = 0L,
            accentColor = accent
        )
    }

    /** Reads the profile accent color stored alongside [PROFILE_KEY] when present and valid. */
    private fun readStoredProfileColor(): String? {
        val raw = secureStore.getString(PROFILE_KEY)?.takeIf { it.isNotBlank() } ?: return null
        val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        return obj.text("color")?.takeIf { CloudAccountSession.isValidAccentColor(it) }
    }

    /** Throws `CANCELLED` when a newer authentication lifecycle generation has superseded [generation]. */
    private fun assertCurrent(generation: Long) {
        if (generation != sessionGeneration) {
            throw AuthException("CANCELLED")
        }
    }

    /** Maps a Firebase or internal error code into a typed [CloudAuthResult.FailureReason]. */
    private fun mapFailureReason(code: String): CloudAuthResult.FailureReason = when (code) {
        "EMAIL_EXISTS" -> CloudAuthResult.FailureReason.AlreadyRegistered
        "INVALID_PASSWORD", "INVALID_LOGIN_CREDENTIALS", "EMAIL_NOT_FOUND", "USER_DISABLED" ->
            CloudAuthResult.FailureReason.InvalidCredentials
        "CANCELLED" -> CloudAuthResult.FailureReason.Cancelled
        "NO_SESSION" -> CloudAuthResult.FailureReason.NoSession
        "INVALID_SESSION", "INVALID_ACCOUNT" -> CloudAuthResult.FailureReason.InvalidSession
        else -> CloudAuthResult.FailureReason.Network
    }

    /** Derives a fallback username from the local part of [email]. */
    private fun defaultName(email: String): String =
        email.substringBefore('@').take(40).ifBlank { "User" }

    /** Reads a string primitive for [key] from this JSON object. */
    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** Reads a numeric or string-encoded integer lifetime for [key] from this JSON object. */
    private fun JsonObject.longOrString(key: String): Long? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull()
    }

    companion object {
        const val DEFAULT_API_KEY = "AIzaSyBj7YB_FW_04oST05Py-CS0ViiVTFfCr3Y"
        const val DEFAULT_AUTH_BASE_URL = "https://identitytoolkit.googleapis.com/v1"
        const val DEFAULT_TOKEN_URL = "https://securetoken.googleapis.com/v1/token"
        const val DEFAULT_DATABASE_URL = "https://spreadsheet-95159-default-rtdb.europe-west1.firebasedatabase.app"
        const val SESSION_KEY = "ivids-cloud-session"
        const val PROFILE_KEY = "ivids-current-profile"
        const val RESEND_COOLDOWN_MS = 60_000L
        private const val TOKEN_REFRESH_TIMEOUT_MS = 3_000L
        private const val REQUEST_TIMEOUT_MS = 8_000L
        private val ERROR_CODE_REGEX = Regex("^[A-Z_]{1,60}$")
        private val LOCALE_REGEX = Regex("^[a-z]{2}(?:-[A-Z]{2})?$")
        private val ALLOWED_RTDB_FIELDS = setOf("profile")
        private val REVOKED_SESSION_CODES = setOf(
            "INVALID_REFRESH_TOKEN",
            "INVALID_GRANT",
            "TOKEN_EXPIRED",
            "USER_DISABLED",
            "USER_NOT_FOUND",
            "INVALID_SESSION"
        )

        /** Creates the default Ktor OkHttp client with redirects disabled and 8s Firebase timeouts. */
        fun createDefaultClient(): HttpClient = HttpClient(OkHttp) {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = REQUEST_TIMEOUT_MS
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
            }
        }
    }
}
