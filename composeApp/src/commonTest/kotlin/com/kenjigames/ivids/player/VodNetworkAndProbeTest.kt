package com.kenjigames.ivids.player

import com.kenjigames.ivids.player.vod.NetworkVodProvider
import com.kenjigames.ivids.player.vod.StreamProbe
import com.kenjigames.ivids.player.vod.VodCooldownPolicy
import com.kenjigames.ivids.player.vod.VodHttpDateParser
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VodNetworkAndProbeTest {
    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun buildsTorrentioAndCometEndpointsAndDirectStreams() {
        val torrentio = NetworkVodProvider.buildDebridBaseUrl("https://torrentio.strem.fun/manifest.json", "tok123")
        assertTrue(torrentio.startsWith("https://torrentio.strem.fun/"))
        assertTrue(torrentio.contains("sort%3Dqualitysize%7Crealdebrid%3Dtok123"))

        val comet = NetworkVodProvider.buildDebridBaseUrl("https://comet.elfhosted.com", "tok123")
        val suffix = comet.substringAfter("https://comet.elfhosted.com/")
        val decoded = Base64.Default.decode(suffix).decodeToString()
        assertTrue(decoded.contains("realdebrid"))
        assertTrue(decoded.contains("tok123"))

        val preserved = NetworkVodProvider.buildDebridBaseUrl("https://torrentio.strem.fun/custom/manifest.json", "tok123")
        assertEquals("https://torrentio.strem.fun/custom", preserved)

        val movieEndpoint = NetworkVodProvider.buildStreamEndpoint(
            "https://addon.notorrent2.workers.dev/manifest.json",
            VodMediaIdentity("550", "movie", "tt0137523")
        )
        assertEquals("https://addon.notorrent2.workers.dev/stream/movie/tt0137523.json", movieEndpoint)

        val seriesEndpoint = NetworkVodProvider.buildStreamEndpoint(
            "https://addon.notorrent2.workers.dev",
            VodMediaIdentity("1399", "tv", "tt0944947", season = 2, episode = 5)
        )
        assertEquals("https://addon.notorrent2.workers.dev/stream/series/tt0944947%3A2%3A5.json", seriesEndpoint)

        val provider = NetworkVodProvider({ "" })
        assertEquals("cdn.example.com:8443", provider.canonicalHost("https://CDN.Example.com:8443/video.mp4"))
        assertEquals("", provider.canonicalHost("https://user:pass@cdn.example.com/video.mp4"))
        provider.close()
    }

    @Test
    fun parsesStremioAndRealDebridPayloadsAccurately() {
        val streams = NetworkVodProvider.parseStreamsJson(
            """
            {
              "streams": [
                {"url": "https://cdn.test/movie.mp4", "name": "Direct", "title": "1080p"},
                {"infoHash": "abcdef1234", "fileIdx": 1, "name": "Torrentio", "title": "4K RD+"},
                {"name": "Broken"}
              ]
            }
            """.trimIndent()
        )
        assertEquals(2, streams.size)
        assertEquals("https://cdn.test/movie.mp4", streams[0].url)
        assertEquals("abcdef1234", streams[1].providerReference)
        assertEquals(1, streams[1].fileIndex)

        assertTrue(NetworkVodProvider.parseUserPremium("""{"type":"premium","premium":0}"""))
        assertTrue(NetworkVodProvider.parseUserPremium("""{"type":"free","premium":3600}"""))
        assertFalse(NetworkVodProvider.parseUserPremium("""{"type":"free","premium":0}"""))

        val torrentInfo = """
            {
              "files": [
                {"id": 1, "path": "/Sample/sample.mkv", "bytes": 5000},
                {"id": 2, "path": "/Movie.2024.1080p.mkv", "bytes": 2500000000},
                {"id": 3, "path": "/Readme.txt", "bytes": 9999999999}
              ],
              "links": ["https://real-debrid.com/d/ABC"]
            }
        """.trimIndent()
        assertEquals(2, NetworkVodProvider.selectTorrentFileId(torrentInfo, null))
        assertEquals(1, NetworkVodProvider.selectTorrentFileId(torrentInfo, 0))
        assertEquals(listOf("https://real-debrid.com/d/ABC"), NetworkVodProvider.parseInfoLinks(torrentInfo))
        assertEquals(
            "https://download.rd.invalid/file.mp4",
            NetworkVodProvider.parseUnrestrictDownload("""{"download":"https://download.rd.invalid/file.mp4"}""")
        )
    }

    @Test
    fun streamProbeEvaluatesRateLimitsPaywallsHtmlAndHls() {
        val probe = StreamProbe()
        val rateLimited = probe.evaluateResponse(429, "https://cdn.test/stream", "text/plain", "45", "")
        assertFalse(rateLimited.ok)
        assertEquals(429, rateLimited.status)
        assertEquals("45", rateLimited.retryAfter)

        val paywall = probe.evaluateResponse(200, "https://foo.hostingersite.com/premium.mp4", "video/mp4", null, "")
        assertFalse(paywall.ok)
        assertEquals(402, paywall.status)

        val html = probe.evaluateResponse(200, "https://cdn.test/watch", "text/html; charset=utf-8", null, "<html></html>")
        assertFalse(html.ok)

        val hlsByHeader = probe.evaluateResponse(200, "https://cdn.test/stream", "application/vnd.apple.mpegurl", null, "")
        assertTrue(hlsByHeader.ok)
        assertTrue(hlsByHeader.isHls)

        val hlsByBody = probe.evaluateResponse(200, "https://cdn.test/stream", "application/octet-stream", null, "#EXTM3U\n#EXT-X-VERSION:3")
        assertTrue(hlsByBody.ok)
        assertTrue(hlsByBody.isHls)

        val mp4 = probe.evaluateResponse(200, "https://cdn.test/stream", "video/mp4", null, "\u0000\u0000\u0000ftyp")
        assertTrue(mp4.ok)
        assertFalse(mp4.isHls)

        val mp4RateLimited = probe.evaluateResponse(429, "https://cdn.test/movie.mp4", "text/plain", "30", "")
        assertFalse(mp4RateLimited.ok)
        assertEquals(429, mp4RateLimited.status)
        assertEquals("30", mp4RateLimited.retryAfter)

        val m3u8RateLimited = probe.evaluateResponse(429, "https://cdn.test/master.m3u8", "text/plain", "20", "")
        assertFalse(m3u8RateLimited.ok)
        assertEquals(429, m3u8RateLimited.status)
        assertEquals("20", m3u8RateLimited.retryAfter)

        val cooldown = VodCooldownPolicy({ 1_000L }, VodHttpDateParser::parse)
        cooldown.record429("cdn.test", mp4RateLimited.retryAfter)
        assertEquals(30L, cooldown.remaining("cdn.test"))
        probe.close()
    }

    @Test
    fun parsesHttpDatesAndRanksOpenSubtitles() {
        assertEquals(1445412480000L, VodHttpDateParser.parse("Wed, 21 Oct 2015 07:28:00 GMT"))
        assertNotNull(VodHttpDateParser.parse("Sunday, 06-Nov-94 08:49:37 GMT"))
        assertNotNull(VodHttpDateParser.parse("Sun Nov  6 08:49:37 1994"))
        assertNull(VodHttpDateParser.parse("invalid-date"))

        val entries = buildList {
            repeat(5) { add("""{"id":"nl$it","lang":"nld","url":"https://subs.test/nl$it.srt"}""") }
            repeat(5) { add("""{"id":"en$it","lang":"eng","url":"https://subs.test/en$it.srt"}""") }
            repeat(30) { add("""{"id":"xx$it","lang":"z$it","url":"https://subs.test/xx$it.srt"}""") }
            add("""{"id":"bad","lang":"nld","url":"javascript:alert(1)"}""")
        }
        val ranked = OpenSubtitlesClient.parseAndRank("""{"subtitles":[${entries.joinToString(",")}]}""")
        assertEquals(24, ranked.size)
        assertEquals(listOf("nld", "nld", "nld", "eng", "eng", "eng"), ranked.take(6).map { it.lang })
    }
}
