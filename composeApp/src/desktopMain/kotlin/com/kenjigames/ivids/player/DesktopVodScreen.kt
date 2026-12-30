package com.kenjigames.ivids.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.player.vod.NetworkVodProvider
import com.kenjigames.ivids.player.vod.StreamProbe
import com.kenjigames.ivids.player.vod.VodConfiguration
import com.kenjigames.ivids.player.vod.VodCooldownPolicy
import com.kenjigames.ivids.player.vod.VodHttpDateParser
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import com.kenjigames.ivids.player.vod.VodResolver

/**
 * In-process Desktop Compose VOD host combining [VodResolver], [PlayerSession], [PlayerScreen],
 * [DesktopVideoEngine], [OpenSubtitlesClient], and [DesktopEmbedBridge].
 */
internal class DesktopVodScreen(
    private val media: VodMediaIdentity,
    private val title: String,
    private val settings: ProfileSettings,
    private val apiKey: String,
    private val next: Episode? = null,
    private val ownerId: String = Profile.GUEST_ID,
    private val i18n: I18nCatalog? = null,
    private val embedBridge: DesktopEmbedBridge? = null,
    private val onWatchRecorded: () -> Unit = {},
    private val nextEpisodeLookup: (suspend () -> Episode?)? = null,
    private val onNextEpisode: (Episode) -> Unit = {},
    private val onExit: () -> Unit = {},
    private val providerFactory: (String) -> NetworkVodProvider = { key -> NetworkVodProvider(tokenProvider = { key }) },
    private val subtitlesFactory: () -> OpenSubtitlesClient = { OpenSubtitlesClient() },
    private val probeFactory: () -> StreamProbe = { StreamProbe() },
    private val initializeEngine: suspend (DesktopVideoEngine) -> Boolean = { it.initialize() },
    private val webViewFactory: () -> DesktopEmbedWebView = { DesktopEmbedWebView() }
) {
    /** Holds the active [PlayerSession] bound to a matching [DesktopVideoEngine] instance. */
    private class SessionSlot {
        var current: PlayerSession? = null
    }

    /** Composes the full Desktop VOD playback experience inside the caller's window. */
    @Composable
    fun Content() {
        val scope = rememberCoroutineScope()
        val provider = remember(apiKey) { providerFactory(apiKey) }
        val subtitlesClient = remember { subtitlesFactory() }
        val streamProbe = remember { probeFactory() }
        val cooldown = remember { VodCooldownPolicy(System::currentTimeMillis, VodHttpDateParser::parse) }
        val embedWebView = remember { webViewFactory() }
        val activeEmbedBridge = remember(embedBridge, embedWebView) {
            embedBridge ?: DesktopEmbedBridge(
                onHostEmbed = { url, _ -> embedWebView.load(url) },
                onHostTrailer = { url, _ -> embedWebView.load(url) },
                onHostClose = { embedWebView.close() }
            )
        }

        DisposableEffect(provider) { onDispose { provider.close() } }
        DisposableEffect(subtitlesClient) { onDispose { subtitlesClient.close() } }
        DisposableEffect(streamProbe) { onDispose { streamProbe.close() } }

        val navigation = remember(media, title, settings, activeEmbedBridge, onExit, onNextEpisode) {
            object : PlayerNavigation {
                /** Hands off playback to the Desktop embed bridge for [server]. */
                override fun openWebPlayer(server: WebServer) {
                    val url = EmbedUrlBuilder.buildEmbedUrl(
                        tmdbId = media.tmdbId,
                        mediaType = media.mediaType,
                        season = media.season,
                        episode = media.episode,
                        serverId = server.id,
                        servers = settings.playerProviders
                    ) ?: return
                    activeEmbedBridge.openEmbed(
                        url = url,
                        title = title,
                        servers = settings.playerProviders.map { WebServer(it.id, it.name) },
                        activeServerId = server.id
                    )
                }

                /** Advances playback to the next [episode]. */
                override fun nextEpisode(episode: Episode) = onNextEpisode(episode)

                /** Exits the Desktop VOD screen back to the catalog. */
                override fun exit() = onExit()
            }
        }

        val resolver = remember(media, settings, apiKey, ownerId, provider, cooldown) {
            val configuration = VodConfiguration(ownerId.ifBlank { Profile.GUEST_ID }, settings, apiKey.isNotBlank())
            VodResolver(configuration, media, provider, cooldown) { true }
        }

        val sessionSlot = remember(resolver) { SessionSlot() }
        val engine = remember(resolver, streamProbe) {
            DesktopVideoEngine(
                onReady = { sessionSlot.current?.ready() },
                onError = { reason -> sessionSlot.current?.failed(reason) },
                onHttpFailure = { reason, status, retryAfter ->
                    sessionSlot.current?.failed(reason, status, retryAfter)
                },
                streamProbe = streamProbe,
                i18n = i18n
            )
        }
        val session = remember(resolver, engine, navigation, subtitlesClient, streamProbe, activeEmbedBridge) {
            PlayerSession(
                title = title,
                vodResolver = resolver,
                next = next,
                navigation = navigation,
                scope = scope,
                subtitlesClient = subtitlesClient,
                embedPort = activeEmbedBridge,
                streamProbe = streamProbe,
                cooldownPolicy = cooldown,
                onWatchRecorded = onWatchRecorded,
                nextEpisodeLookup = nextEpisodeLookup,
                i18n = i18n
            ).also { sessionSlot.current = it }
        }
        val screen = remember(session, engine) {
            PlayerScreen(session, engine, mobile = false, accent = parseAccent(settings.accentColor), i18n = i18n)
        }

        var initialized by remember(session) { mutableStateOf(false) }

        DisposableEffect(session, engine) {
            onDispose {
                session.close()
                engine.close()
            }
        }

        LaunchedEffect(session) {
            initializeEngine(engine)
            session.start(engine)
            initialized = true
        }

        if (initialized) {
            screen.Content {
                if (session.mode == PlaybackMode.Embed || session.mode == PlaybackMode.Trailer) {
                    embedWebView.Content(
                        serverName = session.currentServer,
                        activeUrl = session.activeEmbedUrl ?: activeEmbedBridge.activeEmbedUrl,
                        i18n = i18n
                    )
                } else {
                    DesktopVideoSurface(engine)
                }
            }
        } else {
            DesktopVideoSurface(engine, loading = true)
        }
    }

    /** Parses a hex profile accent color string into a Compose [Color]. */
    private fun parseAccent(hex: String): Color {
        val parsed = hex.removePrefix("#").toIntOrNull(16) ?: 0x46d369
        return Color(parsed or 0xff000000.toInt())
    }
}
