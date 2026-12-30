package com.kenjigames.ivids.player

import javafx.embed.swing.SwingFXUtils
import javafx.scene.SnapshotParameters
import javafx.scene.media.Media
import javafx.scene.media.MediaView
import javafx.scene.paint.Color
import javafx.scene.transform.Scale
import java.io.File
import javax.imageio.ImageIO
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Optional physical pixel witness for fixed blue synthetic media only, never normal playback. */
internal class NativePlaybackWitness private constructor(private val directory: File) {
    fun begin(url: String): Probe? = fixtures[url]?.let { Probe(directory, it) }

    internal class Probe(private val directory: File, private val kind: String) {
        private var samples = 0
        private var lastSample = -250L
        private var finished = false

        fun observe(view: MediaView, media: Media, position: Long, playing: Boolean, attached: Boolean) {
            if (finished || samples >= 10 || !attached || !playing || position < 100 || position - lastSample < 250) return
            lastSample = position
            val bounds = view.boundsInLocal
            if (bounds.width <= 0 || bounds.height <= 0 || view.scene == null || media.width <= 0 || media.height <= 0) return
            samples++
            // Scene pixels, not metadata/READY or a desktop screenshot, prove the known blue test frame.
            runCatching {
                val parameters = SnapshotParameters().apply {
                    fill = Color.BLACK
                    transform = Scale(160.0 / bounds.width, 90.0 / bounds.height)
                }
                val image = view.snapshot(parameters, null)
                val reader = image.pixelReader ?: return@runCatching
                var blue = 0
                for (y in 1..3) for (x in 1..3) {
                    val pixel = reader.getColor((image.width * x / 4).toInt(), (image.height * y / 4).toInt())
                    if (pixel.blue > .35 && pixel.red < .15 && pixel.green < .15) blue++
                }
                if (blue < 8 && samples < 10) return@runCatching
                ImageIO.write(SwingFXUtils.fromFXImage(image, null), "png", directory.resolve("native-decoder-$kind.png"))
                directory.resolve("native-decoder-$kind.json").writeText(buildJsonObject {
                    put("decoded", blue >= 8); put("positionMs", position); put("sampledBlue", blue)
                    put("mediaWidth", media.width); put("mediaHeight", media.height); put("attached", attached)
                }.toString())
                finished = true
            }
        }

        fun failed(reason: String) {
            if (finished) return
            finished = true
            runCatching {
                directory.resolve("native-decoder-$kind.json").writeText(buildJsonObject {
                    put("decoded", false); put("failure", reason.takeIf { it.matches(Regex("[A-Za-z0-9_]{1,80}")) } ?: "MediaError")
                }.toString())
            }
        }
    }

    companion object {
        private val fixtures = mapOf(
            "http://127.0.0.1:17861/native-proof.m3u8" to "hls",
            "http://127.0.0.1:17861/native-proof.m3u8?case=variant" to "hls-variant",
            "http://127.0.0.1:17861/native-proof.mp4" to "mp4"
        )
        fun forFixture(environment: (String) -> String? = System::getenv): NativePlaybackWitness? = runCatching {
            if (environment("IVIDS_NATIVE_PLAYBACK_WITNESS") != "fixed-local-v1" ||
                environment("IVIDS_PARITY_CAPTURE") != "guest-fixture") return@runCatching null
            val requested = environment("IVIDS_DATA_ROOT")?.let(::File)?.absoluteFile ?: return@runCatching null
            val directory = requested.canonicalFile
            val root = environment("TEMP")?.let(::File)?.resolve("IVIDS-ReleaseProof/scratch")?.canonicalFile ?: return@runCatching null
            if (directory != requested || !directory.isDirectory || directory.parentFile != root ||
                !directory.name.matches(Regex("desktop-parity-[a-f0-9]{32}"))) return@runCatching null
            val marker = directory.resolve("guest-fixture.marker")
            if (marker.canonicalFile != marker.absoluteFile || !marker.isFile || marker.length() != 20L ||
                marker.readText() != "synthetic data only\n") return@runCatching null
            NativePlaybackWitness(directory)
        }.getOrNull()
    }
}
