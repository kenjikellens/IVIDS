package com.kenjigames.ivids.home.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kenjigames.ivids.data.CloudAccountSession
import com.kenjigames.ivids.data.CloudAuthResult
import com.kenjigames.ivids.data.CloudAuthService
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.home.HomeLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * Multi-platform Cloud Authentication screen supporting Sign In, Register, and Password Reset modes.
 *
 * Adapts between edge-to-edge Phone layout and centered Desktop/TV panel with D-pad focus rings.
 */
class LoginScreen(
    private val authService: CloudAuthService,
    private val layout: HomeLayout,
    private val label: (String, String) -> String = { _, fallback -> fallback },
    private val accentColorHex: String = CloudAccountSession.DEFAULT_ACCENT_COLOR,
    private val initialMode: Mode = Mode.SignIn,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onAuthenticated: (CloudAuthResult.Authenticated) -> Unit = {},
    private val onBack: () -> Unit = {}
) {
    /** Active authentication workflow mode presented by [LoginScreen]. */
    enum class Mode {
        SignIn,
        Register,
        Reset
    }

    /** Visual classification for inline validation and server response banners. */
    private enum class MessageType {
        Error,
        Success
    }

    /** Tracks failed sign-in attempts and progressive lockout deadline timestamps. */
    private data class RateLimitState(
        val attempts: Int = 0,
        val lockedUntilEpochMs: Long = 0L
    )

    /** Convenience constructor resolving localization keys directly from an [I18nCatalog]. */
    constructor(
        authService: CloudAuthService,
        layout: HomeLayout,
        i18n: I18nCatalog,
        accentColorHex: String = CloudAccountSession.DEFAULT_ACCENT_COLOR,
        initialMode: Mode = Mode.SignIn,
        clock: () -> Long = { System.currentTimeMillis() },
        onAuthenticated: (CloudAuthResult.Authenticated) -> Unit = {},
        onBack: () -> Unit = {}
    ) : this(
        authService = authService,
        layout = layout,
        label = { key, fallback -> i18n.text(key, fallback) },
        accentColorHex = accentColorHex,
        initialMode = initialMode,
        clock = clock,
        onAuthenticated = onAuthenticated,
        onBack = onBack
    )

    private val isPhone: Boolean get() = layout == HomeLayout.Phone
    private val isTv: Boolean get() = layout == HomeLayout.Television
    private val background: Color get() = if (isPhone) Color(0xff090909) else Color(0xff101010)
    private val panelSurface: Color get() = Color(0xff161616)
    private val controlSurface: Color get() = Color(0xff222222)
    private val mutedText: Color get() = Color(0xffa3a3a3)
    private val accent: Color get() = parseAccent(accentColorHex)

    /** Renders the responsive Cloud Auth screen, mode tabs, validated form fields, and cooldown banner. */
    @Composable
    fun Content() {
        val scope = rememberCoroutineScope()
        var mode by remember(initialMode) { mutableStateOf(initialMode) }
        var email by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var showPassword by remember { mutableStateOf(false) }
        var isSubmitting by remember { mutableStateOf(false) }
        var statusText by remember { mutableStateOf<String?>(null) }
        var statusType by remember { mutableStateOf(MessageType.Error) }
        var rateLimit by remember { mutableStateOf(RateLimitState()) }

        /** Switches between authentication modes when no submission is in flight and clears stale messages. */
        fun switchMode(nextMode: Mode) {
            if (isSubmitting) return
            mode = nextMode
            statusText = null
        }

        /** Handles Back navigation, returning from Reset to SignIn before exiting the screen. */
        fun handleBackAction() {
            if (mode == Mode.Reset) {
                email = email.trim()
                switchMode(Mode.SignIn)
            } else {
                authService.cancelPendingAuthentication()
                onBack()
            }
        }

        /** Evaluates active lockout duration and updates the rate-limit countdown message when locked. */
        fun refreshLockMessage(): Boolean {
            val remainingMs = rateLimit.lockedUntilEpochMs - clock()
            return if (remainingMs > 0L) {
                val seconds = ceil(remainingMs / 1000.0).toInt().coerceAtLeast(1)
                statusType = MessageType.Error
                statusText = formatLabel(
                    "login.errorRateLimit",
                    "Too many attempts. Try again in {seconds}s.",
                    "seconds" to seconds.toString()
                )
                true
            } else {
                if (rateLimit.lockedUntilEpochMs > 0L) {
                    rateLimit = rateLimit.copy(lockedUntilEpochMs = 0L)
                    statusText = null
                }
                false
            }
        }

        LaunchedEffect(rateLimit.lockedUntilEpochMs) {
            if (rateLimit.lockedUntilEpochMs <= 0L) return@LaunchedEffect
            while (refreshLockMessage()) {
                delay(1_000L)
            }
        }

        /** Validates form inputs and dispatches sign-in, registration, or password reset through [authService]. */
        fun submitForm() {
            if (isSubmitting) return
            if (refreshLockMessage()) return

            val trimmedEmail = email.trim().lowercase()
            email = trimmedEmail
            val trimmedUsername = username.trim().take(MAX_USERNAME_LENGTH)
            username = trimmedUsername

            if (mode == Mode.Reset) {
                if (!EMAIL_REGEX.matches(trimmedEmail)) {
                    statusType = MessageType.Error
                    statusText = label("login.errorInvalidEmail", "Please enter a valid email")
                    return
                }
                isSubmitting = true
                statusText = null
                scope.launch {
                    try {
                        when (authService.resetPassword(trimmedEmail)) {
                            is CloudAuthResult.PasswordResetSent -> {
                                statusType = MessageType.Success
                                statusText = formatLabel(
                                    "login.passwordResetSent",
                                    "If an account exists for {email}, a reset email has been sent. Check your inbox and spam.",
                                    "email" to trimmedEmail
                                )
                            }
                            else -> {
                                statusType = MessageType.Error
                                statusText = label("login.errorNetwork", "Could not reach the server. Check your connection.")
                            }
                        }
                    } finally {
                        isSubmitting = false
                    }
                }
                return
            }

            val validationError = validateCredentials(mode, trimmedEmail, trimmedUsername, password)
            if (validationError != null) {
                statusType = MessageType.Error
                statusText = validationError
                return
            }

            val submittingMode = mode
            isSubmitting = true
            statusText = null
            scope.launch {
                try {
                    val result = if (submittingMode == Mode.Register) {
                        authService.register(trimmedEmail, trimmedUsername, password)
                    } else {
                        authService.signIn(trimmedEmail, password)
                    }
                    when (result) {
                        is CloudAuthResult.Authenticated -> {
                            rateLimit = RateLimitState()
                            statusType = MessageType.Success
                            statusText = if (submittingMode == Mode.Register) {
                                label("login.successRegistered", "Account created!")
                            } else {
                                formatLabel(
                                    "login.successLoggedIn",
                                    "Welcome back, {name}!",
                                    "name" to result.session.username
                                )
                            }
                            onAuthenticated(result)
                        }
                        is CloudAuthResult.Failure -> {
                            when (result.reason) {
                                CloudAuthResult.FailureReason.AlreadyRegistered -> {
                                    statusType = MessageType.Error
                                    statusText = label(
                                        "login.errorAlreadyRegistered",
                                        "This account already exists. Try signing in."
                                    )
                                }
                                CloudAuthResult.FailureReason.InvalidCredentials -> {
                                    val nextAttempts = rateLimit.attempts + 1
                                    val cooldownMs = cooldownForAttempts(nextAttempts)
                                    val lockedUntil = if (cooldownMs > 0L) clock() + cooldownMs else 0L
                                    rateLimit = RateLimitState(attempts = nextAttempts, lockedUntilEpochMs = lockedUntil)
                                    if (lockedUntil > 0L) {
                                        refreshLockMessage()
                                    } else {
                                        statusType = MessageType.Error
                                        statusText = label(
                                            "login.errorLoginFailed",
                                            "Invalid credentials. Please try again."
                                        )
                                    }
                                }
                                CloudAuthResult.FailureReason.Cancelled -> Unit
                                else -> {
                                    statusType = MessageType.Error
                                    statusText = label(
                                        "login.errorNetwork",
                                        "Could not reach the server. Check your connection."
                                    )
                                }
                            }
                        }
                        else -> Unit
                    }
                } finally {
                    isSubmitting = false
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(background)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Escape || event.key == Key.Back)
                    ) {
                        handleBackAction()
                        true
                    } else false
                }
        ) {
            val formContent: @Composable () -> Unit = {
                AuthFormBody(
                    mode = mode,
                    email = email,
                    onEmailChange = { email = it },
                    username = username,
                    onUsernameChange = { username = it.take(MAX_USERNAME_LENGTH) },
                    password = password,
                    onPasswordChange = { password = it.take(MAX_PASSWORD_LENGTH) },
                    showPassword = showPassword,
                    onTogglePasswordVisibility = { showPassword = !showPassword },
                    isSubmitting = isSubmitting,
                    statusText = statusText,
                    statusType = statusType,
                    onSwitchMode = ::switchMode,
                    onForgotPassword = {
                        email = email.trim()
                        switchMode(Mode.Reset)
                    },
                    onSubmit = ::submitForm,
                    onBack = ::handleBackAction
                )
            }

            if (isPhone) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
                        formContent()
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = panelSurface,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                        modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth()
                    ) {
                        Box(Modifier.fillMaxWidth().padding(28.dp)) {
                            formContent()
                        }
                    }
                }
            }
        }
    }

    /** Renders the complete form body shared across Phone and Desktop/TV containers. */
    @Composable
    private fun AuthFormBody(
        mode: Mode,
        email: String,
        onEmailChange: (String) -> Unit,
        username: String,
        onUsernameChange: (String) -> Unit,
        password: String,
        onPasswordChange: (String) -> Unit,
        showPassword: Boolean,
        onTogglePasswordVisibility: () -> Unit,
        isSubmitting: Boolean,
        statusText: String?,
        statusType: MessageType,
        onSwitchMode: (Mode) -> Unit,
        onForgotPassword: () -> Unit,
        onSubmit: () -> Unit,
        onBack: () -> Unit
    ) {
        val title = when (mode) {
            Mode.SignIn -> label("login.signInTitle", "Sign In")
            Mode.Register -> label("login.registerTitle", "Register")
            Mode.Reset -> label("login.resetTitle", "Reset password")
        }
        val subtitle = when (mode) {
            Mode.SignIn -> label("login.signInSubtitle", "Log in to your account")
            Mode.Register -> label("login.registerSubtitle", "Register your account")
            Mode.Reset -> label("login.resetSubtitle", "Enter your email to receive a reset link.")
        }
        val submitLabel = when {
            isSubmitting -> "..."
            mode == Mode.Reset -> label("login.sendResetEmail", "Send reset email")
            mode == Mode.Register -> label("login.registerBtn", "Create Account")
            else -> label("login.signInBtn", "Sign In")
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(Modifier.fillMaxWidth()) {
                BackIconButton(
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.TopStart).testTag("login_back")
                )
                if (!isPhone) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 44.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = if (isTv) 28.sp else 24.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("login_title")
                        )
                        Text(
                            text = subtitle,
                            color = mutedText,
                            fontSize = if (isTv) 15.sp else 14.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("login_subtitle")
                        )
                    }
                }
            }

            if (isPhone) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("login_title")
                    )
                    Text(
                        text = subtitle,
                        color = mutedText,
                        fontSize = 14.sp,
                        modifier = Modifier.testTag("login_subtitle")
                    )
                }
            }

            if (mode != Mode.Reset) {
                ModeTabBar(
                    activeMode = mode,
                    enabled = !isSubmitting,
                    onSelectMode = onSwitchMode
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AuthField(
                    value = email,
                    onValueChange = onEmailChange,
                    fieldLabel = label("login.emailLabel", "Email"),
                    placeholder = label("login.emailPlaceholder", "Enter your email"),
                    keyboardType = KeyboardType.Email,
                    imeAction = if (mode == Mode.Reset) ImeAction.Done else ImeAction.Next,
                    onDone = { if (mode == Mode.Reset) onSubmit() },
                    modifier = Modifier.testTag("login_email")
                )

                if (mode == Mode.Register) {
                    AuthField(
                        value = username,
                        onValueChange = onUsernameChange,
                        fieldLabel = label("login.usernameLabel", "Username"),
                        placeholder = label("login.usernamePlaceholder", "Enter your username"),
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next,
                        modifier = Modifier.testTag("login_username")
                    )
                }

                if (mode != Mode.Reset) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = label("login.passwordLabel", "Password"),
                                color = if (isPhone) Color.White.copy(alpha = 0.85f) else Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (mode == Mode.Register) {
                                Text(
                                    text = label("login.passwordHint", "At least 8 characters"),
                                    color = mutedText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.testTag("login_password_hint")
                                )
                            }
                        }
                        AuthField(
                            value = password,
                            onValueChange = onPasswordChange,
                            fieldLabel = null,
                            placeholder = "",
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            onDone = onSubmit,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                AuthIconAction(
                                    onClick = onTogglePasswordVisibility,
                                    icon = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = label("login.passwordLabel", "Password")
                                )
                            },
                            modifier = Modifier.testTag("login_password")
                        )
                        if (mode == Mode.SignIn) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                ActionButton(
                                    text = label("login.forgotPassword", "Forgot password?"),
                                    onClick = onForgotPassword,
                                    enabled = !isSubmitting,
                                    ghost = true,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.testTag("login_forgot_password")
                                )
                            }
                        }
                    }
                }
            }

            if (!statusText.isNullOrBlank()) {
                val isError = statusType == MessageType.Error
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isError) Color(0x33b92b23) else accent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, if (isError) Color(0xffb92b23) else accent.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth().testTag("login_message")
                ) {
                    Text(
                        text = statusText,
                        color = if (isError) Color(0xffffb4ab) else Color(0xffb8f7ca),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ActionButton(
                    text = submitLabel,
                    onClick = onSubmit,
                    enabled = !isSubmitting,
                    primary = true,
                    shape = if (isPhone) RoundedCornerShape(24.dp) else RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().testTag("login_submit")
                )

                if (mode == Mode.Reset) {
                    ActionButton(
                        text = label("login.backToSignIn", "Back to sign in"),
                        onClick = { onSwitchMode(Mode.SignIn) },
                        enabled = !isSubmitting,
                        primary = false,
                        shape = if (isPhone) RoundedCornerShape(24.dp) else RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("login_reset_back")
                    )
                } else if (!isPhone) {
                    ActionButton(
                        text = label("common.cancel", "Cancel"),
                        onClick = onBack,
                        enabled = !isSubmitting,
                        primary = false,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("login_cancel")
                    )
                }
            }
        }
    }

    /** Renders the Sign In / Register mode switcher using YouTube-style underlines on Phone and pills on Desktop/TV. */
    @Composable
    private fun ModeTabBar(
        activeMode: Mode,
        enabled: Boolean,
        onSelectMode: (Mode) -> Unit
    ) {
        if (isPhone) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    PhoneTabItem(
                        text = label("login.signInTab", "Sign In"),
                        selected = activeMode == Mode.SignIn,
                        enabled = enabled,
                        onClick = { onSelectMode(Mode.SignIn) },
                        modifier = Modifier.weight(1f).testTag("login_tab_signin")
                    )
                    PhoneTabItem(
                        text = label("login.registerTab", "Register"),
                        selected = activeMode == Mode.Register,
                        enabled = enabled,
                        onClick = { onSelectMode(Mode.Register) },
                        modifier = Modifier.weight(1f).testTag("login_tab_register")
                    )
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DesktopTabItem(
                    text = label("login.signInTab", "Sign In"),
                    selected = activeMode == Mode.SignIn,
                    enabled = enabled,
                    onClick = { onSelectMode(Mode.SignIn) },
                    modifier = Modifier.weight(1f).testTag("login_tab_signin")
                )
                DesktopTabItem(
                    text = label("login.registerTab", "Register"),
                    selected = activeMode == Mode.Register,
                    enabled = enabled,
                    onClick = { onSelectMode(Mode.Register) },
                    modifier = Modifier.weight(1f).testTag("login_tab_register")
                )
            }
        }
    }

    /** Renders a touch-friendly underline tab item for the Phone auth header. */
    @Composable
    private fun PhoneTabItem(
        text: String,
        selected: Boolean,
        enabled: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            color = Color.Transparent,
            modifier = modifier.heightIn(min = 48.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = text,
                    color = if (selected) Color.White else mutedText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(if (selected) Color.White else Color.Transparent)
                )
            }
        }
    }

    /** Renders a Desktop/TV tab button with `2.dp` white D-pad focus border when focused. */
    @Composable
    private fun DesktopTabItem(
        text: String,
        selected: Boolean,
        enabled: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val fill = when {
            selected -> accent.copy(alpha = if (focused || hovered) 0.30f else 0.20f)
            focused -> Color.White.copy(alpha = 0.16f)
            hovered -> Color.White.copy(alpha = 0.10f)
            else -> controlSurface
        }
        val border = when {
            focused -> BorderStroke(2.dp, Color.White)
            selected -> BorderStroke(1.dp, accent.copy(alpha = 0.7f))
            else -> null
        }
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            color = fill,
            border = border,
            interactionSource = hover,
            modifier = modifier
                .heightIn(min = 44.dp)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = text,
                    color = Color.White,
                    fontSize = if (isTv) 16.sp else 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    /** Renders the top-left circular back trigger with transparent Phone styling or D-pad focus ring on Desktop/TV. */
    @Composable
    private fun BackIconButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val bg = when {
            isPhone -> Color.Transparent
            focused || hovered -> Color.White.copy(alpha = 0.18f)
            else -> controlSurface
        }
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = bg,
            border = if (focused && !isPhone) BorderStroke(2.dp, Color.White) else null,
            interactionSource = hover,
            modifier = modifier.size(40.dp).onFocusChanged { focused = it.isFocused }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = label("details.back", "Back"),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }

    /** Renders a compact dark icon button inside text field trailing slots. */
    @Composable
    private fun AuthIconAction(
        onClick: () -> Unit,
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        contentDescription: String
    ) {
        var focused by remember { mutableStateOf(false) }
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = Color.Transparent,
            border = if (focused && !isPhone) BorderStroke(2.dp, Color.White) else null,
            modifier = Modifier.size(34.dp).onFocusChanged { focused = it.isFocused }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription, tint = mutedText, modifier = Modifier.size(18.dp))
            }
        }
    }

    /** Renders a dark-themed input field with optional header label and IME action handling. */
    @Composable
    private fun AuthField(
        value: String,
        onValueChange: (String) -> Unit,
        fieldLabel: String?,
        placeholder: String,
        keyboardType: KeyboardType,
        imeAction: ImeAction,
        modifier: Modifier = Modifier,
        onDone: () -> Unit = {},
        visualTransformation: VisualTransformation = VisualTransformation.None,
        trailingIcon: (@Composable () -> Unit)? = null
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!fieldLabel.isNullOrBlank()) {
                Text(
                    text = fieldLabel,
                    color = if (isPhone) Color.White.copy(alpha = 0.85f) else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder, color = mutedText) }) else null,
                visualTransformation = visualTransformation,
                trailingIcon = trailingIcon,
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = imeAction,
                    autoCorrectEnabled = false
                ),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = if (isPhone) accent else Color.White,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = accent,
                    focusedContainerColor = Color(0xff101010),
                    unfocusedContainerColor = Color(0xff101010)
                ),
                modifier = modifier.fillMaxWidth()
            )
        }
    }

    /** Renders primary, secondary, or ghost action buttons with Phone pill styling or Desktop/TV focus borders. */
    @Composable
    private fun ActionButton(
        text: String,
        onClick: () -> Unit,
        enabled: Boolean,
        shape: Shape,
        modifier: Modifier = Modifier,
        primary: Boolean = false,
        ghost: Boolean = false
    ) {
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val container = when {
            ghost && focused && !isPhone -> Color.White.copy(alpha = 0.14f)
            ghost && hovered && !isPhone -> Color.White.copy(alpha = 0.08f)
            ghost -> Color.Transparent
            !enabled -> controlSurface.copy(alpha = 0.55f)
            primary && isPhone -> Color.White
            primary -> accent.copy(alpha = if (focused || hovered) 0.38f else 0.24f)
            focused && !isPhone -> Color.White.copy(alpha = 0.20f)
            hovered && !isPhone -> Color.White.copy(alpha = 0.14f)
            else -> controlSurface
        }
        val border = when {
            focused && !isPhone -> BorderStroke(2.dp, Color.White)
            primary && !isPhone && enabled -> BorderStroke(1.dp, accent.copy(alpha = 0.7f))
            else -> null
        }
        val textColor = when {
            !enabled -> mutedText
            primary && isPhone -> Color(0xff090909)
            ghost -> mutedText
            else -> Color.White
        }
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            color = container,
            border = border,
            interactionSource = hover,
            modifier = modifier
                .heightIn(min = if (ghost) 40.dp else 46.dp)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(
                modifier = Modifier.padding(
                    PaddingValues(
                        horizontal = if (ghost) 10.dp else 16.dp,
                        vertical = if (ghost) 8.dp else 12.dp
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = text,
                    color = textColor,
                    fontSize = if (isTv) 16.sp else if (ghost) 13.sp else 15.sp,
                    fontWeight = if (primary) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    /** Validates email, conditional username, and password length rules matching `login.js`. */
    private fun validateCredentials(
        mode: Mode,
        email: String,
        username: String,
        password: String
    ): String? {
        if (!EMAIL_REGEX.matches(email)) {
            return label("login.errorInvalidEmail", "Please enter a valid email")
        }
        if (mode == Mode.Register && username.isBlank()) {
            return label("login.errorEmptyUsername", "Username is required")
        }
        val minPasswordLen = if (mode == Mode.Register) MIN_REGISTER_PASSWORD_LENGTH else 1
        if (password.length < minPasswordLen || password.length > MAX_PASSWORD_LENGTH) {
            return label("login.errorPasswordLength", "Enter a password of at least 8 characters.")
        }
        return null
    }

    /** Returns the progressive lockout duration in milliseconds for consecutive failed sign-in [attempts]. */
    private fun cooldownForAttempts(attempts: Int): Long = when {
        attempts >= 10 -> 30 * 60 * 1000L
        attempts >= 6 -> 5 * 60 * 1000L
        attempts >= 3 -> 30 * 1000L
        else -> 0L
    }

    /** Resolves [key] via [label] and replaces `{placeholder}` tokens with [arguments]. */
    private fun formatLabel(
        key: String,
        fallback: String,
        vararg arguments: Pair<String, String>
    ): String {
        var resolved = label(key, fallback)
        for ((name, value) in arguments) {
            resolved = resolved.replace("{$name}", value)
        }
        return resolved
    }

    /** Parses a `#RRGGBB` hex string into a Compose [Color], defaulting to IVIDS green. */
    private fun parseAccent(hex: String): Color =
        hex.trim().removePrefix("#").takeIf { it.length == 6 }
            ?.toIntOrNull(16)?.let { Color(it or 0xff000000.toInt()) } ?: Color(0xff46d369)

    companion object {
        private const val MAX_USERNAME_LENGTH = 40
        private const val MAX_PASSWORD_LENGTH = 128
        private const val MIN_REGISTER_PASSWORD_LENGTH = 8
        private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    }
}
