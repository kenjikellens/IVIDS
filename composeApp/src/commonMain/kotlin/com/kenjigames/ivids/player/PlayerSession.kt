package com.kenjigames.ivids.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.player.vod.StreamProbe
import com.kenjigames.ivids.player.vod.VodAttempt
import com.kenjigames.ivids.player.vod.VodCandidate
import com.kenjigames.ivids.player.vod.VodCooldownPolicy
import com.kenjigames.ivids.player.vod.VodNext
import com.kenjigames.ivids.player.vod.VodPlaybackPlan
import com.kenjigames.ivids.player.vod.VodResolver
import com.kenjigames.ivids.player.vod.VodRetrySession
import com.kenjigames.ivids.player.vod.VodTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Identifies a third-party embed server endpoint. */
data class WebServer(val id: String, val name: String)

/** Identifies a television episode for next-episode navigation. */
data class Episode(val season: Int, val episode: Int) {
    val label get() = "S$season E$episode"
}

/** Identifies the active presentation mode of the player screen. */
enum class PlaybackMode { Native, Embed, Trailer, Live }

/** Represents one selectable server or candidate entry in the Select Server menu. */
sealed interface ServerMenuItem {
    val id: String
    val label: String
    val active: Boolean
    val subtitle: String?

    /** Represents a numbered candidate stream from a queue or resolved VOD tier. */
    data class StreamCandidate(
        override val id: String,
        override val label: String,
        override val active: Boolean,
        override val subtitle: String? = null,
        val queueIndex: Int = -1,
        val tierWireId: String? = null,
        val candidateIndex: Int = -1
    ) : ServerMenuItem

    /** Represents an unresolved VOD tier that resolves lazily when selected. */
    data class TierTrigger(
        override val id: String,
        override val label: String,
        override val active: Boolean,
        override val subtitle: String? = null,
        val tierWireId: String
    ) : ServerMenuItem

    /** Represents an embedded web server option. */
    data class EmbedServer(
        override val id: String,
        override val label: String,
        override val active: Boolean,
        override val subtitle: String? = null,
        val serverId: String,
        val queueIndex: Int = -1
    ) : ServerMenuItem
}

/** Host navigation callbacks triggered when leaving native playback or advancing episodes. */
interface PlayerNavigation {
    /** Hands off playback to the embedded web player for [server]. */
    fun openWebPlayer(server: WebServer)

    /** Returns to the active web player overlay after dismissing native options. */
    fun returnToWebPlayer() = Unit

    /** Notifies the host that native playback is taking over from an embed overlay. */
    fun startNativePlayback() = Unit

    /** Navigates to the next [episode] in the series. */
    fun nextEpisode(episode: Episode)

    /** Exits the player screen back to the originating view. */
    fun exit()
}

