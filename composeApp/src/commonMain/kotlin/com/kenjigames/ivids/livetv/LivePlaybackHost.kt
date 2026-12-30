package com.kenjigames.ivids.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontFamily
import com.kenjigames.ivids.resources.Res
import com.kenjigames.ivids.resources.outfit
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.Font

/** Platform-independent composition lifetime for the video and pending-zap focus target. */
@Composable
internal fun LivePlayback.Content(enabled: Boolean = true, accent: Color = Color(0xff46d369), watch: @Composable (LiveChannel) -> Unit) {
    val selected = channel ?: return
    val request = generation
    val pendingFocus = remember { FocusRequester() }
    LaunchedEffect(request, enabled) {
        if (zapping && enabled) {
            delay(250)
            commitZap(request)
        }
    }
    LaunchedEffect(request, hud.zapName) {
        if (hud.zapName != null) {
            delay(2500)
            if (generation == request) hud.clearZap()
        }
    }
    val font = FontFamily(Font(Res.font.outfit))
    MaterialTheme(colorScheme = darkColorScheme(primary = accent)) {
        ProvideTextStyle(LocalTextStyle.current.copy(fontFamily = font, color = Color.White)) {
            Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent {
                if (key(it)) true
                else if (zapping && it.type == KeyEventType.KeyDown && (it.key == Key.Back || it.key == Key.Escape)) {
                    back(); true
                } else false
            }) {
                val active = streaming
                if (active != null) androidx.compose.runtime.key(active, request) { watch(active) }
                else {
                    Box(Modifier.fillMaxSize().focusRequester(pendingFocus).focusable())
                    LaunchedEffect(selected) { pendingFocus.requestFocus() }
                }
                hud.zapName?.let { name -> LiveZapBadge(name, accent, Modifier.align(Alignment.TopEnd)) }
            }
        }
    }
}
