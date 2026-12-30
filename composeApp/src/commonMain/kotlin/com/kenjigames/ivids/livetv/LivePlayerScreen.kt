package com.kenjigames.ivids.livetv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.player.PlayerSession
import com.kenjigames.ivids.player.StreamOptions
import com.kenjigames.ivids.player.VideoEngine
import kotlinx.coroutines.delay

/** Reuses the actual engine settings while rendering the original live-only fullscreen overlay. */
internal class LivePlayerScreen(
    private val session: PlayerSession,
    private val engine: VideoEngine,
    private val channel: LiveChannel,
    private val hud: LiveHudController,
    private val mobile: Boolean,
    private val accent: Color = Color(0xff46d369),
    private val webFallback: (() -> Unit)? = null,
    private val i18n: I18nCatalog? = null
) {
    private val settings = FocusRequester()
    private val retry = FocusRequester()
    private val videoFocus = FocusRequester()
    private val options = StreamOptions(session, mobile, accent, ::back, live = true,
        dismissOutside = { session.dismissLiveOptions(); hud.reveal(false) }, webFallback = webFallback, i18n = i18n)

    /** Resolves a localized label from [i18n] with a clean English fallback. */
    private fun t(key: String, defaultText: String): String = i18n?.text(key, defaultText) ?: defaultText

    /** Dismisses an open player drawer or returns from fullscreen playback to the guide. */
    private fun back() { session.back(); hud.reveal() }

    /** Renders the fullscreen video surface, localized live HUD, media-key handlers, and error recovery actions. */
    @Composable
    fun Content(video: @Composable () -> Unit) {
        val focus = LocalFocusManager.current
        val menu = session.menu
        val error = session.error
        val loading = session.loading
        Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (event.key == Key.Escape || event.key == Key.Back) { back(); return@onPreviewKeyEvent true }
            if (menu == null && handleMediaKey(event.key)) return@onPreviewKeyEvent true
            if (menu != null && event.key == Key.DirectionLeft) { back(); return@onPreviewKeyEvent true }
            if (!hud.visible && menu == null) { hud.reveal(); return@onPreviewKeyEvent true }
            hud.reveal()
            val direction = when (event.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                Key.DirectionLeft -> FocusDirection.Left
                Key.DirectionRight -> FocusDirection.Right
                else -> return@onPreviewKeyEvent false
            }
            session.noteInteraction()
            if (menu == null || direction == FocusDirection.Up || direction == FocusDirection.Down) focus.moveFocus(direction)
            true
        }) {
            video()
            if (menu != null) options.Content()
            else {
                // Pointer motion reveals controls without requesting focus; a tap toggles them.
                Box(Modifier.fillMaxSize().focusRequester(videoFocus).focusable()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) if (awaitPointerEvent().type == PointerEventType.Move) hud.reveal(false)
                        }
                    }.pointerInput(Unit) { detectTapGestures { session.noteInteraction(); if (hud.visible) hud.hide() else hud.reveal(false) } })
                if (loading != null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = accent)
                AnimatedVisibility(
                    visible = hud.visible || error != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = .55f), .5f to Color.Transparent,
                            .72f to Color.Black.copy(alpha = .25f), 1f to Color.Black.copy(alpha = .84f))))
                        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = if (mobile) 14.dp else 20.dp, vertical = if (mobile) 12.dp else 20.dp),
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Action(Icons.AutoMirrored.Filled.ArrowBack, t("details.back", "Back"), click = ::back)
                            Action(Icons.Filled.Settings, t("livetv.streamOptions", "Stream Options"), Modifier.focusRequester(settings)) {
                                session.openOptions()
                            }
                        }
                        Row(
                            Modifier.align(Alignment.BottomStart).fillMaxWidth(if (mobile) 0.88f else 0.72f)
                                .padding(horizontal = if (mobile) 16.dp else 24.dp, vertical = if (mobile) 18.dp else 24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(if (mobile) 40.dp else 42.dp)
                                .background(Color.White.copy(alpha = .08f), RoundedCornerShape(8.dp))
                                .border(1.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(8.dp))
                                .padding(5.dp), contentAlignment = Alignment.Center) {
                                if (channel.logo.isBlank()) Icon(Icons.Outlined.LiveTv, null, tint = Color.White)
                                else AsyncImage(channel.logo, null, Modifier.fillMaxSize())
                            }
                            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(channel.name, color = Color.White, fontWeight = FontWeight.ExtraBold,
                                    fontSize = if (mobile) 17.sp else 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                hud.program?.let { program ->
                                    val range = hud.formattedTimeRange(program)
                                    val summary = if (range.isNotEmpty()) "${t("livetv.playingNow", "Playing Now")}: ${program.title} ($range)"
                                    else program.title
                                    Text(summary, color = Color.White.copy(alpha = .86f),
                                        fontSize = if (mobile) 12.sp else 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                hud.upcomingPrograms.firstOrNull()?.let { next ->
                                    val range = hud.formattedTimeRange(next)
                                    val summary = if (range.isNotEmpty()) "${t("livetv.upcoming", "Upcoming Programs")}: ${next.title} ($range)"
                                    else "${t("livetv.upcoming", "Upcoming Programs")}: ${next.title}"
                                    Text(summary, color = Color.White.copy(alpha = .66f),
                                        fontSize = if (mobile) 11.sp else 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (error != null) Column(
                    Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(t("livetv.streamOffline", "Channel offline"), color = Color.White, fontSize = if (mobile) 17.sp else 20.sp)
                    val retryInteractions = remember { MutableInteractionSource() }
                    val retryHovered by retryInteractions.collectIsHoveredAsState()
                    var retryFocused by remember { mutableStateOf(false) }
                    val retryColor by animateColorAsState(
                        if (retryFocused || retryHovered) accent else accent.copy(alpha = 0.85f)
                    )
                    val retryBorder by animateColorAsState(if (retryFocused && !mobile) Color.White else Color.Transparent)
                    Button(
                        onClick = { session.retry(); hud.reveal() },
                        interactionSource = retryInteractions,
                        colors = ButtonDefaults.buttonColors(containerColor = retryColor, contentColor = Color.Black),
                        border = if (!mobile) BorderStroke(2.dp, retryBorder) else null,
                        modifier = Modifier.focusRequester(retry)
                            .onFocusChanged { retryFocused = it.isFocused }
                            .hoverable(retryInteractions)
                            .heightIn(min = if (mobile) 48.dp else 40.dp)
                    ) {
                        Text(t("livetv.retry", "Retry"), fontWeight = FontWeight.SemiBold)
                    }
                    webFallback?.let { onWebFallback ->
                        val fallbackInteractions = remember { MutableInteractionSource() }
                        val fallbackHovered by fallbackInteractions.collectIsHoveredAsState()
                        var fallbackFocused by remember { mutableStateOf(false) }
                        val fallbackColor by animateColorAsState(
                            if (fallbackFocused || fallbackHovered) Color.White.copy(alpha = 0.14f) else Color.Transparent
                        )
                        val fallbackBorder by animateColorAsState(if (fallbackFocused && !mobile) Color.White else Color.Transparent)
                        TextButton(
                            onClick = onWebFallback,
                            interactionSource = fallbackInteractions,
                            colors = ButtonDefaults.textButtonColors(containerColor = fallbackColor, contentColor = Color.White),
                            border = if (!mobile) BorderStroke(2.dp, fallbackBorder) else null,
                            modifier = Modifier.onFocusChanged { fallbackFocused = it.isFocused }
                                .hoverable(fallbackInteractions)
                                .heightIn(min = 44.dp)
                        ) {
                            Text(t("livetv.useWebPlayer", "Use web player"))
                        }
                    }
                }
            }
        }
        LaunchedEffect(hud.visible, hud.focusRequested, menu, error) {
            if (!mobile && menu == null) {
                if (error != null) retry.requestFocus()
                else if (hud.visible && hud.focusRequested) settings.requestFocus()
                else if (!hud.visible) videoFocus.requestFocus()
            }
        }
        LaunchedEffect(hud.interaction, hud.visible, menu, error) {
            if (hud.visible && menu == null && error == null) { delay(4000); hud.hide() }
        }
    }

    /** Handles hardware and keyboard media transport keys (`MediaPlay`, `MediaPause`, `MediaPlayPause`, `MediaStop`). */
    private fun handleMediaKey(key: Key): Boolean = when (key) {
        Key.MediaPlayPause -> {
            session.noteInteraction()
            if (engine.isPlaying) engine.pause() else engine.resume()
            hud.reveal()
            true
        }
        Key.MediaPlay -> {
            session.noteInteraction()
            if (!engine.isPlaying) engine.resume()
            hud.reveal()
            true
        }
        Key.MediaPause -> {
            session.noteInteraction()
            if (engine.isPlaying) engine.pause()
            hud.reveal()
            true
        }
        Key.MediaStop -> {
            session.noteInteraction()
            engine.stop()
            back()
            true
        }
        else -> false
    }

    /** Renders a borderless touch icon on mobile or a circular top-bar HUD action with hover/D-pad focus states on TV/Desktop. */
    @Composable
    private fun Action(icon: ImageVector, label: String, modifier: Modifier = Modifier, click: () -> Unit) {
        val interactions = remember { MutableInteractionSource() }
        val hovered by interactions.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val containerColor by animateColorAsState(
            when {
                mobile -> Color.Transparent
                focused || hovered -> Color.Black.copy(alpha = .78f)
                else -> Color.Black.copy(alpha = .55f)
            }
        )
        val borderColor by animateColorAsState(
            when {
                mobile -> Color.Transparent
                focused -> Color.White
                hovered -> Color.White.copy(alpha = .65f)
                else -> Color.White.copy(alpha = .3f)
            }
        )
        val border = if (mobile) null else BorderStroke(if (focused) 2.dp else 1.dp, borderColor)
        Surface(
            onClick = { hud.reveal(); click() },
            interactionSource = interactions,
            color = containerColor,
            shape = CircleShape,
            border = border,
            modifier = modifier.size(44.dp).onFocusChanged { focused = it.isFocused }.hoverable(interactions)
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, label, tint = Color.White) }
        }
    }
}

/** Renders a transient top-right channel name badge while zapping in fullscreen mode. */
@Composable
internal fun LiveZapBadge(name: String, accent: Color, modifier: Modifier) {
    Row(modifier.padding(top = 20.dp, end = 24.dp).widthIn(min = 160.dp)
        .background(Color(0xff0a0a0a).copy(alpha = .88f), RoundedCornerShape(8.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(32.dp).background(accent))
        Text(name, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = Color.White,
            fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
    }
}
