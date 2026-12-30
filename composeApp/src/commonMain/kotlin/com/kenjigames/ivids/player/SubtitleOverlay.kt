package com.kenjigames.ivids.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** OOP subtitle overlay view rendering active [SubtitleCue] lines synchronized to playback position. */
class SubtitleOverlayView(
    private val cues: List<SubtitleCue>,
    private val positionMs: Long,
    private val mobile: Boolean,
    private val hudVisible: Boolean = false
) {
    /** Composes the active subtitle caption block above the player controls when cues match [positionMs]. */
    @Composable
    fun Content(modifier: Modifier = Modifier) {
        val activeText = remember(cues, positionMs) {
            SubtitleCueParser.activeCues(cues, positionMs).joinToString("\n") { it.text }
        }
        if (activeText.isEmpty()) return

        val bottomInset = when {
            hudVisible && mobile -> 136.dp
            hudVisible -> 156.dp
            mobile -> 28.dp
            else -> 52.dp
        }
        Box(
            modifier = modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(
                    start = if (mobile) 16.dp else 48.dp,
                    end = if (mobile) 16.dp else 48.dp,
                    bottom = bottomInset
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Text(
                text = activeText,
                color = Color.White,
                fontSize = if (mobile) 15.sp else 22.sp,
                lineHeight = if (mobile) 20.sp else 29.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .widthIn(max = if (mobile) 540.dp else 960.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                    .padding(horizontal = if (mobile) 10.dp else 16.dp, vertical = if (mobile) 5.dp else 8.dp)
            )
        }
    }
}
