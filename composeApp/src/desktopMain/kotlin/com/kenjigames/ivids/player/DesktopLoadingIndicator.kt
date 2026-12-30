package com.kenjigames.ivids.player

import javafx.animation.Animation
import javafx.animation.RotateTransition
import javafx.scene.paint.Color
import javafx.scene.shape.Arc
import javafx.scene.shape.ArcType
import javafx.util.Duration

/** The embedded Swing surface owns its spinner because it can cover Compose overlays. */
internal class DesktopLoadingIndicator {
    val node = Arc(0.0, 0.0, 17.0, 17.0, 25.0, 270.0).apply {
        type = ArcType.OPEN
        fill = Color.TRANSPARENT
        stroke = Color.web("#46d369")
        strokeWidth = 3.0
        isVisible = false
        isMouseTransparent = true
    }
    private val animation = RotateTransition(Duration.millis(850.0), node).apply {
        byAngle = 360.0
        cycleCount = Animation.INDEFINITE
    }
    fun show(loading: Boolean) {
        if (node.isVisible == loading) return
        node.isVisible = loading
        if (loading) animation.play() else animation.stop()
    }
    fun close() { animation.stop(); node.isVisible = false }
}
