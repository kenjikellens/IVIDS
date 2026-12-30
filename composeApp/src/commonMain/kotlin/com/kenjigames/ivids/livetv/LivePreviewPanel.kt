package com.kenjigames.ivids.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.kenjigames.ivids.data.I18nCatalog

/** Shared preview presentation; the containing [LiveScreen] retains the focus and playback action. */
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
                fallback?.let {
                    TextButton(onClick = it) {
                        Text(i18n?.text("livetv.useWebPlayer", "Use web player") ?: "Use web player")
                    }
                }
            }
            PreviewState.Playing -> Unit
        }
    }
}
