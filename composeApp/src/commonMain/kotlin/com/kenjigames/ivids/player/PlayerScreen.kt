package com.kenjigames.ivids.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kenjigames.ivids.resources.Res
import com.kenjigames.ivids.resources.outfit
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.Font

class PlayerScreen(
    private val session: PlayerSession,
    private val engine: VideoEngine,
    private val mobile: Boolean,
    private val accent: Color = Color(0xff46d369)
) {
    private val options = StreamOptions(session, mobile, accent, ::back)
    private var hud by mutableStateOf(true)
    private var interaction by mutableStateOf(0)
    private val settings = FocusRequester()
    private val play = FocusRequester()
    private val videoFocus = FocusRequester()
    private var restoreSettings = false

    fun back() {
        if (session.menu == PlayerSession.Menu.Options) restoreSettings = true
        session.back()
        showControls()
    }

    private fun showControls() {
        hud = true
        interaction++
    }

    @Composable
    fun Content(video: @Composable () -> Unit) {
        val font = FontFamily(Font(Res.font.outfit))
        val focus = LocalFocusManager.current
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
                        if (session.menu == null) togglePlayback()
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
                if (session.menu != null) {
                    options.Content()
                } else {
                    val loading = session.loading
                    val error = session.error
                    if (loading != null || error != null) {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (loading != null) CircularProgressIndicator()
                            Text(error ?: loading.orEmpty(), color = Color.White, modifier = Modifier.padding(12.dp))
                        }
                    }
                    if (hud) Controls()
                    else {
                        Box(Modifier.fillMaxSize().focusRequester(videoFocus).focusable()
                            .onGloballyPositioned { if (!mobile) videoFocus.requestFocus() }
                            .clickable { showControls() })
                    }
                }
            }
        }
        LaunchedEffect(interaction, session.menu, session.loading, session.error) {
            if (session.menu == null && session.loading == null && session.error == null) {
                delay(5000)
                if (engine.isPlaying) hud = false
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Controls() {
        var focusPending by remember { mutableStateOf(!mobile) }
        fun initialFocus(requester: FocusRequester): Modifier = Modifier.focusRequester(requester)
            .onGloballyPositioned {
                if (focusPending && (requester === settings) == restoreSettings && requester.requestFocus()) {
                    focusPending = false
                    restoreSettings = false
                }
            }
        var position by remember { mutableLongStateOf(engine.positionMs()) }
        var duration by remember { mutableLongStateOf(engine.durationMs()) }
        var playing by remember { mutableStateOf(engine.isPlaying) }
        LaunchedEffect(engine) {
            while (true) {
                position = engine.positionMs()
                duration = engine.durationMs()
                playing = engine.isPlaying
                delay(250)
            }
        }
        val controls = Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures {
                if (engine.isPlaying) hud = false
            }
        }.background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.55f), 0.5f to Color.Transparent,
            0.72f to Color.Black.copy(alpha = 0.25f), 1f to Color.Black.copy(alpha = 0.84f)
        ))
        BoxWithConstraints(controls.safeDrawingPadding()) {
            val margin = if (mobile) 14.dp else maxWidth * 0.03f
            Column(Modifier.fillMaxSize().padding(horizontal = margin, vertical = if (mobile) 12.dp else 20.dp),
                verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Action(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = ::back)
                    Text(session.title, Modifier.weight(1f).padding(horizontal = 12.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontSize = if (mobile) 16.sp else 22.sp, fontWeight = FontWeight.Bold,
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Action(Icons.Filled.Settings, "Stream Options", modifier = initialFocus(settings),
                        onClick = session::openOptions)
                }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        var focused by remember { mutableStateOf(false) }
                        Slider(
                            value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                            onValueChange = { showControls(); engine.seekTo((duration * it).toLong()) },
                            enabled = duration > 0,
                            modifier = Modifier.weight(1f).height(32.dp)
                                .onFocusChanged { focused = it.isFocused },
                            thumb = {
                                Box(Modifier.size(if (focused) 15.dp else 10.dp)
                                    .background(if (focused) Color.White else accent, CircleShape))
                            },
                            track = { state ->
                                val shape = RoundedCornerShape(50)
                                Box(Modifier.fillMaxWidth().height(if (focused) 9.dp else 7.dp)
                                    .background(Color.White.copy(alpha = 0.24f), shape)
                                    .then(if (focused) Modifier.border(2.dp, Color.White, shape) else Modifier)) {
                                    Box(Modifier.fillMaxHeight().fillMaxWidth(state.value)
                                        .background(accent, shape))
                                }
                            },
                            colors = SliderDefaults.colors(activeTrackColor = accent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.24f), thumbColor = Color.White)
                        )
                        Text("${time(position)} / ${time(duration)}", color = Color.White,
                            fontSize = if (mobile) 12.sp else 15.sp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(
                        if (mobile) 4.dp else 14.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically) {
                        Skip(Icons.Filled.Replay30, -30)
                        Skip(Icons.Filled.Replay10, -10)
                        Action(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (playing) "Pause" else "Play", modifier = initialFocus(play),
                            primary = true) {
                            togglePlayback()
                        }
                        Skip(Icons.Filled.Forward10, 10)
                        Skip(Icons.Filled.Forward30, 30)
                    }
                }
            }
        }
    }

    private fun togglePlayback() {
        if (engine.isPlaying) engine.pause() else engine.resume()
    }

    @Composable
    private fun Skip(icon: ImageVector, seconds: Int) {
        Action(icon, if (seconds < 0) "Rewind ${-seconds} seconds" else "Forward $seconds seconds",
            skip = true) {
            engine.seekTo((engine.positionMs() + seconds * 1000L).coerceAtLeast(0L))
        }
    }

    @Composable
    private fun Action(icon: ImageVector, label: String, modifier: Modifier = Modifier,
        primary: Boolean = false, skip: Boolean = false, onClick: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val size = when {
            mobile -> 44.dp
            primary -> 54.dp
            skip -> 48.dp
            else -> 40.dp
        }
        val fill = when {
            mobile -> Color.Transparent
            primary -> accent.copy(alpha = if (focused) 0.35f else 0.25f)
            else -> Color.Black.copy(alpha = 0.55f)
        }
        val border = when {
            focused && !mobile -> BorderStroke(2.dp, Color.White)
            mobile -> null
            primary -> BorderStroke(2.dp, accent.copy(alpha = 0.5f))
            else -> BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
        }
        Surface(onClick = { showControls(); onClick() }, shape = CircleShape,
            color = fill, border = border,
            modifier = modifier.size(size).onFocusChanged { focused = it.isFocused }) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, label, Modifier.size(if (skip) 24.dp else 22.dp), tint = Color.White)
            }
        }
    }

    private fun time(ms: Long): String {
        val seconds = ms / 1000
        val parts = listOf(seconds / 3600, seconds / 60 % 60, seconds % 60)
        return parts.drop(if (seconds < 3600) 1 else 0).joinToString(":") { it.toString().padStart(2, '0') }
    }
}
