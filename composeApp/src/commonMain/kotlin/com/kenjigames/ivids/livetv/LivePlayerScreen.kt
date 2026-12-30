package com.kenjigames.ivids.livetv

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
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
import com.kenjigames.ivids.player.PlayerSession
import com.kenjigames.ivids.player.StreamOptions
import com.kenjigames.ivids.player.VideoEngine
import kotlinx.coroutines.delay

/** Reuses the actual engine settings while rendering the original live-only overlay. */
internal class LivePlayerScreen(
    private val session: PlayerSession,
    private val engine: VideoEngine,
    private val channel: LiveChannel,
    private val hud: LiveHudController,
    private val mobile: Boolean,
    private val accent: Color = Color(0xff46d369),
    private val webFallback: (() -> Unit)? = null
) {
    private val settings = FocusRequester()
    private val retry = FocusRequester()
    private val videoFocus = FocusRequester()
    private val options = StreamOptions(session, mobile, accent, ::back, live = true,
        dismissOutside = { session.dismissLiveOptions(); hud.reveal(false) }, webFallback = webFallback)

    private fun back() { session.back(); hud.reveal() }

    @Composable
    fun Content(video: @Composable () -> Unit) {
        val focus = LocalFocusManager.current
        val menu = session.menu
        val error = session.error
        val loading = session.loading
        Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (event.key == Key.Escape || event.key == Key.Back) { back(); return@onPreviewKeyEvent true }
            if (menu == null && event.key == Key.MediaPlayPause) {
                session.noteInteraction()
                if (engine.isPlaying) engine.pause() else engine.resume()
                hud.reveal(); return@onPreviewKeyEvent true
            }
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
                if (hud.visible || error != null) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = .55f), .5f to Color.Transparent,
                        .72f to Color.Black.copy(alpha = .25f), 1f to Color.Black.copy(alpha = .84f))))
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(20.dp),
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Action(Icons.AutoMirrored.Filled.ArrowBack, "Back", click = ::back)
                        Action(Icons.Filled.Settings, "Stream Options", Modifier.focusRequester(settings)) { session.openOptions() }
                    }
                    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth(.7f).padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).background(Color.White.copy(alpha = .08f), RoundedCornerShape(8.dp))
                            .border(1.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(8.dp)).padding(5.dp), contentAlignment = Alignment.Center) {
                            if (channel.logo.isBlank()) Icon(Icons.Outlined.LiveTv, null, tint = Color.White)
                            else AsyncImage(channel.logo, null, Modifier.fillMaxSize())
                        }
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(channel.name, color = Color.White, fontWeight = FontWeight.ExtraBold,
                                fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            hud.program?.let { program -> Text(program.title, color = Color.White.copy(alpha = .82f),
                                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                if (error != null) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Channel offline", color = Color.White, fontSize = 20.sp)
                    Button(onClick = { session.retry(); hud.reveal() }, modifier = Modifier.focusRequester(retry)) { Text("Retry") }
                    webFallback?.let { TextButton(onClick = it) { Text("Use web player") } }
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

    @Composable
    private fun Action(icon: ImageVector, label: String, modifier: Modifier = Modifier, click: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        Surface(onClick = { hud.reveal(); click() }, color = Color.Black.copy(alpha = .6f), shape = CircleShape,
            border = BorderStroke(if (focused) 2.dp else 1.dp, Color.White.copy(alpha = if (focused) 1f else .3f)),
            modifier = modifier.size(44.dp).onFocusChanged { focused = it.isFocused }) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, label, tint = Color.White) }
        }
    }
}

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
