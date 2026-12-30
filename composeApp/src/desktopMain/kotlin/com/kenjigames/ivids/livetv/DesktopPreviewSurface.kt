package com.kenjigames.ivids.livetv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.kenjigames.ivids.player.DesktopVideoEngine
import com.kenjigames.ivids.player.DesktopVideoSurface

/** Mount the decoder while starting; remove it only for the real unavailable/fallback UI. */
@Composable
internal fun DesktopPreviewSurface(engine: DesktopVideoEngine, state: PreviewState, fallback: (() -> Unit)?) {
    LaunchedEffect(engine, state, engine.panel) { engine.previewLoading(state == PreviewState.Loading) }
    LivePreviewPanel(state, keepAttachedDuringLoading = true, fallback = fallback, showLoadingIndicator = engine.panel == null) {
        DesktopVideoSurface(engine)
    }
}
