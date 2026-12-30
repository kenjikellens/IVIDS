package com.kenjigames.ivids.livetv

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kenjigames.ivids.data.I18nCatalog

/** Renders the shared live preview surface, localized loading/unavailable states, and optional web fallback button. */
@Composable
fun LivePreviewPanel(
    state: PreviewState,
    keepAttachedDuringLoading: Boolean = false,
    fallback: (() -> Unit)? = null,
    showLoadingIndicator: Boolean = true,
    i18n: I18nCatalog? = null,
    renderVideo: @Composable () -> Unit
) {
    Box(Modifier.fillMaxSize().background(Color(0xff090909)), contentAlignment = Alignment.Center) {
        if (state == PreviewState.Playing || (state == PreviewState.Loading && keepAttachedDuringLoading)) {
            renderVideo()
        }
        when (state) {
            PreviewState.Loading -> if (showLoadingIndicator) CircularProgressIndicator() else Unit
            PreviewState.Unavailable -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    i18n?.text("livetv.previewUnavailable", "Stream currently unavailable")
                        ?: "Stream currently unavailable",
                    color = Color.LightGray
                )
                fallback?.let { onFallback ->
                    val interactions = remember { MutableInteractionSource() }
                    val hovered by interactions.collectIsHoveredAsState()
                    var focused by remember { mutableStateOf(false) }
                    val containerColor by animateColorAsState(
                        if (hovered || focused) Color.White.copy(alpha = 0.14f) else Color.Transparent
                    )
                    val borderColor by animateColorAsState(if (focused) Color.White else Color.Transparent)
                    TextButton(
                        onClick = onFallback,
                        interactionSource = interactions,
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = containerColor,
                            contentColor = Color.White
                        ),
                        border = BorderStroke(2.dp, borderColor),
                        modifier = Modifier.onFocusChanged { focused = it.isFocused }.hoverable(interactions)
                    ) {
                        Text(i18n?.text("livetv.useWebPlayer", "Use web player") ?: "Use web player")
                    }
                }
            }
            PreviewState.Playing -> Unit
        }
    }
}
