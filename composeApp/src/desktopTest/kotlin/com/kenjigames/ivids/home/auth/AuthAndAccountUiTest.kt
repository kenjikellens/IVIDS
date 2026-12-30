package com.kenjigames.ivids.home.auth

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import com.kenjigames.ivids.data.CloudAuthResult
import com.kenjigames.ivids.data.CloudAuthService
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.SecurePreferenceStore
import com.kenjigames.ivids.home.HomeLayout
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Compose UI interaction tests and visual proof renderer for [LoginScreen] and [AccountScreen]. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class AuthAndAccountUiTest {
    /** In-memory [SecurePreferenceStore] backing Compose UI tests cleanly. */
    private class MemorySecureStore : SecurePreferenceStore {
        private val entries = mutableMapOf<String, String>()

        /** Returns the stored value for [key], or `null` when absent. */
        override fun getString(key: String): String? = entries[key]

        /** Persists [value] under [key] in memory. */
        override fun setString(key: String, value: String): Boolean {
            entries[key] = value
            return true
        }
    }

    private val enJson: String by lazy {
        val file = listOf(
            File("app/src/main/assets/main/gui/lang/en.json"),
            File("../app/src/main/assets/main/gui/lang/en.json")
        ).firstOrNull { it.isFile }
        file?.readText().orEmpty()
    }

    private val proofDir: File by lazy {
        val base = if (File("composeApp").isDirectory) File("composeApp/build/reports/ui-proof")
        else File("build/reports/ui-proof")
        base.apply { mkdirs() }
    }

    /** Verifies LoginScreen tab switching, field validation, Reset flow, rate-limit cooldown, and Sign In. */
    @Test
    fun loginScreenTabsValidationResetCooldownAndSignInWork() = runComposeUiTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        server.createContext("/v1/accounts:signInWithPassword") { exchange ->
            val req = Json.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject
            val password = (req["password"] as? JsonPrimitive)?.contentOrNull
            if (password == "valid-pass-1") {
                exchange.respondJson(
                    200,
                    """{"localId":"uid-ui","email":"ui@example.com","displayName":"UiTester","idToken":"tok-1","refreshToken":"ref-1","expiresIn":"3600"}"""
                )
            } else {
                exchange.respondJson(400, """{"error":{"message":"INVALID_LOGIN_CREDENTIALS"}}""")
            }
        }
        server.createContext("/rtdb/users/uid-ui.json") { exchange ->
            exchange.respondJson(200, """{"profile":{"name":"UiTester","color":"#46d369"}}""")
        }
        server.createContext("/v1/accounts:sendOobCode") { exchange ->
            exchange.respondJson(200, """{"email":"ui@example.com"}""")
        }
        server.start()

        val now = AtomicLong(10_000L)
        val service = createService(baseUrl, MemorySecureStore()) { now.get() }
        var authenticated: CloudAuthResult.Authenticated? = null
        val screen = LoginScreen(
            authService = service,
            layout = HomeLayout.Desktop,
            i18n = I18nCatalog(enJson),
            clock = { now.get() },
            onAuthenticated = { authenticated = it }
        )
        try {
            setContent { screen.Content() }

            // Switch to Register tab: Username field and 8-char password hint become visible.
            onNodeWithTag("login_tab_register").performClick()
            waitForIdle()
            onNodeWithTag("login_username").assertIsDisplayed()
            onNodeWithTag("login_password_hint").assertIsDisplayed()

            // Invalid email validation.
            onNodeWithTag("login_email").performTextInput("not-an-email")
            onNodeWithTag("login_submit").performClick()
            waitForIdle()
            onNodeWithText("Please enter a valid email").assertIsDisplayed()

            // Empty username validation.
            onNodeWithTag("login_email").performTextClearance()
            onNodeWithTag("login_email").performTextInput("ui@example.com")
            onNodeWithTag("login_submit").performClick()
            waitForIdle()
            onNodeWithText("Username is required").assertIsDisplayed()

            // Short password validation in Register mode.
            onNodeWithTag("login_username").performTextInput("UiTester")
            onNodeWithTag("login_password").performTextInput("short")
            onNodeWithTag("login_submit").performClick()
            waitForIdle()
            onNodeWithText("Enter a password of at least 8 characters.").assertIsDisplayed()

            // Switch back to Sign In, test Forgot password? -> Reset mode -> Back to sign in.
            onNodeWithTag("login_tab_signin").performClick()
            waitForIdle()
            onNodeWithTag("login_forgot_password").performClick()
            waitForIdle()
            onNodeWithText("Reset password").assertIsDisplayed()
            onNodeWithTag("login_submit").performClick()
            waitForIdle()
            onNodeWithText("If an account exists for ui@example.com, a reset email has been sent. Check your inbox and spam.")
                .assertIsDisplayed()
            onNodeWithTag("login_reset_back").performClick()
            waitForIdle()

            // Trigger 3 consecutive invalid sign-in attempts to activate 30s rate-limit cooldown.
            onNodeWithTag("login_password").performTextClearance()
            onNodeWithTag("login_password").performTextInput("bad-pass")
            repeat(3) {
                onNodeWithTag("login_submit").performClick()
                waitForIdle()
            }
            onNodeWithText("Too many attempts. Try again in 30s.").assertIsDisplayed()

            // Advance clock past 30s cooldown and submit valid credentials.
            now.addAndGet(31_000L)
            onNodeWithTag("login_password").performTextClearance()
            onNodeWithTag("login_password").performTextInput("valid-pass-1")
            onNodeWithTag("login_submit").performClick()
            waitUntil(timeoutMillis = 3_000L) { authenticated != null }
            assertEquals("UiTester", authenticated?.session?.username)
        } finally {
            service.close()
            server.stop(0)
        }
    }

    /** Verifies AccountScreen Guest state, avatar placeholder, and Sign In / Create Account navigation callbacks. */
    @Test
    fun accountScreenGuestButtonsAndLayoutWork() = runComposeUiTest {
        val secure = MemorySecureStore()
        val now = AtomicLong(50_000L)
        val service = createService("http://127.0.0.1:1", secure) { now.get() }
        var signInClicked = false
        var createAccountClicked = false
        val screen = AccountScreen(
            authService = service,
            layout = HomeLayout.Phone,
            i18n = I18nCatalog(enJson),
            clock = { now.get() },
            onSignIn = { signInClicked = true },
            onCreateAccount = { createAccountClicked = true }
        )
        try {
            setContent { screen.Content() }

            onNodeWithText("Not Signed In").assertIsDisplayed()
            onNodeWithText("?").assertIsDisplayed()
            onNodeWithTag("account_sign_in").performClick()
            onNodeWithTag("account_create_account").performClick()
            assertTrue(signInClicked)
            assertTrue(createAccountClicked)
        } finally {
            service.close()
        }
    }

    /** Verifies AccountScreen signed-in live verification lookup, 60s resend cooldown disablement, and Sign Out. */
    @Test
    fun accountScreenSignedInResendCooldownAndSignOutWork() = runComposeUiTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        server.createContext("/token") { exchange ->
            exchange.respondJson(
                200,
                """{"user_id":"uid-acct","id_token":"acct-id","refresh_token":"acct-ref","expires_in":"3600"}"""
            )
        }
        server.createContext("/v1/accounts:lookup") { exchange ->
            exchange.respondJson(
                200,
                """{"users":[{"localId":"uid-acct","email":"kenji@example.com","emailVerified":false}]}"""
            )
        }
        server.createContext("/v1/accounts:sendOobCode") { exchange ->
            exchange.respondJson(200, """{"email":"kenji@example.com"}""")
        }
        server.start()

        val secure = MemorySecureStore()
        secure.setString(
            CloudAuthService.SESSION_KEY,
            """{"version":2,"pushId":"uid-acct","refreshToken":"acct-ref","email":"kenji@example.com","username":"Kenji","accentColor":"#00d4ff"}"""
        )
        val now = AtomicLong(50_000L)
        val service = createService(baseUrl, secure) { now.get() }
        var signedOutClicked = false
        val screen = AccountScreen(
            authService = service,
            layout = HomeLayout.Phone,
            i18n = I18nCatalog(enJson),
            clock = { now.get() },
            onSignedOut = { signedOutClicked = true }
        )
        try {
            setContent { screen.Content() }

            onNodeWithText("Kenji").assertIsDisplayed()
            onNodeWithText("K").assertIsDisplayed()
            onNodeWithText("kenji@example.com").assertIsDisplayed()
            waitUntil(timeoutMillis = 3_000L) {
                runCatching { onNodeWithText("Email not verified").assertIsDisplayed() }.isSuccess
            }

            // Click Resend verification email -> shows requested message and enters 60s disabled cooldown.
            onNodeWithTag("account_resend_verification").assertIsEnabled()
            onNodeWithTag("account_resend_verification").performClick()
            waitUntil(timeoutMillis = 3_000L) {
                runCatching {
                    onNodeWithText("Verification email requested for kenji@example.com. Check your inbox and spam.")
                        .assertIsDisplayed()
                }.isSuccess
            }
            onNodeWithTag("account_resend_verification").assertIsNotEnabled()

            // Click Sign Out -> clears session and returns screen to Guest Mode.
            onNodeWithTag("account_sign_out").performClick()
            waitForIdle()
            assertTrue(signedOutClicked)
            assertNull(service.currentSession())
            onNodeWithText("Not Signed In").assertIsDisplayed()
        } finally {
            service.close()
            server.stop(0)
        }
    }

    /** Renders visual proof PNGs `login-desktop.png` and `account-phone.png` into `composeApp/build/reports/ui-proof/`. */
    @Test
    fun renderLoginDesktopAndAccountPhoneVisualProofs() {
        val i18n = I18nCatalog(enJson)
        val loginStore = MemorySecureStore()
        val loginService = createService("http://127.0.0.1:1", loginStore) { 1_000L }

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        server.createContext("/token") { exchange ->
            exchange.respondJson(
                200,
                """{"user_id":"uid-proof","id_token":"proof-id","refresh_token":"proof-ref","expires_in":"3600"}"""
            )
        }
        server.createContext("/v1/accounts:lookup") { exchange ->
            exchange.respondJson(
                200,
                """{"users":[{"localId":"uid-proof","email":"kenji@ivids.app","emailVerified":false}]}"""
            )
        }
        server.start()

        val accountStore = MemorySecureStore()
        accountStore.setString(
            CloudAuthService.SESSION_KEY,
            """{"version":2,"pushId":"uid-proof","refreshToken":"proof-ref","email":"kenji@ivids.app","username":"Kenji","accentColor":"#46d369"}"""
        )
        val accountService = createService(baseUrl, accountStore) { 1_000L }
        try {
            val loginPng = File(proofDir, "login-desktop.png")
            renderPng(loginPng, 1280, 720, 1f) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                    LoginScreen(
                        authService = loginService,
                        layout = HomeLayout.Desktop,
                        i18n = i18n
                    ).Content()
                }
            }

            val accountPng = File(proofDir, "account-phone.png")
            renderPng(accountPng, 412, 915, 1f) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                    AccountScreen(
                        authService = accountService,
                        layout = HomeLayout.Phone,
                        i18n = i18n
                    ).Content()
                }
            }

            assertTrue(loginPng.isFile && loginPng.length() > 1000)
            assertTrue(accountPng.isFile && accountPng.length() > 1000)
            assertNotNull(accountService.currentSession())
        } finally {
            loginService.close()
            accountService.close()
            server.stop(0)
        }
    }

    /** Creates a [CloudAuthService] pointing at [baseUrl] with an injectable [clock]. */
    private fun createService(
        baseUrl: String,
        secureStore: SecurePreferenceStore,
        clock: () -> Long
    ): CloudAuthService = CloudAuthService(
        secureStore = secureStore,
        apiKey = "test-api-key",
        authBaseUrl = "$baseUrl/v1",
        tokenUrl = "$baseUrl/token",
        databaseUrl = "$baseUrl/rtdb",
        clock = clock
    )

    /** Renders a Compose hierarchy into an offscreen Skia scene and saves a PNG image. */
    private fun renderPng(
        target: File,
        width: Int,
        height: Int,
        scale: Float,
        content: @androidx.compose.runtime.Composable () -> Unit
    ) {
        val scene = ImageComposeScene(width = width, height = height, density = Density(scale)) {
            CompositionLocalProvider(LocalDensity provides Density(scale)) {
                content()
            }
        }
        try {
            repeat(3) { scene.render(it * 16_000_000L) }
            val image = scene.render(100_000_000L)
            val bytes = image.encodeToData(EncodedImageFormat.PNG)?.bytes
                ?: error("Failed to encode PNG for ${target.name}")
            target.writeBytes(bytes)
        } finally {
            scene.close()
        }
    }

    /** Writes a UTF-8 JSON response with [statusCode] and closes the exchange. */
    private fun HttpExchange.respondJson(statusCode: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(statusCode, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
