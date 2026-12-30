package com.kenjigames.ivids.player

import com.kenjigames.ivids.data.DebridConfig
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.player.vod.VodCandidate
import com.kenjigames.ivids.player.vod.VodConfiguration
import com.kenjigames.ivids.player.vod.VodCooldownPolicy
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import com.kenjigames.ivids.player.vod.VodProviderPort
import com.kenjigames.ivids.player.vod.VodRawCandidate
import com.kenjigames.ivids.player.vod.VodResolvedStream
import com.kenjigames.ivids.player.vod.VodResolver
import com.kenjigames.ivids.player.vod.VodTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class VodPlayerSessionIntegrationTest {
    private val embed = Source("vidlink", "VidLink (Server 1)", "https://vidlink.pro", false)
    private val settings = ProfileSettings(
        playerProviders = listOf(embed),
        debridConfig = DebridConfig("https://debrid.invalid", "https://direct.invalid"),
        playerBaseUrl = embed.url
    )
    private val media = VodMediaIdentity("550", "movie", "tt0137523")
    private val i18n = I18nCatalog(
        """
        {
          "error": {"serverError": "Server error ({status}): Failed to load content."},
          "login": {"errorRateLimit": "Too many attempts. Try again in {seconds}s."},
          "settings": {"tierDirectHttp": "Direct HTTP (Free)", "tierDebridPrimary": "Primary Debrid"}
        }
        """.trimIndent()
    )

    @Test
    fun vodSessionPlaysDirectFallsBackOn429ToEmbedAndTracksManual429Cooldown() {
        var now = 1_000L
        var watchRecorded = 0
        val cooldown = VodCooldownPolicy({ now })
        val direct1 = VodRawCandidate("https://a.invalid/1080.mp4", title = "1080p")
        val direct2 = VodRawCandidate("https://b.invalid/720.mp4", title = "720p")
        val port = FakeVodProvider(listOf(direct1, direct2))
        val config = VodConfiguration("owner", settings, false)
        val resolver = VodResolver(config, media, port, cooldown) { true }
        val embedPort = FakeEmbedPort()
        val engine = FakeVideoEngine()
        val nav = FakeNavigation()

        val session = PlayerSession(
            title = "Fight Club",
            vodResolver = resolver,
            next = null,
            navigation = nav,
            scope = CoroutineScope(Dispatchers.Unconfined),
            embedPort = embedPort,
            cooldownPolicy = cooldown,
            onWatchRecorded = { watchRecorded++ },
            nextEpisodeLookup = { Episode(1, 2) },
            i18n = i18n
        )

        session.start(engine)
        assertEquals(1, watchRecorded)
        assertEquals(Episode(1, 2), session.nextEpisode)
        assertEquals(PlaybackMode.Native, session.mode)
        assertEquals(listOf("https://a.invalid/1080.mp4"), engine.played)

        session.ready()
        assertTrue(session.tracks.any { it.kind == TrackKind.Quality })
        assertTrue(session.tracks.any { it.kind == TrackKind.AspectRatio })

        // Automatic 429 falls back to second candidate, then to Embed mode
        session.failed("HTTP 429", 429, "15")
        assertEquals("https://b.invalid/720.mp4", engine.played.last())
        assertEquals(15L, cooldown.remaining("a.invalid"))

        session.failed("HTTP 500", 500, null)
        assertEquals(PlaybackMode.Embed, session.mode)
        assertEquals(
            "https://vidlink.pro/movie/550?autoplay=true&autoPlay=true&ds_lang=en",
            embedPort.lastEmbedUrl
        )

        // Manual pick of cooled-down candidate surfaces 429 cooldown inside Select Server
        session.selectVodCandidate(VodTier.DirectHttp, 0)
        assertEquals(PlayerSession.Menu.Servers, session.menu)
        assertEquals(15L, session.rateLimitSeconds)
        assertNotNull(session.error)
        assertTrue(session.error!!.contains("429"))
        assertTrue(session.error!!.contains("15s"))
        session.close()
    }

    @Test
    fun trailerModeOpensYouTubeEmbed() {
        val embedPort = FakeEmbedPort()
        val engine = FakeVideoEngine()
        val session = PlayerSession(
            title = "Trailer",
            sources = emptyList(),
            servers = emptyList(),
            next = null,
            navigation = FakeNavigation(),
            scope = CoroutineScope(Dispatchers.Unconfined),
            i18n = i18n,
            initialMode = PlaybackMode.Trailer
        )
        // Use VOD/embed-capable constructor or direct startTrailer
        val trailerSession = PlayerSession(
            title = "Trailer",
            vodResolver = VodResolver(VodConfiguration("owner", settings, false), media, FakeVodProvider(emptyList()), VodCooldownPolicy({ 0L })) { true },
            next = null,
            navigation = FakeNavigation(),
            scope = CoroutineScope(Dispatchers.Unconfined),
            embedPort = embedPort,
            i18n = i18n
        )
        trailerSession.startTrailer(engine, "dQw4w9WgXcQ")
        assertEquals(PlaybackMode.Trailer, trailerSession.mode)
        assertEquals("dQw4w9WgXcQ", embedPort.lastTrailerKey)
        assertEquals("https://www.youtube.com/embed/dQw4w9WgXcQ?autoplay=1&enablejsapi=1", trailerSession.activeEmbedUrl)
        session.close()
        trailerSession.close()
    }

    private class FakeVodProvider(private val rows: List<VodRawCandidate>) : VodProviderPort {
        override suspend fun lookup(tier: VodTier, media: VodMediaIdentity, configuration: VodConfiguration): List<VodRawCandidate> =
            if (tier == VodTier.DirectHttp) rows else emptyList()

        override suspend fun hasDebridCredentials(configuration: VodConfiguration) = false
        override suspend fun hasDebridPremium(configuration: VodConfiguration) = false
        override fun canonicalHost(rawUrl: String) = rawUrl.substringAfter("://").substringBefore('/').lowercase()
        override fun directStream(candidate: VodCandidate, configuration: VodConfiguration) =
            VodResolvedStream(StreamSource(candidate.raw.url), canonicalHost(candidate.raw.url))

        override suspend fun resolveDebrid(candidate: VodCandidate, configuration: VodConfiguration): VodResolvedStream? = null
    }

    private class FakeEmbedPort : EmbedPlayerPort {
        var lastEmbedUrl: String? = null
        var lastTrailerKey: String? = null
        override fun openEmbed(url: String, title: String, servers: List<WebServer>, activeServerId: String) {
            lastEmbedUrl = url
        }
        override fun openTrailer(ytKey: String, title: String) {
            lastTrailerKey = ytKey
        }
        override fun close() = Unit
    }

    private class FakeVideoEngine : VideoEngine, TrackSelection {
        val played = mutableListOf<String>()
        private var aspect = AspectRatioMode.Contain
        override fun play(source: StreamSource) { played.add(source.url) }
        override fun pause() = Unit
        override fun resume() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun positionMs() = 0L
        override fun durationMs() = 120_000L
        override val isPlaying = true
        override fun stop() = Unit
        override fun close() = Unit
        override fun tracks() = listOf(AspectRatioMode.trackGroup(aspect))
        override fun choose(track: TrackOption) {
            if (track.kind == TrackKind.AspectRatio) {
                aspect = AspectRatioMode.fromId(track.id) ?: aspect
            }
        }
    }

    private class FakeNavigation : PlayerNavigation {
        override fun openWebPlayer(server: WebServer) = Unit
        override fun nextEpisode(episode: Episode) = Unit
        override fun exit() = Unit
    }
}
