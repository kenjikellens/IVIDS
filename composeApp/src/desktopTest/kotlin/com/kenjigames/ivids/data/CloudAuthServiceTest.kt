package com.kenjigames.ivids.data

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Hermetic HTTP and encrypted-storage tests for [CloudAuthService]. */
class CloudAuthServiceTest {
    /** In-memory [SecurePreferenceStore] implementation used to verify session persistence and clearing. */
    private class MemorySecureStore : SecurePreferenceStore {
        val entries = mutableMapOf<String, String>()

        /** Returns the stored value for [key], or `null` when absent. */
        override fun getString(key: String): String? = entries[key]

        /** Saves [value] under [key] in memory. */
        override fun setString(key: String, value: String): Boolean {
            entries[key] = value
            return true
        }
    }

    /** Verifies sign-in, RTDB profile hydration, redacted token persistence, and invalid credential mapping. */
    @Test
    fun signInHydratesProfilePersistsMetadataAndMapsCredentialErrors() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        server.createContext("/v1/accounts:signInWithPassword") { exchange ->
            val body = exchange.readBodyJson()
            val password = body.text("password")
            if (password == "wrong-pass") {
                exchange.respondJson(400, """{"error":{"code":400,"message":"INVALID_LOGIN_CREDENTIALS"}}""")
            } else {
                exchange.respondJson(
                    200,
                    """{"localId":"uid-42","email":"alice@example.com","displayName":"AliceAuth","idToken":"id-token-1","refreshToken":"refresh-1","expiresIn":"3600"}"""
                )
            }
        }
        server.createContext("/rtdb/users/uid-42.json") { exchange ->
            exchange.respondJson(
                200,
                """{"profile":{"name":"Alice Cloud","color":"#00d4ff"}}"""
            )
        }
        server.start()

