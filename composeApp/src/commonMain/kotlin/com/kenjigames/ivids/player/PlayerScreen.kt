package com.kenjigames.ivids.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.resources.Res
import com.kenjigames.ivids.resources.outfit
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.Font

/** Renders the shared Compose playback shell, HUD controls, subtitle overlay, and Stream Options modal. */
class PlayerScreen(
    private val session: PlayerSession,
    private val engine: VideoEngine,
    private val mobile: Boolean,
    private val accent: Color = Color(0xff46d369),
    private val i18n: I18nCatalog? = null
) {
    private val options = StreamOptions(session, mobile, accent, ::back, i18n = i18n)
    private var hud by mutableStateOf(true)
    private var interaction by mutableStateOf(0)
    private val backBtnFocus = FocusRequester()
    private val settings = FocusRequester()
    private val play = FocusRequester()
    private val videoFocus = FocusRequester()
    private var restoreSettings = false

    /** Steps back inside [PlayerSession] and reveals the HUD. */
    fun back() {
        if (session.menu == PlayerSession.Menu.Options) restoreSettings = true
        session.back()
        showControls()
    }

    /** Reveals the HUD overlay and resets its auto-hide counter. */
    private fun showControls() {
        hud = true
        interaction++
    }

    /** Composes the video slot, subtitle overlay, loading/error status, HUD controls, and options drawer. */
    @Composable
    fun Content(video: @Composable () -> Unit) {
        val font = FontFamily(Font(Res.font.outfit))
        val focus = LocalFocusManager.current
        var subtitlePositionMs by remember { mutableLongStateOf(0L) }
        val hasSubtitles = session.activeSubtitleCues.isNotEmpty() &&
            (session.mode == PlaybackMode.Native || session.mode == PlaybackMode.Live)
        LaunchedEffect(engine, hasSubtitles) {
            while (hasSubtitles) {
                subtitlePositionMs = engine.positionMs()
                delay(150)
            }
        }

        MaterialTheme(
            colorScheme = darkColorScheme(primary = accent),
            typography = Typography().let { it.copy(bodyLarge = it.bodyLarge.copy(fontFamily = font)) }
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val hidden = !hud
                showControls()
                if (hidden && event.key != Key.Escape && event.key != Key.Back) {
                    return@onPreviewKeyEvent true
                }
                val direction = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    Key.DirectionLeft -> FocusDirection.Left
                    Key.DirectionRight -> FocusDirection.Right
                    Key.Spacebar, Key.MediaPlayPause -> {
                        if (session.menu == null && session.mode != PlaybackMode.Embed && session.mode != PlaybackMode.Trailer) {
                            togglePlayback()
                        }
                        return@onPreviewKeyEvent true
                    }
                    Key.Escape, Key.Back -> {
                        back()
                        return@onPreviewKeyEvent true
                    }
                    else -> return@onPreviewKeyEvent false
                }
                if (session.menu == null || direction == FocusDirection.Up || direction == FocusDirection.Down) {
                    focus.moveFocus(direction)
                }
                true
            }) {
                video()
                val controlsVisible = hud || session.mode == PlaybackMode.Embed || session.mode == PlaybackMode.Trailer
                if (session.menu == null) {
                    val loading = session.loading
                    val error = session.error
                    if (loading != null || error != null) {
                        Column(
                            Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (loading != null) CircularProgressIndicator(color = accent)
                            Text(
                                error ?: loading.orEmpty(),
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(12.dp)
                            )
                            if (error != null) {
                                val retryInteraction = remember { MutableInteractionSource() }
                                val retryHovered by retryInteraction.collectIsHoveredAsState()
                                var retryFocused by remember { mutableStateOf(false) }
                                val retryBorder by animateColorAsState(
                                    if (!mobile && (retryFocused || retryHovered)) Color.White else Color.Transparent,
                                    animationSpec = tween(150)
                                )
                                Button(
                                    onClick = session::retry,
                                    border = if (retryBorder.alpha > 0f) BorderStroke(2.dp, retryBorder) else null,
                                    modifier = Modifier
                                        .hoverable(retryInteraction)
                                        .onFocusChanged { retryFocused = it.isFocused }
                                ) {
                                    Text(text("error.retry", "Retry"))
                                }
                            }
                        }
                    }
                    if (!controlsVisible) {
                        Box(
                            Modifier.fillMaxSize().focusRequester(videoFocus).focusable()
                                .onGloballyPositioned { if (!mobile) videoFocus.requestFocus() }
                                .clickable { showControls() }
                        )
                    }
                }
                AnimatedVisibility(
                    visible = session.menu == null && controlsVisible,
                    enter = fadeIn(animationSpec = tween(200)),
                    exit = fadeOut(animationSpec = tween(200))
                ) {
                    Controls()
                }
                if (hasSubtitles && session.menu == null) {
                    SubtitleOverlayView(
                        cues = session.activeSubtitleCues,
                        positionMs = subtitlePositionMs,
                        mobile = mobile,
                        hudVisible = controlsVisible && session.mode == PlaybackMode.Native
                    ).Content()
                }
                val displayedMenu = remember { mutableStateOf(session.menu) }
                if (session.menu != null) displayedMenu.value = session.menu
                AnimatedVisibility(
                    visible = session.menu != null,
                    enter = fadeIn(animationSpec = tween(180)),
                    exit = fadeOut(animationSpec = tween(180))
                ) {
                    options.Content(displayedMenu.value)
                }
            }
        }
        LaunchedEffect(interaction, session.menu, session.loading, session.error, session.mode) {
            if (session.menu == null && session.loading == null && session.error == null &&
                session.mode != PlaybackMode.Embed && session.mode != PlaybackMode.Trailer
            ) {
                delay(5000)
                if (engine.isPlaying) hud = false
            }
        }
    }

    /** Attaches [requester] and assigns initial D-pad focus according to [PlayerSession.mode]. */
    private fun initialFocusModifier(
        requester: FocusRequester,
        pending: Boolean,
        onFocused: () -> Unit
    ): Modifier = Modifier.focusRequester(requester)
        .onGloballyPositioned {
            val targetMatches = when (session.mode) {
                PlaybackMode.Trailer -> requester === backBtnFocus
                PlaybackMode.Embed -> requester === settings
                else -> (requester === settings) == restoreSettings
            }
            if (pending && targetMatches && requester.requestFocus()) {
                onFocused()
            }
        }

    /** Composes the top bar and optional native transport bar based on [PlayerSession.mode]. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Controls() {
        val embedOrTrailer = session.mode == PlaybackMode.Embed || session.mode == PlaybackMode.Trailer
        val showSettings = session.mode != PlaybackMode.Trailer
        var focusPending by remember { mutableStateOf(!mobile) }
        val markFocused = {
            focusPending = false
            restoreSettings = false
        }

        var position by remember { mutableLongStateOf(0L) }
        var duration by remember { mutableLongStateOf(0L) }
        var playing by remember { mutableStateOf(false) }
        if (!embedOrTrailer) {
            LaunchedEffect(engine) {
                while (true) {
                    position = engine.positionMs()
                    duration = engine.durationMs()
                    playing = engine.isPlaying
                    delay(250)
                }
            }
        }

        val controlsModifier = if (embedOrTrailer) {
            Modifier.fillMaxWidth().background(
                Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.65f), 1f to Color.Transparent)
            )
        } else {
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures {
                        if (engine.isPlaying) hud = false
                    }
                }
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.35f to Color.Transparent,
                        0.72f to Color.Black.copy(alpha = 0.25f),
                        1f to Color.Black.copy(alpha = 0.84f)
                    )
                )
        }
        BoxWithConstraints(controlsModifier.safeDrawingPadding()) {
            val margin = if (mobile) 14.dp else maxWidth * 0.03f
            Column(
                Modifier.let { if (embedOrTrailer) it.fillMaxWidth() else it.fillMaxSize() }
                    .padding(horizontal = margin, vertical = if (mobile) 12.dp else 20.dp),
                verticalArrangement = if (embedOrTrailer) Arrangement.Top else Arrangement.SpaceBetween
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Action(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        label = text("details.back", "Back"),
                        modifier = initialFocusModifier(backBtnFocus, focusPending, markFocused),
                        onClick = ::back
                    )
                    Text(
                        session.title,
                        Modifier.weight(1f).padding(horizontal = 12.dp),
                        textAlign = TextAlign.Center,
                        fontSize = if (mobile) 16.sp else 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (showSettings) {
                        Action(
                            icon = Icons.Filled.Settings,
                            label = text("livetv.streamOptions", "Stream Options"),
                            modifier = initialFocusModifier(settings, focusPending, markFocused),
                            onClick = session::openOptions
                        )
                    } else {
                        Spacer(Modifier.size(if (mobile) 44.dp else 40.dp))
                    }
                }
                if (!embedOrTrailer) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            var focused by remember { mutableStateOf(false) }
                            Slider(
                                value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                                onValueChange = { showControls(); engine.seekTo((duration * it).toLong()) },
                                enabled = duration > 0,
                                modifier = Modifier.weight(1f).height(32.dp)
                                    .onFocusChanged { focused = it.isFocused },
                                thumb = {
                                    Box(
                                        Modifier.size(if (focused) 15.dp else 10.dp)
                                            .background(if (focused) Color.White else accent, CircleShape)
                                    )
                                },
                                track = { state ->
                                    val shape = RoundedCornerShape(50)
                                    Box(
                                        Modifier.fillMaxWidth().height(if (focused) 9.dp else 7.dp)
                                            .background(Color.White.copy(alpha = 0.24f), shape)
                                            .then(if (focused) Modifier.border(2.dp, Color.White, shape) else Modifier)
                                    ) {
                                        Box(
                                            Modifier.fillMaxHeight().fillMaxWidth(state.value)
                                                .background(accent, shape)
                                        )
                                    }
                                },
                                colors = SliderDefaults.colors(
                                    activeTrackColor = accent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.24f),
                                    thumbColor = Color.White
                                )
                            )
                            Text(
                                "${time(position)} / ${time(duration)}",
                                color = Color.White,
                                fontSize = if (mobile) 12.sp else 15.sp
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(
                                if (mobile) 4.dp else 14.dp, Alignment.CenterHorizontally
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Skip(Icons.Filled.Replay30, -30)
                            Skip(Icons.Filled.Replay10, -10)
                            Action(
                                icon = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                label = if (playing) text("player.pause", "Pause") else text("player.play", "Play"),
                                modifier = initialFocusModifier(play, focusPending, markFocused),
                                primary = true
                            ) {
                                togglePlayback()
                            }
                            Skip(Icons.Filled.Forward10, 10)
                            Skip(Icons.Filled.Forward30, 30)
                        }
                    }
                }
            }
        }
    }

    /** Toggles play and pause state on the active native [VideoEngine]. */
    private fun togglePlayback() {
        if (engine.isPlaying) engine.pause() else engine.resume()
    }

    /** Renders a circular skip button adjusting playback by signed [seconds]. */
    @Composable
    private fun Skip(icon: ImageVector, seconds: Int) {
        Action(
            icon = icon,
            label = if (seconds < 0) "-${-seconds}s" else "+${seconds}s",
            skip = true
        ) {
            engine.seekTo((engine.positionMs() + seconds * 1000L).coerceAtLeast(0L))
        }
    }

    /** Renders a circular HUD control button with animated hover and D-pad focus highlight on TV and Desktop. */
    @Composable
    private fun Action(
        icon: ImageVector,
        label: String,
        modifier: Modifier = Modifier,
        primary: Boolean = false,
        skip: Boolean = false,
        onClick: () -> Unit
    ) {
        var focused by remember { mutableStateOf(false) }
        val interactionSource = remember { MutableInteractionSource() }
        val hovered by interactionSource.collectIsHoveredAsState()
        val highlighted = (focused || hovered) && !mobile
        val size = when {
            mobile -> 44.dp
            primary -> 54.dp
            skip -> 48.dp
            else -> 40.dp
        }
        val targetFill = when {
            mobile -> Color.Transparent
            primary && highlighted -> accent.copy(alpha = 0.40f)
            primary -> accent.copy(alpha = 0.25f)
            highlighted -> Color.White.copy(alpha = 0.16f)
            else -> Color.Black.copy(alpha = 0.55f)
        }
        val fill by animateColorAsState(targetFill, animationSpec = tween(150))
        val targetBorder = when {
            highlighted -> Color.White
            mobile -> Color.Transparent
            primary -> accent.copy(alpha = 0.5f)
            else -> Color.White.copy(alpha = 0.22f)
        }
        val borderColor by animateColorAsState(targetBorder, animationSpec = tween(150))
        val border = if (!mobile && borderColor.alpha > 0f) {
            BorderStroke(if (highlighted || primary) 2.dp else 1.dp, borderColor)
        } else {
            null
        }
        Surface(
            onClick = { showControls(); onClick() },
            shape = CircleShape,
            color = fill,
            border = border,
            modifier = modifier
                .size(size)
                .hoverable(interactionSource)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, label, Modifier.size(if (skip) 24.dp else 22.dp), tint = Color.White)
            }
        }
    }

    /** Formats a millisecond timestamp as `MM:SS` or `HH:MM:SS`. */
    private fun time(ms: Long): String {
        val seconds = ms / 1000
        val parts = listOf(seconds / 3600, seconds / 60 % 60, seconds % 60)
        return parts.drop(if (seconds < 3600) 1 else 0).joinToString(":") { it.toString().padStart(2, '0') }
    }

    /** Resolves a localized label for [key] with [fallback]. */
    private fun text(key: String, fallback: String): String = i18n?.text(key, fallback) ?: fallback
}
