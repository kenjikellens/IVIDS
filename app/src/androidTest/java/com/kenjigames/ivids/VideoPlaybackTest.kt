package com.kenjigames.ivids

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import com.kenjigames.ivids.player.AndroidVideoEngine
import com.kenjigames.ivids.player.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VideoPlaybackTest {
    @Test
    fun rendersFirstFrame() {
        val url = InstrumentationRegistry.getArguments().getString("videoUrl")
        assumeTrue(!url.isNullOrBlank())
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val done = CountDownLatch(1)
        var result = "Timeout"
        lateinit var texture: SurfaceTexture
        lateinit var surface: Surface
        lateinit var engine: AndroidVideoEngine
        instrumentation.runOnMainSync {
            texture = SurfaceTexture(false)
            surface = Surface(texture)
            engine = AndroidVideoEngine(
                instrumentation.targetContext,
                onReady = {},
                onError = { result = it; done.countDown() },
                onFirstFrame = { result = "Rendered"; done.countDown() }
            )
            engine.setVideoSurface(surface)
            val header = InstrumentationRegistry.getArguments().getString("testHeader")
            val headers = if (header == null) emptyMap() else mapOf("X-IVIDS-Test" to header)
            engine.play(StreamSource(requireNotNull(url), headers))
        }
        try {
            done.await(20, TimeUnit.SECONDS)
            assertEquals("Rendered", result)
        } finally {
            instrumentation.runOnMainSync {
                engine.close()
                surface.release()
                texture.release()
            }
        }
    }
}