        val secure = MemorySecureStore()
        var now = 1_000_000L
        val service = createService(baseUrl, secure) { now }
        try {
            val failed = service.signIn("alice@example.com", "wrong-pass")
            val failure = assertIs<CloudAuthResult.Failure>(failed)
            assertEquals(CloudAuthResult.FailureReason.InvalidCredentials, failure.reason)
            assertNull(service.currentSession())

            val result = service.signIn("  ALICE@Example.com ", "correct-pass")
            val authenticated = assertIs<CloudAuthResult.Authenticated>(result)
            assertEquals("uid-42", authenticated.session.pushId)
            assertEquals("Alice Cloud", authenticated.session.username)
            assertEquals("#00d4ff", authenticated.session.accentColor)
            assertEquals("id-token-1", authenticated.session.idToken)
            assertTrue(authenticated.session.hasValidToken(now))

            val storedSessionJson = secure.getString(CloudAuthService.SESSION_KEY)
            assertNotNull(storedSessionJson)
            assertFalse(storedSessionJson.contains("id-token-1"))
            assertTrue(storedSessionJson.contains("refresh-1"))

            // Reload into a fresh service instance from SecurePreferenceStore without an in-memory idToken.
            val reloadedService = createService(baseUrl, secure) { now }
            try {
                val restored = reloadedService.currentSession()
                assertNotNull(restored)
                assertEquals("uid-42", restored.pushId)
                assertEquals("Alice Cloud", restored.username)
                assertEquals("#00d4ff", restored.accentColor)
                assertEquals("", restored.idToken)
            } finally {
                reloadedService.close()
            }
        } finally {
            service.close()
            server.stop(0)
        }
    }

    /** Verifies registration updates displayName, PUTs RTDB profile, dispatches VERIFY_EMAIL, and maps EMAIL_EXISTS. */
    @Test
    fun registerCreatesProfileSendsVerificationAndMapsDuplicateEmail() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        var capturedProfilePut: JsonObject? = null
        var capturedOobRequest: JsonObject? = null
        var capturedLocaleHeader: String? = null

        server.createContext("/v1/accounts:signUp") { exchange ->
            val email = exchange.readBodyJson().text("email")
            if (email == "taken@example.com") {
                exchange.respondJson(400, """{"error":{"code":400,"message":"EMAIL_EXISTS"}}""")
            } else {
                exchange.respondJson(
                    200,
                    """{"localId":"uid-new","email":"$email","idToken":"id-new-1","refreshToken":"ref-new-1","expiresIn":"3600"}"""
                )
            }
        }
        server.createContext("/v1/accounts:update") { exchange ->
            val req = exchange.readBodyJson()
            exchange.respondJson(
                200,
                """{"localId":"uid-new","email":"bob@example.com","displayName":"${req.text("displayName")}","idToken":"id-new-2","refreshToken":"ref-new-1","expiresIn":"3600"}"""
            )
        }
        server.createContext("/rtdb/users/uid-new.json") { exchange ->
            exchange.respondJson(200, "null")
        }
        server.createContext("/rtdb/users/uid-new/profile.json") { exchange ->
            if (exchange.requestMethod == "PUT") {
                capturedProfilePut = exchange.readBodyJson()
                exchange.respondJson(200, capturedProfilePut.toString())
            } else {
                exchange.respondJson(405, """{"error":"method"}""")
            }
        }
        server.createContext("/v1/accounts:sendOobCode") { exchange ->
            capturedLocaleHeader = exchange.requestHeaders.getFirst("X-Firebase-Locale")
            capturedOobRequest = exchange.readBodyJson()
            exchange.respondJson(200, """{"email":"bob@example.com"}""")
        }
        server.start()

        val secure = MemorySecureStore()
        val service = createService(baseUrl, secure, languageProvider = { "nl" }) { 5_000L }
        try {
            val dup = service.register("taken@example.com", "Bob", "Password123")
            val dupFailure = assertIs<CloudAuthResult.Failure>(dup)
            assertEquals(CloudAuthResult.FailureReason.AlreadyRegistered, dupFailure.reason)

            val created = service.register("bob@example.com", "BobStream", "Password123")
            val auth = assertIs<CloudAuthResult.Authenticated>(created)
            assertTrue(auth.verificationSent)
            assertEquals("BobStream", auth.session.username)
            assertEquals("BobStream", capturedProfilePut?.text("name"))
            assertEquals("#46d369", capturedProfilePut?.text("color"))
            assertEquals("VERIFY_EMAIL", capturedOobRequest?.text("requestType"))
            assertEquals("nl", capturedLocaleHeader)
        } finally {
            service.close()
            server.stop(0)
        }
    }

    /** Verifies password reset hides unknown-account errors to prevent enumeration and surfaces server errors. */
    @Test
    fun resetPasswordHandlesUnknownEmailWithoutEnumerationAndReportsServerFailure() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        server.createContext("/v1/accounts:sendOobCode") { exchange ->
            val email = exchange.readBodyJson().text("email")
            when (email) {
                "missing@example.com" -> exchange.respondJson(400, """{"error":{"message":"EMAIL_NOT_FOUND"}}""")
                "error@example.com" -> exchange.respondJson(500, """{"error":{"message":"INTERNAL_ERROR"}}""")
                else -> exchange.respondJson(200, """{"email":"$email"}""")
            }
        }
        server.start()

        val service = createService(baseUrl, MemorySecureStore()) { 1_000L }
        try {
            assertIs<CloudAuthResult.PasswordResetSent>(service.resetPassword("user@example.com"))
            assertIs<CloudAuthResult.PasswordResetSent>(service.resetPassword("missing@example.com"))
            val serverErr = assertIs<CloudAuthResult.Failure>(service.resetPassword("error@example.com"))
            assertEquals(CloudAuthResult.FailureReason.Network, serverErr.reason)
        } finally {
            service.close()
            server.stop(0)
        }
    }

    /** Verifies token refresh, verification lookup, 60-second resend cooldown, and session sign-out/revocation. */
    @Test
    fun tokenRefreshVerificationLookupCooldownAndRevocationWork() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        val tokenCalls = AtomicInteger(0)
        val sendOobCalls = AtomicInteger(0)
        var emailVerifiedFlag = false
        var revokeRefresh = false

        server.createContext("/token") { exchange ->
            tokenCalls.incrementAndGet()
            if (revokeRefresh) {
                exchange.respondJson(400, """{"error":{"message":"INVALID_REFRESH_TOKEN"}}""")
            } else {
                exchange.respondJson(
                    200,
                    """{"user_id":"uid-77","id_token":"fresh-id-token","refresh_token":"fresh-ref-token","expires_in":"3600"}"""
                )
            }
        }
        server.createContext("/v1/accounts:lookup") { exchange ->
            exchange.respondJson(
                200,
                """{"users":[{"localId":"uid-77","email":"ver@example.com","emailVerified":$emailVerifiedFlag}]}"""
            )
        }
        server.createContext("/v1/accounts:sendOobCode") { exchange ->
            sendOobCalls.incrementAndGet()
            exchange.respondJson(200, """{"email":"ver@example.com"}""")
        }
        server.start()

        val secure = MemorySecureStore()
        secure.setString(
            CloudAuthService.SESSION_KEY,
            """{"version":2,"pushId":"uid-77","refreshToken":"stored-ref-1","email":"ver@example.com","username":"VerUser","accentColor":"#9146ff"}"""
        )
        val now = AtomicLong(100_000L)
        val service = createService(baseUrl, secure) { now.get() }
        try {
            // lookupVerification refreshes the missing idToken first.
            val lookup1 = assertIs<CloudAuthResult.VerificationStatus>(service.lookupVerification())
            assertFalse(lookup1.verified)
            assertEquals("ver@example.com", lookup1.email)
            assertEquals(1, tokenCalls.get())

            // First resend succeeds and starts 60-second cooldown.
            val resend1 = assertIs<CloudAuthResult.VerificationStatus>(service.resendVerificationEmail())
            assertTrue(resend1.sent)
            assertEquals(60_000L, resend1.cooldownRemainingMs)
            assertEquals(1, sendOobCalls.get())

            // Resending 15s later is blocked locally by cooldown without hitting sendOobCode.
            now.addAndGet(15_000L)
            val resendBlocked = assertIs<CloudAuthResult.VerificationStatus>(service.resendVerificationEmail())
            assertFalse(resendBlocked.sent)
            assertEquals(45_000L, resendBlocked.cooldownRemainingMs)
            assertEquals(1, sendOobCalls.get())

            // Advancing past 60s allows another sendOobCode dispatch.
            now.addAndGet(45_000L)
            val resend2 = assertIs<CloudAuthResult.VerificationStatus>(service.resendVerificationEmail())
            assertTrue(resend2.sent)
            assertEquals(2, sendOobCalls.get())

            // Once verified remotely, resend returns verified=true and skips sendOobCode.
            emailVerifiedFlag = true
            now.addAndGet(70_000L)
            val resendVerified = assertIs<CloudAuthResult.VerificationStatus>(service.resendVerificationEmail())
            assertTrue(resendVerified.verified)
            assertFalse(resendVerified.sent)
            assertEquals(2, sendOobCalls.get())

            // Simulated revocation during restoreSession clears persisted session state.
            revokeRefresh = true
            val freshService = createService(baseUrl, secure) { now.get() }
            try {
                freshService.restoreSession()
                assertNull(freshService.currentSession())
                assertEquals("", secure.getString(CloudAuthService.SESSION_KEY))
            } finally {
                freshService.close()
            }

            // Explicit signOut clears active session state.
            service.signOut()
            assertNull(service.currentSession())
        } finally {
            service.close()
            server.stop(0)
        }
    }

    /** Verifies real Windows DPAPI encrypted session persistence round-trip when running on Windows. */
    @Test
    fun desktopDpapiEncryptedSessionRoundTripWorks() {
        if (!System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) return

        val dir = createTempDirectory("ivids-cloud-dpapi").toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        server.createContext("/v1/accounts:signInWithPassword") { exchange ->
            exchange.respondJson(
                200,
                """{"localId":"dpapi-user","email":"dpapi@example.com","displayName":"DpapiUser","idToken":"dpapi-id","refreshToken":"dpapi-refresh","expiresIn":"3600"}"""
            )
        }
        server.createContext("/rtdb/users/dpapi-user.json") { exchange ->
            exchange.respondJson(200, """{"profile":{"name":"DpapiUser","color":"#ffd700"}}""")
        }
        server.start()
        try {
            val store1 = DesktopSecurePreferenceStore(dir)
            val svc1 = createService(baseUrl, store1) { 1_000L }
            try {
                runBlocking {
                    assertIs<CloudAuthResult.Authenticated>(svc1.signIn("dpapi@example.com", "secret123"))
                }
            } finally {
                svc1.close()
            }

            val store2 = DesktopSecurePreferenceStore(dir)
            val svc2 = createService(baseUrl, store2) { 2_000L }
            try {
                val restored = svc2.currentSession()
                assertNotNull(restored)
                assertEquals("dpapi-user", restored.pushId)
                assertEquals("DpapiUser", restored.username)
                assertEquals("#ffd700", restored.accentColor)
                svc2.signOut()
                assertNull(svc2.currentSession())
            } finally {
                svc2.close()
            }
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    /** Creates a [CloudAuthService] pointing at the hermetic local [baseUrl]. */
    private fun createService(
        baseUrl: String,
        secureStore: SecurePreferenceStore,
        languageProvider: () -> String? = { null },
        clock: () -> Long
    ): CloudAuthService = CloudAuthService(
        secureStore = secureStore,
        apiKey = "test-api-key",
        authBaseUrl = "$baseUrl/v1",
        tokenUrl = "$baseUrl/token",
        databaseUrl = "$baseUrl/rtdb",
        clock = clock,
        languageProvider = languageProvider
    )

    /** Reads the HTTP request body as a [JsonObject]. */
    private fun HttpExchange.readBodyJson(): JsonObject =
        Json.parseToJsonElement(requestBody.readBytes().decodeToString()).jsonObject

    /** Extracts a string primitive for [key] from this [JsonObject]. */
    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    /** Writes a UTF-8 JSON response with [statusCode] and closes the exchange. */
    private fun HttpExchange.respondJson(statusCode: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(statusCode, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