/** One session owns the playback queue or VOD tier plan. Engine callbacks and UI events run on the UI thread. */
class PlayerSession(
    val title: String,
    sources: List<StreamSource>,
    val servers: List<WebServer>,
    val next: Episode?,
    private val navigation: PlayerNavigation,
    private val scope: CoroutineScope,
    private val reload: suspend () -> List<StreamSource> = { emptyList() },
    private val directWebFallback: ((StreamSource?) -> Boolean)? = null,
    private val i18n: I18nCatalog? = null,
    initialMode: PlaybackMode = PlaybackMode.Native
) {
    private val selection = SourceSelection(sources)
    private val initialOrder = sources.map(StreamSource::url)
    private var active: PlaybackStep.Attempt? = null
    private var lookup: Job? = null

    /** User interaction identity is separate from network/engine callbacks and HUD updates. */
    internal var interactionRevision = 0L
        private set

    /** Advances [interactionRevision] to mark an explicit user action. */
    internal fun noteInteraction() { interactionRevision++ }

    private var lookupRevision = 0L
    private var subtitleRequestRevision = 0L
    private var startup: Job? = null
    private var subtitleJob: Job? = null
    private var vodJob: Job? = null
    private var closed = false
    private var webOverlay = false
    private var failedDirectSource by mutableStateOf<StreamSource?>(null)

    private var vodResolver: VodResolver? = null
    private var vodRetry: VodRetrySession? = null
    private var vodPlan: VodPlaybackPlan? = null
    private var activeVodAttempt: VodAttempt? = null
    private var subtitlesClient: SubtitleClientPort? = null
    private var embedPort: EmbedPlayerPort? = null
    private var streamProbe: StreamProbe? = null
    private var cooldownPolicy: VodCooldownPolicy? = null
    private var onWatchRecorded: (() -> Unit)? = null
    private var nextEpisodeLookup: (suspend () -> Episode?)? = null
    private var watchRecorded = false

    /** Binds a failed manual Desktop VOD selection to its exact recovery action. */
    class DirectWebChoice internal constructor(internal val source: StreamSource, internal val interaction: Long) {
        /** Compares two [DirectWebChoice] instances by their bound source and interaction revision. */
        override fun equals(other: Any?): Boolean =
            other is DirectWebChoice && source == other.source && interaction == other.interaction

        /** Computes a hash code from [source] and [interaction]. */
        override fun hashCode(): Int = 31 * source.hashCode() + interaction.hashCode()
    }

    val directWebChoice: DirectWebChoice?
        get() = failedDirectSource?.takeIf {
            !closed && directWebFallback != null && error != null && menu == Menu.Servers
        }?.let { DirectWebChoice(it, interactionRevision) }

    private lateinit var engine: VideoEngine

    var mode by mutableStateOf(initialMode)
        private set
    var activeEmbedUrl by mutableStateOf<String?>(null)
        private set
    var activeEmbedServerId by mutableStateOf<String?>(null)
        private set
    var nextEpisode by mutableStateOf(next)
        private set
    var sourceCount by mutableStateOf(selection.size)
        private set
    var currentServer by mutableStateOf("")
        private set
    var loading by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var rateLimitSeconds by mutableStateOf<Long?>(null)
        private set
    var menu by mutableStateOf<Menu?>(null)
        private set
    var focusedServer by mutableStateOf(0)
        private set

    var tracks by mutableStateOf<List<TrackGroup>>(emptyList())
        private set
    var category by mutableStateOf<TrackKind?>(null)
        private set
    var externalSubtitles by mutableStateOf<List<ExternalSubtitle>>(emptyList())
        private set
    var activeExternalSubtitleId by mutableStateOf("off")
        private set
    var activeSubtitleCues by mutableStateOf<List<SubtitleCue>>(emptyList())
        private set
    var subtitleStatus by mutableStateOf<String?>(null)
        private set

    private var activeVodTier by mutableStateOf<VodTier?>(null)
    private var activeVodIndex by mutableStateOf(-1)
    private var vodTierRevision by mutableStateOf(0)

    /** Identifies which Stream Options submenu is currently displayed. */
    enum class Menu { Options, Servers, Tracks }

    /** Creates a self-contained VOD session driven by [vodResolver], [SubtitleClientPort], and [EmbedPlayerPort]. */
    internal constructor(
        title: String,
        vodResolver: VodResolver,
        next: Episode?,
        navigation: PlayerNavigation,
        scope: CoroutineScope,
        subtitlesClient: SubtitleClientPort? = null,
        embedPort: EmbedPlayerPort? = null,
        streamProbe: StreamProbe? = null,
        cooldownPolicy: VodCooldownPolicy? = null,
        onWatchRecorded: () -> Unit = {},
        nextEpisodeLookup: (suspend () -> Episode?)? = null,
        i18n: I18nCatalog? = null
    ) : this(
        title = title,
        sources = emptyList(),
        servers = vodResolver.configuration.servers.map { WebServer(it.id, it.name) },
        next = next,
        navigation = navigation,
        scope = scope,
        i18n = i18n,
        initialMode = PlaybackMode.Native
    ) {
        this.vodResolver = vodResolver
        this.subtitlesClient = subtitlesClient
        this.embedPort = embedPort
        this.streamProbe = streamProbe
        this.cooldownPolicy = cooldownPolicy
        this.onWatchRecorded = onWatchRecorded
        this.nextEpisodeLookup = nextEpisodeLookup
    }

    /** Returns true when this session runs through [VodResolver] and [VodRetrySession]. */
    val isVodMode: Boolean get() = vodResolver != null

    /** Opens the chosen stream, launches VOD tier resolution, or restores a web overlay. */
    fun start(video: VideoEngine, initialIndex: Int = 0, currentWebServer: WebServer? = null, manual: Boolean = false) {
        check(!closed && !::engine.isInitialized)
        engine = video
        val resolver = vodResolver
        if (resolver != null) {
            startVodResolution(resolver)
            return
        }
        if (currentWebServer != null) {
            webOverlay = true
            currentServer = currentWebServer.name
            focusedServer = sourceCount + servers.indexOf(currentWebServer)
            openOptions()
        } else {
            val preferred = initialOrder.getOrNull(initialIndex)?.let(selection::indexOf) ?: -1
            advance(if (manual && preferred >= 0) selection.select(preferred + 1) else selection.start(preferred))
        }
    }

    /** Starts a YouTube trailer playback session inside [PlaybackMode.Trailer]. */
    fun startTrailer(video: VideoEngine, ytKey: String) {
        check(!closed && !::engine.isInitialized)
        engine = video
        mode = PlaybackMode.Trailer
        loading = null
        error = null
        val url = EmbedUrlBuilder.buildTrailerUrl(ytKey)
        if (url == null) {
            error = text("error.contentLoadFailed", "Failed to load content.")
            return
        }
        activeEmbedUrl = url
        embedPort?.openTrailer(ytKey, title)
    }

    /** Resolves VOD tiers, subtitles, and next episode metadata concurrently on [scope]. */
    private fun startVodResolution(resolver: VodResolver) {
        if (!watchRecorded) {
            watchRecorded = true
            onWatchRecorded?.invoke()
        }
        nextEpisodeLookup?.let { lookupFn ->
            scope.launch {
                val found = try {
                    lookupFn()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (!closed && found != null) nextEpisode = found
            }
        }
        val subClient = subtitlesClient
        if (subClient != null && resolver.media.imdbId.isNotBlank()) {
            scope.launch {
                val subs = try {
                    subClient.fetch(resolver.media)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                if (!closed && subs.isNotEmpty()) {
                    externalSubtitles = subs
                    updateTracks()
                }
            }
        }
        vodJob?.cancel()
        vodJob = scope.launch {
            val plan = resolver.resolveInitial { tier ->
                loading = formatTrying(tierDisplayName(tier))
            }
            if (closed) return@launch
            vodPlan = plan
            val retrySession = VodRetrySession(resolver, plan)
            vodRetry = retrySession
            vodTierRevision++
            handleVodNext(retrySession.start())
        }
    }

    /** Opens the top-level Stream Options drawer or modal. */
    fun openOptions() {
        noteInteraction()
        updateTracks()
        menu = Menu.Options
    }

    /** Opens the Select Server submenu. */
    fun openServers() {
        noteInteraction()
        category = null
        menu = Menu.Servers
    }

    /** Opens the track selection submenu for [kind]. */
    fun openTracks(kind: TrackKind) {
        noteInteraction()
        category = kind
        menu = Menu.Tracks
    }

    /** Applies a selected [option] across engine tracks, VOD quality candidates, or Stremio subtitles. */
    fun chooseTrack(option: TrackOption) {
        noteInteraction()
        if (option.kind == TrackKind.Quality && option.id.startsWith("vod-res:")) {
            val parts = option.id.split(':')
            val tier = VodTier.fromWire(parts.getOrNull(1).orEmpty())
            val idx = parts.getOrNull(2)?.toIntOrNull()
            if (tier != null && idx != null) selectVodCandidate(tier, idx)
            return
        }
        if (option.kind == TrackKind.Subtitles) {
            if (option.id == "off") {
                disableExternalSubtitles()
                (engine as? TrackSelection)?.choose(option)
                updateTracks()
                return
            }
            if (option.id.startsWith("stremio:")) {
                val targetId = option.id.removePrefix("stremio:")
                val sub = externalSubtitles.firstOrNull { it.id == targetId } ?: return
                activateExternalSubtitle(sub)
                return
            }
            disableExternalSubtitles()
            (engine as? TrackSelection)?.choose(option)
            updateTracks()
            return
        }
        (engine as? TrackSelection)?.choose(option)
        updateTracks()
    }

    /** Downloads and parses [sub] into [activeSubtitleCues], preserving the previous valid track on failure. */
    private fun activateExternalSubtitle(sub: ExternalSubtitle) {
        val client = subtitlesClient ?: return
        subtitleJob?.cancel()
        val requestId = ++subtitleRequestRevision
        subtitleStatus = null
        val previousId = activeExternalSubtitleId
        val previousCues = activeSubtitleCues
        subtitleJob = scope.launch {
            val cues = try {
                client.fetchCues(sub)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            if (closed || requestId != subtitleRequestRevision) return@launch
            if (cues.isEmpty()) {
                activeExternalSubtitleId = previousId
                activeSubtitleCues = previousCues
                subtitleStatus = text("error.contentLoadFailed", "Failed to load content.")
                updateTracks()
                return@launch
            }
            activeExternalSubtitleId = "stremio:${sub.id}"
            activeSubtitleCues = cues
            subtitleStatus = null
            (engine as? TrackSelection)?.choose(
                TrackOption(TrackKind.Subtitles, "off", text("livetv.off", "Off"), active = true)
            )
            updateTracks()
        }
    }

    /** Cancels active external subtitle downloads, clears rendered cues, and resets subtitle errors. */
    private fun disableExternalSubtitles() {
        subtitleRequestRevision++
        subtitleJob?.cancel()
        subtitleJob = null
        activeExternalSubtitleId = "off"
        activeSubtitleCues = emptyList()
        subtitleStatus = null
    }

    /** Recomputes available [tracks] from the active engine, VOD candidates, and Stremio subtitles. */
    private fun updateTracks() {
        val engineTracks = (engine as? TrackSelection)?.tracks().orEmpty()
        val result = mutableListOf<TrackGroup>()

        val qualityGroup = buildQualityGroup(engineTracks.firstOrNull { it.kind == TrackKind.Quality })
        if (qualityGroup != null) result.add(qualityGroup)

        val subGroup = buildSubtitlesGroup(engineTracks.firstOrNull { it.kind == TrackKind.Subtitles })
        if (subGroup != null) result.add(subGroup)

        engineTracks.firstOrNull { it.kind == TrackKind.Audio }?.let(result::add)
        engineTracks.firstOrNull { it.kind == TrackKind.AspectRatio }?.let(result::add)

        tracks = result
        if (menu == Menu.Tracks && tracks.none { it.kind == category }) menu = Menu.Options
    }

    /** Builds the [TrackKind.Quality] group from HLS levels or resolution-tagged VOD candidates. */
    private fun buildQualityGroup(engineQuality: TrackGroup?): TrackGroup? {
        if (mode == PlaybackMode.Embed || mode == PlaybackMode.Trailer) return null
        if (engineQuality != null && engineQuality.options.size > 2) return engineQuality
        val tier = activeVodTier
        val retry = vodRetry
        if (tier != null && retry != null) {
            val candidates = retry.candidates(tier)
            if (candidates.isNotEmpty()) {
                val byRes = linkedMapOf<String, Int>()
                candidates.forEachIndexed { idx, candidate ->
                    val label = "${candidate.label} ${candidate.raw.title} ${candidate.raw.description}"
                    val match = resolutionPattern.find(label) ?: return@forEachIndexed
                    val normalized = match.groupValues[1].uppercase().let { if (it == "4K") "4K" else it.lowercase() }
                    if (!byRes.containsKey(normalized) || idx == activeVodIndex) {
                        byRes[normalized] = idx
                    }
                }
                if (byRes.isNotEmpty()) {
                    val options = byRes.entries
                        .sortedBy { (res, _) -> resolutionOrder.indexOf(res).let { if (it == -1) 99 else it } }
                        .map { (res, idx) ->
                            TrackOption(
                                kind = TrackKind.Quality,
                                id = "vod-res:${tier.wireId}:$idx",
                                label = res,
                                active = idx == activeVodIndex
                            )
                        }
                    return TrackGroup(TrackKind.Quality, options)
                }
            }
        }
        return engineQuality
    }

    /** Merges Off, native decoder tracks, and Stremio OpenSubtitles into [TrackKind.Subtitles]. */
    private fun buildSubtitlesGroup(engineSubtitles: TrackGroup?): TrackGroup? {
        if (mode == PlaybackMode.Embed || mode == PlaybackMode.Trailer) return null
        val engineNonOff = engineSubtitles?.options.orEmpty().filter { it.id != "off" }
        val ext = externalSubtitles
        if (!isVodMode && engineNonOff.isEmpty() && ext.isEmpty()) return null
        val externalActive = activeExternalSubtitleId.startsWith("stremio:")
        val engineActive = !externalActive && engineNonOff.any { it.active }
        val offOption = TrackOption(
            kind = TrackKind.Subtitles,
            id = "off",
            label = text("livetv.off", "Off"),
            active = !externalActive && !engineActive
        )
        val normalizedEngine = engineNonOff.map { opt ->
            if (externalActive) opt.copy(active = false) else opt
        }
        val externalOptions = ext.map { sub ->
            val optId = "stremio:${sub.id}"
            TrackOption(
                kind = TrackKind.Subtitles,
                id = optId,
                label = sub.label,
                active = activeExternalSubtitleId == optId
            )
        }
        return TrackGroup(TrackKind.Subtitles, listOf(offOption) + normalizedEngine + externalOptions)
    }

    /** Builds the Select Server menu rows for either VOD tier mode or legacy queue mode. */
    fun serverMenuItems(): List<ServerMenuItem> {
        val resolver = vodResolver
        val retry = vodRetry
        val plan = vodPlan
        if (resolver != null && retry != null && plan != null) {
            val unusedRevision = vodTierRevision
            if (unusedRevision < 0) return emptyList()
            val items = mutableListOf<ServerMenuItem>()
            for (tier in plan.order) {
                if (tier == VodTier.Embed) {
                    resolver.configuration.servers.forEach { srv ->
                        items.add(
                            ServerMenuItem.EmbedServer(
                                id = "srv:${srv.id}",
                                label = cleanParenLabel(srv.name),
                                active = mode == PlaybackMode.Embed && activeEmbedServerId == srv.id,
                                serverId = srv.id
                            )
                        )
                    }
                } else {
                    val candidates = retry.candidates(tier)
                    val tierLabel = cleanParenLabel(tierDisplayName(tier))
                    if (candidates.isNotEmpty()) {
                        candidates.forEachIndexed { idx, candidate ->
                            val host = resolverHost(resolver, candidate)
                            val cool = cooldownPolicy?.remaining(host) ?: 0L
                            val sub = if (cool > 0L) "${cool}s" else candidate.label
                            items.add(
                                ServerMenuItem.StreamCandidate(
                                    id = "tier:${tier.wireId}:$idx",
                                    label = "$tierLabel #${idx + 1}",
                                    active = mode == PlaybackMode.Native && activeVodTier == tier && activeVodIndex == idx,
                                    subtitle = sub,
                                    tierWireId = tier.wireId,
                                    candidateIndex = idx
                                )
                            )
                        }
                    } else {
                        items.add(
                            ServerMenuItem.TierTrigger(
                                id = "tier:${tier.wireId}",
                                label = tierLabel,
                                active = mode == PlaybackMode.Native && activeVodTier == tier,
                                tierWireId = tier.wireId
                            )
                        )
                    }
                }
            }
            return items
        }

        val list = mutableListOf<ServerMenuItem>()
        for (idx in 0 until sourceCount) {
            val name = "HTTP ${idx + 1}"
            list.add(
                ServerMenuItem.StreamCandidate(
                    id = "http:$idx",
                    label = name,
                    active = name == currentServer,
                    queueIndex = idx
                )
            )
        }
        servers.forEachIndexed { idx, srv ->
            list.add(
                ServerMenuItem.EmbedServer(
                    id = "web:${srv.id}",
                    label = srv.name,
                    active = srv.name == currentServer,
                    serverId = srv.id,
                    queueIndex = sourceCount + idx
                )
            )
        }
        return list
    }

    /** Executes selection of a [ServerMenuItem] from [StreamOptions]. */
    fun selectServerItem(item: ServerMenuItem) {
        when (item) {
            is ServerMenuItem.StreamCandidate -> {
                val tier = item.tierWireId?.let(VodTier::fromWire)
                if (tier != null) selectVodCandidate(tier, item.candidateIndex)
                else select(item.queueIndex)
            }
            is ServerMenuItem.TierTrigger -> VodTier.fromWire(item.tierWireId)?.let(::triggerVodTier)
            is ServerMenuItem.EmbedServer -> {
                if (vodRetry != null) selectEmbedServer(item.serverId)
                else select(item.queueIndex)
            }
        }
    }

    /** Steps back one menu level or exits playback when at the player root. */
    fun back() {
        noteInteraction()
        when (menu) {
            Menu.Servers, Menu.Tracks -> menu = Menu.Options
            Menu.Options -> {
                menu = null
                if (webOverlay) navigation.returnToWebPlayer()
            }
            null -> navigation.exit()
        }
    }

    /** The live drawer may be dismissed directly by a tap on the video outside it. */
    fun dismissLiveOptions() {
        if (!closed && !webOverlay && menu != null) {
            noteInteraction()
            menu = null
        }
    }

    /** Selects queue source or embed index [index] manually in queue mode. */
    fun select(index: Int) {
        if (closed || index !in 0 until sourceCount + servers.size) return
        noteInteraction()
        lookupRevision++
        lookup?.cancel()
        startup?.cancel()
        focusedServer = index
        failedDirectSource = null
        error = null
        rateLimitSeconds = null
        if (index < sourceCount) {
            if (webOverlay) {
                webOverlay = false
                navigation.startNativePlayback()
            }
            advance(selection.select(index + 1))
        } else {
            openWeb(servers[index - sourceCount])
        }
    }

    /** Manually triggers lazy resolution and automatic retry within [tier]. */
    internal fun triggerVodTier(tier: VodTier) {
        val retry = vodRetry ?: return
        if (closed) return
        noteInteraction()
        startup?.cancel()
        vodJob?.cancel()
        error = null
        rateLimitSeconds = null
        loading = formatTrying(tierDisplayName(tier))
        vodJob = scope.launch {
            val nextStep = retry.triggerTier(tier)
            if (!closed) {
                vodTierRevision++
                handleVodNext(nextStep)
            }
        }
    }

    /** Manually selects candidate [index] inside [tier] without automatic fallback on failure. */
    internal fun selectVodCandidate(tier: VodTier, index: Int) {
        val retry = vodRetry ?: return
        if (closed) return
        noteInteraction()
        startup?.cancel()
        vodJob?.cancel()
        error = null
        rateLimitSeconds = null
        loading = "${cleanParenLabel(tierDisplayName(tier))} #${index + 1}"
        vodJob = scope.launch {
            val nextStep = retry.select(tier, index)
            if (!closed) {
                vodTierRevision++
                handleVodNext(nextStep)
            }
        }
    }

    /** Switches VOD playback to embedded server [serverId]. */
    fun selectEmbedServer(serverId: String) {
        val retry = vodRetry ?: return
        if (closed) return
        noteInteraction()
        startup?.cancel()
        vodJob?.cancel()
        error = null
        rateLimitSeconds = null
        handleVodNext(retry.selectEmbed(serverId))
    }

    /** Explicit retry starts the same known queue or VOD route without changing the route. */
    fun retry() {
        if (closed || !::engine.isInitialized || error == null) return
        noteInteraction()
        lookupRevision++
        lookup?.cancel()
        startup?.cancel()
        error = null
        rateLimitSeconds = null
        failedDirectSource = null
        menu = null
        val resolver = vodResolver
        if (resolver != null) {
            startVodResolution(resolver)
        } else {
            advance(selection.start())
        }
    }

    /** Navigates to the next available episode when present. */
    fun nextEpisode() {
        nextEpisode?.let(navigation::nextEpisode)
    }

    /** Marks the active stream attempt as ready for playback and updates exposed tracks. */
    fun ready() {
        if (closed) return
        if (vodResolver != null) {
            if (activeVodAttempt == null) return
            startup?.cancel()
            loading = null
            error = null
            rateLimitSeconds = null
            updateTracks()
            return
        }
        if (active == null) return
        startup?.cancel()
        loading = null
        error = null
        rateLimitSeconds = null
        updateTracks()
    }

    /** Reports failure of the active stream attempt with optional HTTP [status] and [retryAfter] header. */
    fun failed(reason: String, status: Int?, retryAfter: String? = null) {
        if (closed) return
        if (vodResolver != null) {
            val attempt = activeVodAttempt ?: return
            activeVodAttempt = null
            startup?.cancel()
            val resolvedStatus = status ?: parseHttpStatus(reason)
            val retry = vodRetry ?: return
            vodJob?.cancel()
            vodJob = scope.launch {
                val nextStep = retry.failed(attempt, resolvedStatus, retryAfter)
                if (!closed) {
                    vodTierRevision++
                    handleVodNext(nextStep)
                }
            }
            return
        }
        val attempt = active ?: return
        val step = selection.failed(attempt, reason, reason == "HTTP 429" || status == 429) ?: return
        if (directWebFallback != null && step !is PlaybackStep.ChooseServer) {
            // A raw native decoder failure does not prove that the original proxied URL failed.
            // Preserve the exact web resolver order: hand the FIRST automatic failure back.
            active = null
            startup?.cancel()
            lookupRevision++
            lookup?.cancel()
            loading = null
            failedDirectSource = null
            engine.stop()
            if (!directWebFallback.invoke(null)) {
                error = reason
                openServers()
            }
            return
        }
        failedDirectSource = attempt.source.takeIf { step is PlaybackStep.ChooseServer && directWebFallback != null }
        advance(step)
    }

    /** Reports failure of the active stream attempt using a single [reason] string. */
    fun failed(reason: String) = failed(reason, parseHttpStatus(reason), null)

    /** Explicit manual recovery is bound to the exact failed source, never to a later selection. */
    fun useDirectWeb(choice: DirectWebChoice) {
        if (choice != directWebChoice || !::engine.isInitialized) return
        engine.stop()
        if (directWebFallback?.invoke(choice.source) == true) {
            noteInteraction()
            failedDirectSource = null
        }
    }

    /** Applies a [VodNext] state transition produced by [VodRetrySession]. */
    private fun handleVodNext(step: VodNext) {
        if (closed) return
        startup?.cancel()
        activeVodAttempt = null
        when (step) {
            is VodNext.Play -> playVodAttempt(step.attempt)
            is VodNext.Embed -> openVodEmbed(step.result.servers.map { WebServer(it.id, it.name) }, step.result.selected?.id)
            is VodNext.ManualFailure -> reportVodFailure(step.status, step.candidate)
            is VodNext.TierFailure -> reportVodFailure(step.status, null)
            VodNext.Stale -> Unit
        }
    }

    /** Probes (when configured) and starts native playback for [attempt]. */
    private fun playVodAttempt(attempt: VodAttempt) {
        if (mode == PlaybackMode.Embed) {
            embedPort?.close()
            activeEmbedUrl = null
            activeEmbedServerId = null
        }
        mode = PlaybackMode.Native
        activeVodAttempt = attempt
        activeVodTier = attempt.tier
        activeVodIndex = attempt.index
        val tierLabel = cleanParenLabel(tierDisplayName(attempt.tier))
        currentServer = "$tierLabel #${attempt.index + 1}"
        focusedServer = serverMenuItems().indexOfFirst {
            it is ServerMenuItem.StreamCandidate && it.tierWireId == attempt.tier.wireId && it.candidateIndex == attempt.index
        }.coerceAtLeast(0)
        loading = currentServer
        error = null
        rateLimitSeconds = null
        menu = null

        val probe = streamProbe
        if (probe == null) {
            beginNativeEnginePlayback(attempt)
        } else {
            startup = scope.launch {
                val probed = try {
                    probe.probe(attempt.stream.source.url, attempt.stream.source.headers)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (closed || activeVodAttempt !== attempt) return@launch
                if (probed == null || !probed.ok) {
                    failed("HTTP ${probed?.status ?: 0}", probed?.status, probed?.retryAfter)
                } else {
                    beginNativeEnginePlayback(attempt)
                }
            }
        }
    }

    /** Launches the 15-second startup guard and instructs [engine] to play [attempt]. */
    private fun beginNativeEnginePlayback(attempt: VodAttempt) {
        startup?.cancel()
        startup = scope.launch {
            delay(15_000)
            if (activeVodAttempt === attempt && loading != null) failed("Playback timeout")
        }
        engine.play(attempt.stream.source)
        updateTracks()
    }

    /** Transitions VOD playback to an embedded server via [embedPort] or [navigation]. */
    private fun openVodEmbed(embedServers: List<WebServer>, selectedId: String?) {
        val resolver = vodResolver ?: return
        val server = resolver.configuration.servers.firstOrNull { it.id == selectedId }
            ?: resolver.configuration.servers.firstOrNull()
        if (server == null) {
            engine.stop()
            loading = null
            error = text("error.contentLoadFailed", "Failed to load content.")
            openServers()
            return
        }
        engine.stop()
        activeVodTier = null
        activeVodIndex = -1
        currentServer = cleanParenLabel(server.name)
        activeEmbedServerId = server.id
        loading = null
        error = null
        rateLimitSeconds = null
        val url = EmbedUrlBuilder.buildFromSource(
            source = server,
            tmdbId = resolver.media.tmdbId,
            mediaType = resolver.media.mediaType,
            season = resolver.media.season,
            episode = resolver.media.episode
        )
        val port = embedPort
        if (port != null) {
            if (url == null) {
                error = text("error.contentLoadFailed", "Failed to load content.")
                openServers()
                return
            }
            mode = PlaybackMode.Embed
            activeEmbedUrl = url
            menu = null
            port.openEmbed(url, title, embedServers, server.id)
        } else {
            navigation.openWebPlayer(WebServer(server.id, server.name))
        }
    }

    /** Surfaces a localized failure message (including 429 cooldown seconds) in Select Server. */
    private fun reportVodFailure(status: Int?, candidate: VodCandidate?) {
        engine.stop()
        loading = null
        if (status == 429) {
            val host = candidate?.let { resolverHost(vodResolver, it) }.orEmpty()
            val secs = (cooldownPolicy?.remaining(host) ?: 0L).coerceAtLeast(1L)
            rateLimitSeconds = secs
            val statusMsg = i18n?.format("error.serverError", "Server error ({status}): Failed to load content.", "status" to "429")
                ?: "Server error (429): Failed to load content."
            val limitMsg = i18n?.format("login.errorRateLimit", "Too many attempts. Try again in {seconds}s.", "seconds" to secs.toString())
                ?: "Too many attempts. Try again in ${secs}s."
            error = "$statusMsg $limitMsg"
        } else {
            rateLimitSeconds = null
            error = if (status != null && status > 0) {
                i18n?.format("error.serverError", "Server error ({status}): Failed to load content.", "status" to status.toString())
                    ?: "HTTP $status"
            } else {
                text("error.contentLoadFailed", "Failed to load content.")
            }
        }
        openServers()
    }

    /** Advances queue-mode playback to the next [PlaybackStep]. */
    private fun advance(step: PlaybackStep) {
        if (closed) return
        startup?.cancel()
        active = null
        loading = null
        when (step) {
            is PlaybackStep.Attempt -> {
                active = step
                sourceCount = step.total
                focusedServer = step.number - 1
                currentServer = "HTTP ${step.number}"
                loading = "$currentServer of $sourceCount"
                startup = scope.launch {
                    delay(15_000)
                    if (active === step && loading != null) failed("Playback timeout")
                }
                engine.play(step.source)
            }
            is PlaybackStep.ChooseServer -> {
                engine.stop()
                error = step.reason
                openServers()
            }
            PlaybackStep.RefreshLinks -> {
                loading = text("player.loading", "Loading...")
                val revision = ++lookupRevision
                lookup = scope.launch {
                    val links = try {
                        reload()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (!closed && revision == lookupRevision) selection.refreshed(links)?.let(::advance)
                }
            }
            PlaybackStep.OpenWebPlayer -> {
                // Only Windows VOD opts in. Existing Live/Android sessions keep their original behavior.
                if (directWebFallback != null) {
                    engine.stop()
                    if (!directWebFallback.invoke(null)) {
                        error = text("error.contentLoadFailed", "No available streams")
                        openServers()
                    }
                    return
                }
                val server = servers.firstOrNull()
                if (server != null) openWeb(server)
                else {
                    engine.stop()
                    error = text("error.contentLoadFailed", "No available streams")
                }
            }
        }
    }

    /** Hands off playback to [server] in legacy queue mode. */
    private fun openWeb(server: WebServer) {
        active = null
        failedDirectSource = null
        engine.stop()
        currentServer = server.name
        focusedServer = sourceCount + servers.indexOf(server)
        loading = server.name
        navigation.openWebPlayer(server)
    }

    /** Stops playback, cancels pending jobs, and releases engine and embed resources. */
    fun close() {
        if (closed) return
        closed = true
        noteInteraction()
        lookupRevision++
        startup?.cancel()
        lookup?.cancel()
        subtitleJob?.cancel()
        vodJob?.cancel()
        vodRetry?.close()
        embedPort?.close()
        if (::engine.isInitialized) engine.close()
    }

    /** Resolves localized text for [key] with [fallback]. */
    private fun text(key: String, fallback: String): String = i18n?.text(key, fallback) ?: fallback

    /** Formats the localized loading indicator string for [source]. */
    private fun formatTrying(source: String): String =
        i18n?.format("player.tryingVia", "Trying via {source}...", "source" to cleanParenLabel(source))
            ?: "Trying via ${cleanParenLabel(source)}..."

    /** Maps a [VodTier] to its localized display label. */
    private fun tierDisplayName(tier: VodTier): String = when (tier) {
        VodTier.DirectHttp -> text("settings.tierDirectHttp", "Direct HTTP")
        VodTier.Debrid -> text("settings.tierDebridPrimary", "Real-Debrid")
        VodTier.Embed -> text("settings.tierEmbedServers", "Embed Servers")
    }

    /** Strips parenthetical suffixes such as `(Server 1)` from display labels. */
    private fun cleanParenLabel(value: String): String =
        value.replace(parenRegex, " ").trim()

    /** Extracts the lowercase host key for cooldown lookups from [candidate]. */
    private fun resolverHost(resolver: VodResolver?, candidate: VodCandidate): String {
        if (resolver == null) return ""
        val url = candidate.raw.url
        if (url.isBlank()) {
            return if (candidate.tier == VodTier.Debrid && !candidate.raw.providerReference.isNullOrBlank()) {
                "api.real-debrid.com"
            } else ""
        }
        return url.substringAfter("://", "").substringBefore('/').lowercase()
    }

    /** Extracts an HTTP 3-digit status code from an engine failure [reason]. */
    private fun parseHttpStatus(reason: String): Int? =
        httpStatusRegex.find(reason)?.groupValues?.get(1)?.toIntOrNull()

    /** Shared regex patterns and resolution sort order for [PlayerSession]. */
    private companion object {
        val parenRegex = Regex("""\s*\([^)]*\)\s*""")
        val httpStatusRegex = Regex("""\bHTTP\s+(\d{3})\b""", RegexOption.IGNORE_CASE)
        val resolutionPattern = Regex("""\b(2160p|4K|1080p|720p|480p|360p)\b""", RegexOption.IGNORE_CASE)
        val resolutionOrder = listOf("4K", "2160p", "1080p", "720p", "480p", "360p")
    }
}
