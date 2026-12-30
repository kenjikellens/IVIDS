package com.kenjigames.ivids.livetv

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies URL optimization, anti-hotlinking headers, and SHA-256 broken-channel filtering. */
class LiveStreamOptimizerTest {
    /** Verifies dead-host overrides and `.ts` to `.m3u8` upgrades match `stream-optimizer.js`. */
    @Test
    fun deadHostOverridesAndTsConversion() {
        assertEquals(
            "http://92.114.85.87:8019/play/a003/index.m3u8",
            LiveStreamOptimizer.optimizeUrl("https://tv.streambox.fr/canal/live.m3u8")
        )
        assertEquals(
            "http://41.205.93.154/LA-UNE/index.m3u8",
            LiveStreamOptimizer.optimizeUrl("http://145.239.5.177/329/index.m3u8")
        )
        assertEquals(
            "http://41.205.93.154/TIPIK/index.m3u8",
            LiveStreamOptimizer.optimizeUrl("http://193.111.198.85:8589/stream/mstv/rtbftipik")
        )
        assertEquals(
            "https://example.test/live/user/pass/42.m3u8?token=abc",
            LiveStreamOptimizer.optimizeUrl("https://example.test/live/user/pass/42.ts?token=abc")
        )
        assertEquals(
            "https://panel.test/get.php?username=u&output=m3u8",
            LiveStreamOptimizer.optimizePlaylistUrl("https://panel.test/get.php?username=u&output=ts")
        )
        assertEquals(
            "https://panel.test/get.php?username=u&output=m3u8",
            LiveStreamOptimizer.optimizePlaylistUrl("https://panel.test/get.php?username=u")
        )
    }

    /** Verifies anti-hotlinking Referer/Origin/UA headers and VLC UA for raw IP / Astra endpoints. */
    @Test
    fun antiHotlinkingRequiredHeaders() {
        val dl = LiveStreamOptimizer.requiredHeaders("https://dlhd.sx/stream/1.m3u8")
        assertEquals("https://daddylive.mp/", dl["Referer"])
        assertEquals("https://daddylive.mp", dl["Origin"])
        assertTrue(dl["User-Agent"]?.contains("Chrome/") == true)

        val sh = LiveStreamOptimizer.requiredHeaders("https://cdn.sportshub.stream/live.m3u8")
        assertEquals("https://sportshub.stream/", sh["Referer"])

        val one = LiveStreamOptimizer.requiredHeaders("https://1stream.top/embed/1.m3u8")
        assertEquals("https://1stream.top/", one["Referer"])

        val canal = LiveStreamOptimizer.requiredHeaders("https://live.mycanal.fr/master.m3u8")
        assertEquals("https://www.canalplus.com/", canal["Referer"])

        val rawIp = LiveStreamOptimizer.requiredHeaders("http://92.114.85.87:8019/play/a003/index.m3u8")
        assertEquals("VLC/3.0.20 LibVLC/3.0.20", rawIp["User-Agent"])

        assertTrue(LiveStreamOptimizer.requiredHeaders("https://rbmn-live.akamaized.net/master.m3u8").isEmpty())
    }

    /** Verifies SHA-256 `ch1_` digest computation, malformed input resilience, and optimized URL matching. */
    @Test
    fun brokenChannelFilterMatchesSha256Digests() {
        val rawUrl = "https://Dead.Example.test/stream.ts/"
        val rawDigest = BrokenChannelFilter.healthId(rawUrl)!!
        assertTrue(BrokenChannelFilter.isHealthId(rawDigest))
        assertEquals("ch1_507574e7f4fa19553b946d417a98e44b328f8702cf8d379edab679ca7b35236d", BrokenChannelFilter.healthId("https://example.test/stream") ?: "")
        val filter = BrokenChannelFilter.fromJson("""["$rawDigest","invalid_entry"]""")
        assertTrue(filter.isBroken(rawUrl))
        assertTrue(filter.isBroken("http://dead.example.test/stream.ts"))
        assertFalse(filter.isBroken("https://alive.example.test/stream.m3u8"))

        val optimizedTarget = "http://92.114.85.87:8019/play/a003/index.m3u8"
        val optFilter = BrokenChannelFilter(setOf(BrokenChannelFilter.healthId(optimizedTarget)!!))
        assertTrue(optFilter.isBroken("https://tv.streambox.fr/canal"))
        assertFalse(BrokenChannelFilter.fromJson("not json").isBroken(rawUrl))

        val assetFile = File("app/src/main/assets/main/logic/livetv/broken-channels.json")
        if (assetFile.isFile) {
            val bundled = BrokenChannelFilter.fromJson(assetFile.readText())
            assertFalse(bundled.isBroken("https://rbmn-live.akamaized.net/hls/live/590964/BoRB-AT/master.m3u8"))
        }
    }
}
