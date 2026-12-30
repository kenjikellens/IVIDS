package com.kenjigames.ivids.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    private val embedBridge: DesktopEmbedBridge = DesktopEmbedBridge(),
    private val onWatchRecorded: () -> Unit = {},
    private val nextEpisodeLookup: (suspend () -> Episode?)? = null,
    private val onNextEpisode: (Episode) -> Unit = {},
    private val onExit: () -> Unit = {}
) {
    /** Composes the full Desktop VOD playback experience inside the caller's window. */
    @Composable
    fun Content() {
        val scope = rememberCoroutineScope()
        val provider = remember(apiKey) { NetworkVodProvider(tokenProvider = { apiKey }) }
        val subtitlesClient = remember { OpenSubtitlesClient() }
        val streamProbe = remember { StreamProbe() }
        val cooldown = remember { VodCooldownPolicy(System::currentTimeMillis, VodHttpDateParser::parse) }

        val navigation = remember(onExit, onNextEpisode) {
            object : PlayerNavigation {
                override fun openWebPlayer(server: WebServer) {
                    val url = EmbedUrlBuilder.buildEmbedUrl(
                        tmdbId = media.tmdbId,
                        mediaType = media.mediaType,
                        season = media.season,
                        episode = media.episode,
                        serverId = server.id,
                        servers = settings.playerProviders
                    ) ?: return
                    embedBridge.openEmbed(
                        url = url,
                        title = title,
                        servers = settings.playerProviders.map { WebServer(it.id, it.name) },
                        activeServerId = server.id
                    )
                }

                override fun nextEpisode(episode: Episode) = onNextEpisode(episode)
                override fun exit() = onExit()
            }
        }

        val resolver = remember(media, settings, apiKey, ownerId) {
            val configuration = VodConfiguration(ownerId.ifBlank { Profile.GUEST_ID }, settings, apiKey.isNotBlank())
            VodResolver(configuration, media, provider, cooldown) { true }
        }

        var activeSession: PlayerSession? = null
        val engine = remember(resolver) {
            DesktopVideoEngine(
                onReady = { activeSession?.ready() },
                onError = { reason -> activeSession?.failed(reason) },
                i18n = i18n
            )
        }
        val session = remember(resolver, engine) {
            PlayerSession(
                title = title,
                vodResolver = resolver,
                next = next,
                navigation = navigation,
                scope = scope,
                subtitlesClient = subtitlesClient,
                embedPort = embedBridge,
                streamProbe = streamProbe,
                cooldownPolicy = cooldown,
                onWatchRecorded = onWatchRecorded,
                nextEpisodeLookup = nextEpisodeLookup,
                i18n = i18n
            ).also { activeSession = it }
        }
        val screen = remember(session, engine) {
            PlayerScreen(session, engine, mobile = false, accent = parseAccent(settings.accentColor), i18n = i18n)
        }

        var initialized by remember { mutableStateOf(false) }

        DisposableEffect(session, engine) {
            onDispose {
                session.close()
                engine.close()
                provider.close()
                subtitlesClient.close()
                streamProbe.close()
            }
        }

        LaunchedEffect(session) {
            engine.initialize()
            session.start(engine)
            initialized = true
        }

        if (initialized) {
            screen.Content {
                if (session.mode == PlaybackMode.Embed || session.mode == PlaybackMode.Trailer) {
                    DesktopEmbedPlaceholder(
                        serverName = session.currentServer,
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

    /** Displays status inside the Compose surface while an external browser/Electron embed plays. */
    @Composable
    private fun DesktopEmbedPlaceholder(serverName: String, i18n: I18nCatalog?) {
        Box(
            Modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Text(
                    serverName.ifBlank { i18n?.text("player.selectServer", "Select Server") ?: "Select Server" },
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    i18n?.format("player.tryingVia", "Trying via {source}...", "source" to serverName)
                        ?: "Trying via $serverName...",
                    color = Color(0xffbcbcbc),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    /** Parses a hex profile accent color string into a Compose [Color]. */
    private fun parseAccent(hex: String): Color {
        val parsed = hex.removePrefix("#").toIntOrNull(16) ?: 0x46d369
        return Color(parsed or 0xff000000.toInt())
    }
}
