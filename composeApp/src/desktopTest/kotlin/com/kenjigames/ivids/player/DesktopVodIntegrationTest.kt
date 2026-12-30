package com.kenjigames.ivids.player

import com.kenjigames.ivids.data.DebridConfig
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.player.vod.NetworkVodProvider
import com.kenjigames.ivids.player.vod.StreamProbe
import com.kenjigames.ivids.player.vod.VodCandidate
import com.kenjigames.ivids.player.vod.VodConfiguration
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import com.kenjigames.ivids.player.vod.VodRawCandidate
import com.kenjigames.ivids.player.vod.VodTier
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopVodIntegrationTest {
    @Test
    fun networkVodProviderQueriesRealDebridCachesUserAndResolvesMagnet() = runBlocking {
        val userCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val base = "http://127.0.0.1:$port"

        server.createContext("/rest/1.0/user") { exchange ->
            userCalls.incrementAndGet()
            val body = """{"type":"premium","premium":3600}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/rest/1.0/torrents/addMagnet") { exchange ->
            val body = """{"id":"TOR1"}""".toByteArray()
            exchange.sendResponseHeaders(201, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val infoCalls = AtomicInteger(0)
        server.createContext("/rest/1.0/torrents/info/TOR1") { exchange ->
            val body = if (infoCalls.incrementAndGet() == 1) {
                """{"files":[{"id":10,"path":"/sample.mkv","bytes":100},{"id":20,"path":"/feature.mp4","bytes":5000}]}"""
            } else {
                """{"links":["https://real-debrid.com/d/LINK1"]}"""
            }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/rest/1.0/torrents/selectFiles/TOR1") { exchange ->
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.createContext("/rest/1.0/unrestrict/link") { exchange ->
            val body = """{"download":"$base/cdn/feature.mp4"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/stream/movie/tt0137523.json") { exchange ->
            val body = """{"streams":[{"url":"$base/direct.mp4","name":"Free","title":"1080p"}]}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            val settings = ProfileSettings(
                playerProviders = listOf(Source("vidlink", "VidLink", "https://vidlink.pro", false)),
                debridConfig = DebridConfig(base, base)
            )
            val config = VodConfiguration("user1", settings, true)
            val provider = NetworkVodProvider({ "rd-secret-token" }, realDebridBaseUrl = "$base/rest/1.0")

            assertTrue(provider.hasDebridCredentials(config))
            assertTrue(provider.hasDebridPremium(config))
            assertTrue(provider.hasDebridPremium(config))
            assertEquals(1, userCalls.get())

            val directRows = provider.lookup(VodTier.DirectHttp, VodMediaIdentity("550", "movie", "tt0137523"), config)
            assertEquals(1, directRows.size)
            assertEquals("$base/direct.mp4", directRows.first().url)

            val magnetCandidate = VodCandidate(
                VodTier.Debrid,
                0,
                "Torrentio",
                100,
                VodRawCandidate(providerReference = "0123456789abcdef0123456789abcdef01234567")
            )
            val resolved = provider.resolveDebrid(magnetCandidate, config)
            assertNotNull(resolved)
            assertEquals("$base/cdn/feature.mp4", resolved.source.url)
            provider.close()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun streamProbeAndOpenSubtitlesHandleRealHttpResponsesAndLimits() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val base = "http://127.0.0.1:$port"

        server.createContext("/limited") { exchange ->
            exchange.responseHeaders.add("Retry-After", "42")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        server.createContext("/hls") { exchange ->
            val body = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nseg.m3u8\n".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/html") { exchange ->
            val body = "<html><body>Not a stream</body></html>".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/subtitles/movie/tt0137523.json") { exchange ->
            val body = """{"subtitles":[{"id":"s1","lang":"nld","url":"$base/sub.srt"}]}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/sub.srt") { exchange ->
            val body = "1\n00:00:01,000 --> 00:00:02,000\nHallo\n".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/huge.srt") { exchange ->
            val oversized = ByteArray(OpenSubtitlesClient.MAX_SUBTITLE_BYTES + 128) { 'A'.code.toByte() }
            exchange.sendResponseHeaders(200, oversized.size.toLong())
            exchange.responseBody.use { it.write(oversized) }
        }
        server.start()

        try {
            val probe = StreamProbe()
            val limited = probe.probe("$base/limited")
            assertFalse(limited.ok)
            assertEquals(429, limited.status)
            assertEquals("42", limited.retryAfter)

            val hls = probe.probe("$base/hls")
            assertTrue(hls.ok)
            assertTrue(hls.isHls)

            val html = probe.probe("$base/html")
            assertFalse(html.ok)
            probe.close()

            val subs = OpenSubtitlesClient(baseUrl = base)
            val list = subs.fetch(VodMediaIdentity("550", "movie", "tt0137523"))
            assertEquals(1, list.size)
            val text = subs.download(list.first())
            assertNotNull(text)
            assertEquals(1, SubtitleCueParser.parse(text).size)
            assertNull(subs.download(ExternalSubtitle("big", "en", "$base/huge.srt", "EN")))
            subs.close()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun desktopEmbedBridgeValidatesUrlsAndDelegatesSafely() {
        val opened = mutableListOf<String>()
        val bridge = DesktopEmbedBridge(
            onHostEmbed = { url, _ -> opened.add("embed:$url") },
            onHostTrailer = { url, _ -> opened.add("trailer:$url") }
        )
        bridge.openEmbed("http://127.0.0.1/evil", "Evil", emptyList(), "vidlink")
        assertTrue(opened.isEmpty())
        assertNull(bridge.activeEmbedUrl)

        bridge.openEmbed("https://vidlink.pro/movie/550", "Fight Club", emptyList(), "vidlink")
        assertEquals(listOf("embed:https://vidlink.pro/movie/550"), opened)
        assertEquals("https://vidlink.pro/movie/550", bridge.activeEmbedUrl)

        bridge.openTrailer("dQw4w9WgXcQ", "Trailer")
        assertEquals(
            "https://www.youtube.com/embed/dQw4w9WgXcQ?autoplay=1&enablejsapi=1",
            bridge.activeEmbedUrl
        )
        bridge.close()
        assertNull(bridge.activeEmbedUrl)
    }
}
