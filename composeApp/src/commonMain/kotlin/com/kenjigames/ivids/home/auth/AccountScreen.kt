package com.kenjigames.ivids.home.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kenjigames.ivids.data.CloudAccountSession
import com.kenjigames.ivids.data.CloudAuthResult
import com.kenjigames.ivids.data.CloudAuthService
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.home.HomeLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Multi-platform Account management screen displaying Guest or signed-in cloud profile status,
 * live email verification lookup, 60-second resend cooldown, and Sign In / Create Account / Sign Out actions.
 */
class AccountScreen(
    private val authService: CloudAuthService,
    private val layout: HomeLayout,
    private val label: (String, String) -> String = { _, fallback -> fallback },
    private val accentColorHex: String = CloudAccountSession.DEFAULT_ACCENT_COLOR,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onSignIn: () -> Unit = {},
    private val onCreateAccount: () -> Unit = {},
    private val onSignedOut: () -> Unit = {}
) {
    /** Visual button category controlling surface fill and border rules across Phone and Desktop/TV. */
    private enum class ButtonStyle {
        Primary,
        Secondary,
        Danger
    }

    /** Convenience constructor resolving localization keys directly from an [I18nCatalog]. */
    constructor(
        authService: CloudAuthService,
        layout: HomeLayout,
        i18n: I18nCatalog,
        accentColorHex: String = CloudAccountSession.DEFAULT_ACCENT_COLOR,
        clock: () -> Long = { System.currentTimeMillis() },
        onSignIn: () -> Unit = {},
        onCreateAccount: () -> Unit = {},
        onSignedOut: () -> Unit = {}
    ) : this(
        authService = authService,
        layout = layout,
        label = { key, fallback -> i18n.text(key, fallback) },
        accentColorHex = accentColorHex,
        clock = clock,
        onSignIn = onSignIn,
        onCreateAccount = onCreateAccount,
        onSignedOut = onSignedOut
    )

    private val isPhone: Boolean get() = layout == HomeLayout.Phone
    private val isTv: Boolean get() = layout == HomeLayout.Television
    private val background: Color get() = if (isPhone) Color(0xff090909) else Color(0xff101010)
    private val cardSurface: Color get() = Color(0xff161616)
    private val controlSurface: Color get() = Color(0xff222222)
    private val dangerColor: Color get() = Color(0xffb92b23)
    private val mutedText: Color get() = Color(0xffa3a3a3)
    private val dividerColor: Color get() = Color.White.copy(alpha = 0.09f)
    private val accent: Color get() = parseColor(accentColorHex, DEFAULT_ACCENT)

    private var manualRefreshTick by mutableIntStateOf(0)

    /** Triggers a fresh email verification status lookup when a cloud session is active. */
    fun refreshVerification() {
        manualRefreshTick++
    }

    /** Renders the responsive Account screen for Phone touch lists or Desktop/TV elevated profile panels. */
    @Composable
    fun Content() {
        val session by authService.sessionFlow.collectAsState()
        val scope = rememberCoroutineScope()
        var emailDisplay by remember(session?.pushId) { mutableStateOf(session?.email.orEmpty()) }
        var verified by remember(session?.pushId) { mutableStateOf(false) }
        var verificationStatus by remember(session?.pushId) { mutableStateOf<String?>(null) }
        var verificationError by remember(session?.pushId) { mutableStateOf(false) }
        var isActionPending by remember(session?.pushId) { mutableStateOf(false) }
        var cooldownUntilEpochMs by remember(session?.pushId) {
            val initialRemaining = authService.verificationCooldownRemainingMs(session?.pushId)
            mutableLongStateOf(if (initialRemaining > 0L) clock() + initialRemaining else 0L)
        }
        var cooldownRemainingMs by remember(session?.pushId) {
            mutableLongStateOf(authService.verificationCooldownRemainingMs(session?.pushId))
        }

        /** Maps a [CloudAuthResult] verification payload into localized UI state fields. */
        fun applyVerificationResult(result: CloudAuthResult, fallbackEmail: String) {
            when (result) {
                is CloudAuthResult.VerificationStatus -> {
                    verified = result.verified
                    emailDisplay = result.email.ifBlank { fallbackEmail }
                    verificationError = false
                    val remaining = result.cooldownRemainingMs.coerceAtLeast(0L)
                    cooldownRemainingMs = remaining
                    cooldownUntilEpochMs = if (remaining > 0L) clock() + remaining else 0L
                    verificationStatus = when {
                        verified -> label("account.emailVerified", "Email verified")
                        remaining > 0L -> formatLabel(
                            "account.verificationRequested",
                            "Verification email requested for {email}. Check your inbox and spam.",
                            "email" to emailDisplay
                        )
                        else -> label("account.emailUnverified", "Email not verified")
                    }
                }
                is CloudAuthResult.Failure -> {
                    if (result.reason == CloudAuthResult.FailureReason.NoSession) {
                        verificationStatus = null
                    } else {
                        verificationError = true
                        verificationStatus = label(
                            "login.errorNetwork",
                            "Could not reach the server. Check your connection."
                        )
                    }
                }
                else -> Unit
            }
        }

        LaunchedEffect(session?.pushId, manualRefreshTick) {
            val active = session ?: return@LaunchedEffect
            isActionPending = true
            try {
                val result = authService.lookupVerification()
                applyVerificationResult(result, active.email)
            } finally {
                isActionPending = false
            }
        }

        LaunchedEffect(cooldownUntilEpochMs) {
            if (cooldownUntilEpochMs <= 0L) {
                cooldownRemainingMs = 0L
                return@LaunchedEffect
            }
            while (true) {
                val remaining = (cooldownUntilEpochMs - clock()).coerceAtLeast(0L)
                cooldownRemainingMs = remaining
                if (remaining == 0L) break
                delay(1_000L)
            }
        }

        /** Requests a new verification email unless already pending or cooling down. */
        fun handleResendVerification() {
            val active = session ?: return
            if (isActionPending || cooldownRemainingMs > 0L) return
            isActionPending = true
            scope.launch {
                try {
                    val result = authService.resendVerificationEmail()
                    applyVerificationResult(result, active.email)
                } finally {
                    isActionPending = false
                }
            }
        }

        /** Clears the active cloud session and invokes [onSignedOut]. */
        fun handleSignOut() {
            authService.signOut()
            onSignedOut()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(background)
                .verticalScroll(rememberScrollState())
        ) {
            if (isPhone) {
                PhoneLayout(
                    session = session,
                    emailDisplay = emailDisplay,
                    verified = verified,
                    verificationStatus = verificationStatus,
                    verificationError = verificationError,
                    resendEnabled = !isActionPending && cooldownRemainingMs == 0L,
                    onResendVerification = ::handleResendVerification,
                    onSignOut = ::handleSignOut
                )
            } else {
                DesktopTvLayout(
                    session = session,
                    emailDisplay = emailDisplay,
                    verified = verified,
                    verificationStatus = verificationStatus,
                    verificationError = verificationError,
                    resendEnabled = !isActionPending && cooldownRemainingMs == 0L,
                    onResendVerification = ::handleResendVerification,
                    onSignOut = ::handleSignOut
                )
            }
        }
    }

    /** Renders the edge-to-edge YouTube-style Phone account strip with compact circle avatar and pill actions. */
    @Composable
    private fun PhoneLayout(
        session: CloudAccountSession?,
        emailDisplay: String,
        verified: Boolean,
        verificationStatus: String?,
        verificationError: Boolean,
        resendEnabled: Boolean,
        onResendVerification: () -> Unit,
        onSignOut: () -> Unit
    ) {
        Column(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AvatarCircle(session = session, size = 48.dp, fontSizeSp = 19)
                    ProfileMetadata(
                        session = session,
                        emailDisplay = emailDisplay,
                        verified = verified,
                        verificationStatus = verificationStatus,
                        verificationError = verificationError,
                        modifier = Modifier.weight(1f)
                    )
                }
                ProfileActions(
                    signedIn = session != null,
                    verified = verified,
                    resendEnabled = resendEnabled,
                    onResendVerification = onResendVerification,
                    onSignOut = onSignOut
                )
            }
            HorizontalDivider(color = dividerColor)
        }
    }

    /** Renders the Desktop/TV Account page with framed header, `#161616` section card, and D-pad focusable buttons. */
    @Composable
    private fun DesktopTvLayout(
        session: CloudAccountSession?,
        emailDisplay: String,
        verified: Boolean,
        verificationStatus: String?,
        verificationError: Boolean,
        resendEnabled: Boolean,
        onResendVerification: () -> Unit,
        onSignOut: () -> Unit
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 24.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier.widthIn(max = 1060.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = label("account.title", "Account"),
                        color = Color.White,
                        fontSize = if (isTv) 30.sp else 26.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("account_page_title")
                    )
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cardSurface,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        val sectionTitle = if (session != null) {
                            label("account.currentProfile", "Current Account")
                        } else {
                            label("account.anonymousMode", "Guest Mode")
                        }
                        Text(
                            text = sectionTitle.uppercase(),
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = if (isTv) 15.sp else 13.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.testTag("account_section_title")
                        )
                        HorizontalDivider(color = Color.White.copy(alpha = 0.07f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(28.dp)
                        ) {
                            AvatarCircle(session = session, size = 108.dp, fontSizeSp = 44)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ProfileMetadata(
                                    session = session,
                                    emailDisplay = emailDisplay,
                                    verified = verified,
                                    verificationStatus = verificationStatus,
                                    verificationError = verificationError
                                )
                                ProfileActions(
                                    signedIn = session != null,
                                    verified = verified,
                                    resendEnabled = resendEnabled,
                                    onResendVerification = onResendVerification,
                                    onSignOut = onSignOut
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** Renders the circular user avatar initial badge colored by the active account accent or guest gray. */
    @Composable
    private fun AvatarCircle(
        session: CloudAccountSession?,
        size: Dp,
        fontSizeSp: Int
    ) {
        val fill = if (session != null) {
            parseColor(session.accentColor, DEFAULT_SIGNED_IN_AVATAR)
        } else {
            Color(0xff2a2a2a)
        }
        Surface(
            shape = CircleShape,
            color = fill,
            border = BorderStroke(
                width = if (isPhone) 1.dp else 3.dp,
                color = Color.White.copy(alpha = if (isPhone) 0.22f else 0.25f)
            ),
            modifier = Modifier.size(size).testTag("account_avatar")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = session?.avatarInitial() ?: "?",
                    color = Color.White,
                    fontSize = fontSizeSp.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }

    /** Renders the account display name, LTR-forced email address, and live email verification status text. */
    @Composable
    private fun ProfileMetadata(
        session: CloudAccountSession?,
        emailDisplay: String,
        verified: Boolean,
        verificationStatus: String?,
        verificationError: Boolean,
        modifier: Modifier = Modifier
    ) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = session?.username ?: label("account.notLoggedIn", "Not Signed In"),
                color = Color.White,
                fontSize = when {
                    isPhone -> 17.sp
                    isTv -> 28.sp
                    else -> 24.sp
                },
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("account_name")
            )
            if (session != null && emailDisplay.isNotBlank()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = emailDisplay,
                        color = mutedText,
                        fontSize = if (isPhone) 13.sp else 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("account_email")
                    )
                }
            }
            if (session != null && !verificationStatus.isNullOrBlank()) {
                val statusColor = when {
                    verificationError -> Color(0xffffb4ab)
                    verified -> Color(0xff7ce89a)
                    else -> mutedText
                }
                Text(
                    text = verificationStatus,
                    color = statusColor,
                    fontSize = if (isPhone) 13.sp else 14.sp,
                    modifier = Modifier.testTag("account_email_status")
                )
            }
        }
    }

    /** Renders Sign In / Create Account for Guests or Resend Verification / Sign Out for signed-in users. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun ProfileActions(
        signedIn: Boolean,
        verified: Boolean,
        resendEnabled: Boolean,
        onResendVerification: () -> Unit,
        onSignOut: () -> Unit
    ) {
        val buttonShape = if (isPhone) RoundedCornerShape(22.dp) else RoundedCornerShape(10.dp)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!signedIn) {
                AccountButton(
                    text = label("account.signIn", "Sign In"),
                    style = ButtonStyle.Primary,
                    shape = buttonShape,
                    onClick = onSignIn,
                    modifier = Modifier.testTag("account_sign_in")
                )
                AccountButton(
                    text = label("account.createAccount", "Create Account"),
                    style = ButtonStyle.Secondary,
                    shape = buttonShape,
                    onClick = onCreateAccount,
                    modifier = Modifier.testTag("account_create_account")
                )
            } else {
                if (!verified) {
                    AccountButton(
                        text = label("account.resendVerification", "Resend verification email"),
                        style = ButtonStyle.Secondary,
                        shape = buttonShape,
                        enabled = resendEnabled,
                        onClick = onResendVerification,
                        modifier = Modifier.testTag("account_resend_verification")
                    )
                }
                AccountButton(
                    text = label("account.signOut", "Sign Out"),
                    style = ButtonStyle.Danger,
                    shape = buttonShape,
                    onClick = onSignOut,
                    modifier = Modifier.testTag("account_sign_out")
                )
            }
        }
    }

    /** Renders an interactive Account action button with Phone pill styling or Desktop/TV `2.dp` white focus ring. */
    @Composable
    private fun AccountButton(
        text: String,
        style: ButtonStyle,
        shape: Shape,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true
    ) {
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val container = when {
            !enabled -> controlSurface.copy(alpha = 0.45f)
            style == ButtonStyle.Danger -> dangerColor.copy(alpha = if ((focused || hovered) && !isPhone) 1f else 0.9f)
            style == ButtonStyle.Primary && isPhone -> Color.White
            style == ButtonStyle.Primary -> accent.copy(alpha = if (focused || hovered) 0.38f else 0.24f)
            focused && !isPhone -> Color.White.copy(alpha = 0.20f)
            hovered && !isPhone -> Color.White.copy(alpha = 0.14f)
            else -> controlSurface
        }
        val border = when {
            focused && !isPhone -> BorderStroke(2.dp, Color.White)
            style == ButtonStyle.Primary && !isPhone && enabled -> BorderStroke(1.dp, accent.copy(alpha = 0.7f))
            else -> null
        }
        val textColor = when {
            !enabled -> mutedText
            style == ButtonStyle.Primary && isPhone -> Color(0xff090909)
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
                .heightIn(min = if (isPhone) 40.dp else 44.dp)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(
                modifier = Modifier.padding(
                    PaddingValues(
                        horizontal = if (isPhone) 16.dp else 18.dp,
                        vertical = 10.dp
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = text,
                    color = textColor,
                    fontSize = if (isTv) 16.sp else 14.sp,
                    fontWeight = if (style == ButtonStyle.Primary) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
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

    /** Parses a `#RRGGBB` hex string into a Compose [Color], returning [fallback] if malformed. */
    private fun parseColor(hex: String, fallback: Color): Color =
        hex.trim().removePrefix("#").takeIf { it.length == 6 }
            ?.toIntOrNull(16)?.let { Color(it or 0xff000000.toInt()) } ?: fallback

    companion object {
        private val DEFAULT_ACCENT = Color(0xff46d369)
        private val DEFAULT_SIGNED_IN_AVATAR = Color(0xffe50914)
    }
}
