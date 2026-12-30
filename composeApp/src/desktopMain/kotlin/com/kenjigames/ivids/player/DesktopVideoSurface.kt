package com.kenjigames.ivids.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel

/** A Swing component is attached only after its owning FX scene is fully initialized. */
@Composable
internal fun DesktopVideoSurface(engine: DesktopVideoEngine, loading: Boolean = false) {
    val panel = engine.panel
    if (panel != null) SwingPanel(factory = { panel.apply { isFocusable = false } }, modifier = Modifier.fillMaxSize())
    else if (loading) Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}
