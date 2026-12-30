package com.kenjigames.ivids.livetv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.player.DesktopVideoEngine
import com.kenjigames.ivids.player.DesktopVideoSurface

/** Mounts the desktop preview decoder while starting and swaps to the localized unavailable/fallback panel on failure. */
@Composable
internal fun DesktopPreviewSurface(
    engine: DesktopVideoEngine,
    state: PreviewState,
    fallback: (() -> Unit)?,
    i18n: I18nCatalog? = null
) {
    LaunchedEffect(engine, state, engine.panel) { engine.previewLoading(state == PreviewState.Loading) }
    LivePreviewPanel(
        state,
        keepAttachedDuringLoading = true,
        fallback = fallback,
        showLoadingIndicator = engine.panel == null,
        i18n = i18n
    ) {
        DesktopVideoSurface(engine)
    }
}
