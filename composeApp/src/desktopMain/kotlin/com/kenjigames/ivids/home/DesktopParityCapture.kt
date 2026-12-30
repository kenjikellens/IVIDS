package com.kenjigames.ivids.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Records only the app's own render layer in explicitly isolated guest parity fixtures. */
internal class DesktopParityCapture private constructor(private val fixture: File) {
    @Composable
    fun Content(view: String?, content: @Composable () -> Unit) {
        val layer = rememberGraphicsLayer()
        Box(Modifier.fillMaxSize().drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }) { content() }
        LaunchedEffect(view) {
            if (view !in screens) return@LaunchedEffect
            // Let the real window's typography, focus and layout settle before sampling the layer.
            delay(450)
            val bitmap = layer.toImageBitmap()
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.readPixels(pixels)
            withContext(Dispatchers.IO) {
                val image = BufferedImage(bitmap.width, bitmap.height, BufferedImage.TYPE_INT_ARGB)
                image.setRGB(0, 0, image.width, image.height, pixels, 0, image.width)
                ImageIO.write(image, "png", fixture.resolve("native-$view.png"))
            }
        }
    }

    companion object {
        private val screens = setOf("playlists", "playlist-detail")

        fun forFixture(): DesktopParityCapture? {
            if (System.getenv("IVIDS_PARITY_CAPTURE") != "guest-fixture") return null
            val root = System.getenv("IVIDS_DATA_ROOT")?.let(::File)?.canonicalFile ?: return null
            if (!root.isDirectory || root.parentFile?.name != "scratch" ||
                !root.name.matches(Regex("desktop-parity-[A-Za-z0-9]+")) ||
                !root.resolve("guest-fixture.marker").isFile) return null
            return DesktopParityCapture(root)
        }
    }
}
