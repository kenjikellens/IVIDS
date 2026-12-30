package com.kenjigames.ivids.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.kenjigames.ivids.data.I18nCatalog

/** Describes an external subtitle resource eligible for Media3 [MediaItem.SubtitleConfiguration] sideloading. */
data class SubtitleSideloadEntry(
    val url: String,
    val mimeType: String = MimeTypes.APPLICATION_SUBRIP,
    val language: String = "und",
    val label: String = ""
)

/** Capability interface for engines that support attaching external subtitle tracks directly. */
interface SubtitleSideload {
    /** Sideloads [entries] onto the engine, rebinding the active media item when necessary. */
    fun sideloadSubtitles(entries: List<SubtitleSideloadEntry>)
}

/** The caller owns the surface. All engine operations and callbacks run on the main thread. */
@androidx.annotation.OptIn(UnstableApi::class)
class AndroidVideoEngine(
    context: Context,
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit,
    private val onFirstFrame: () -> Unit = {},
    private val onHttpFailure: ((reason: String, status: Int?, retryAfter: String?) -> Unit)? = null,
    private val i18n: I18nCatalog? = null
) : VideoEngine, TrackSelection, SubtitleSideload {
    private val player = ExoPlayer.Builder(context.applicationContext)
        .setLooper(Looper.getMainLooper())
        .build()
    private var closed = false
    private var listener: Player.Listener? = null
    private var attachedView: PlayerView? = null
    private var aspectRatio: AspectRatioMode = AspectRatioMode.Contain
    private var currentSource: StreamSource? = null
    private var sideloadedSubtitles: List<SubtitleSideloadEntry> = emptyList()

    /** Mutes player audio output for preview surfaces. */
    internal fun mute() {
        requireOpen()
        player.volume = 0f
    }

    /** Binds a raw rendering [surface] directly to ExoPlayer. */
    fun setVideoSurface(surface: Surface?) {
        requireOpen()
        player.setVideoSurface(surface)
    }

    /** Attaches [view] to ExoPlayer and synchronizes the active [AspectRatioMode]. */
    internal fun attach(view: PlayerView) {
        requireOpen()
        attachedView = view
        view.useController = false
        view.resizeMode = aspectRatio.toMedia3ResizeMode()
        view.player = player
    }

    /** Detaches the current [PlayerView] reference without closing the player. */
    internal fun detach(view: PlayerView) {
        if (attachedView === view) attachedView = null
        view.player = null
    }

    /** Starts native playback for [source] using scoped HTTP request headers and optional sideloaded subtitles. */
    override fun play(source: StreamSource) {
        requireOpen()
        val preservedSubs = sideloadedSubtitles
        stop()
        currentSource = source
        sideloadedSubtitles = preservedSubs
        prepareAndPlay(source, preservedSubs, resumePositionMs = 0L)
    }

    /** Attaches external [entries] as Media3 subtitle configurations on the active source. */
    override fun sideloadSubtitles(entries: List<SubtitleSideloadEntry>) {
        requireOpen()
        sideloadedSubtitles = entries
        val source = currentSource ?: return
        val resumePos = positionMs()
        prepareAndPlay(source, entries, resumePositionMs = resumePos)
    }

    /** Builds the Media3 [MediaItem] and starts playback from [resumePositionMs]. */
    private fun prepareAndPlay(
        source: StreamSource,
        subtitles: List<SubtitleSideloadEntry>,
        resumePositionMs: Long
    ) {
        listener?.let(player::removeListener)
        listener = null
        // A separate factory keeps headers scoped to this source, including HLS segments.
        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(source.headers.toMap())
        val itemBuilder = MediaItem.Builder().setUri(source.url)
        val path = source.url.substringBefore('?').substringBefore('#')
        if (path.endsWith(".m3u8", ignoreCase = true)) {
            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        if (subtitles.isNotEmpty()) {
            val configs = subtitles.map { sub ->
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                    .setMimeType(sub.mimeType)
                    .setLanguage(sub.language)
                    .setLabel(sub.label.ifBlank { sub.language.uppercase() })
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            }
            itemBuilder.setSubtitleConfigurations(configs)
        }
        val mediaSource = try {
            DefaultMediaSourceFactory(http).createMediaSource(itemBuilder.build())
        } catch (_: IllegalStateException) {
            onError("Unsupported media format")
            return
        } catch (_: IllegalArgumentException) {
            onError("Invalid media source")
            return
        }
        val attempt = PlaybackListener()
        listener = attempt
        player.addListener(attempt)
        player.setMediaSource(mediaSource)
        if (resumePositionMs > 0L) player.seekTo(resumePositionMs)
        player.playWhenReady = true
        player.prepare()
    }

    /** Pauses playback. */
    override fun pause() {
        requireOpen()
        player.pause()
    }

    /** Resumes playback, restarting from zero if playback had ended. */
    override fun resume() {
        requireOpen()
        if (listener == null) return
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
    }

    /** Seeks playback to [positionMs] clamped within the current media duration. */
    override fun seekTo(positionMs: Long) {
        requireOpen()
        if (!player.isCurrentMediaItemSeekable) return
        val duration = durationMs()
        player.seekTo(positionMs.coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE))
    }

    /** Returns the current playback position in milliseconds. */
    override fun positionMs(): Long {
        requireOpen()
        return player.currentPosition.coerceAtLeast(0L)
    }

    /** Returns the known media duration in milliseconds, or zero when unknown. */
    override fun durationMs(): Long {
        requireOpen()
        return player.duration.coerceAtLeast(0L)
    }

    /** Reports whether ExoPlayer is currently playing media. */
    override val isPlaying: Boolean
        get() {
            requireOpen()
            return player.isPlaying
        }

    /** Returns available Quality, Subtitles, Audio, and AspectRatio track groups. */
    override fun tracks(): List<TrackGroup> {
        requireOpen()
        return TrackKind.entries.mapNotNull { kind ->
            if (kind == TrackKind.AspectRatio) {
                return@mapNotNull AspectRatioMode.trackGroup(aspectRatio, i18n)
            }
            val candidates = candidates(kind)
            if (candidates.isEmpty() || (kind != TrackKind.Subtitles && candidates.size == 1)) {
                return@mapNotNull null
            }
            val options = candidates.map { it.option }
            val defaults = when (kind) {
                TrackKind.Quality -> listOf(
                    TrackOption(kind, "auto", i18n?.text("livetv.auto", "Auto") ?: "Auto", options.none { it.active })
                )
                TrackKind.Subtitles -> listOf(
                    TrackOption(kind, "off", i18n?.text("livetv.off", "Off") ?: "Off", options.none { it.active })
                )
                TrackKind.Audio, TrackKind.AspectRatio -> emptyList()
            }
            TrackGroup(kind, defaults + options)
        }
    }

    /** Applies the selected [track] override or [AspectRatioMode] to ExoPlayer and [PlayerView]. */
    override fun choose(track: TrackOption) {
        requireOpen()
        val kind = track.kind
        if (kind == TrackKind.AspectRatio) {
            val mode = AspectRatioMode.fromId(track.id) ?: return
            aspectRatio = mode
            attachedView?.resizeMode = mode.toMedia3ResizeMode()
            return
        }
        val type = kind.mediaType
        val parameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type)
            .setTrackTypeDisabled(type, false)
        when {
            kind == TrackKind.Quality && track.id == "auto" -> Unit
            kind == TrackKind.Subtitles && track.id == "off" -> parameters.setTrackTypeDisabled(type, true)
            else -> {
                val candidate = candidates(kind).firstOrNull { it.option.id == track.id } ?: return
                parameters.setOverrideForType(TrackSelectionOverride(candidate.group.mediaTrackGroup, candidate.index))
            }
        }
        player.trackSelectionParameters = parameters.build()
    }

    /** Pairs a Media3 [Tracks.Group] and track index with its [TrackOption]. */
    private class Candidate(val group: Tracks.Group, val index: Int, val option: TrackOption)

    /** Collects supported Media3 tracks matching [kind]. */
    private fun candidates(kind: TrackKind): List<Candidate> {
        val parameters = player.trackSelectionParameters
        val result = mutableListOf<Candidate>()
        player.currentTracks.groups.forEachIndexed { groupIndex, group ->
            if (group.type != kind.mediaType) return@forEachIndexed
            val override = parameters.overrides[group.mediaTrackGroup]
            for (index in 0 until group.length) {
                if (!group.isTrackSupported(index)) continue
                val format = group.getTrackFormat(index)
                val active = when {
                    kind.mediaType in parameters.disabledTrackTypes -> false
                    override != null -> index in override.trackIndices
                    kind == TrackKind.Quality -> false
                    else -> group.isTrackSelected(index)
                }
                val id = "$groupIndex:$index:${group.mediaTrackGroup.id}:${format.id.orEmpty()}"
                val label = format.labelFor(kind, result.size + 1)
                result.add(Candidate(group, index, TrackOption(kind, id, label, active)))
            }
        }
        return result
    }

    /** Formats a human-readable track label from Media3 format metadata. */
    private fun Format.labelFor(kind: TrackKind, number: Int): String {
        if (kind == TrackKind.Quality) {
            if (height > 0) return "${height}p"
            if (bitrate > 0) return "${bitrate / 1000} kbps"
        }
        return label?.takeIf { it.isNotBlank() }
            ?: language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase()
            ?: "${kind.name} $number"
    }

    /** Maps [TrackKind] values to Media3 `C.TRACK_TYPE_*` constants. */
    private val TrackKind.mediaType: Int
        get() = when (this) {
            TrackKind.Quality -> C.TRACK_TYPE_VIDEO
            TrackKind.Subtitles -> C.TRACK_TYPE_TEXT
            TrackKind.Audio -> C.TRACK_TYPE_AUDIO
            TrackKind.AspectRatio -> C.TRACK_TYPE_NONE
        }

    /** Maps [AspectRatioMode] to Media3 [AspectRatioFrameLayout] resize mode constants. */
    private fun AspectRatioMode.toMedia3ResizeMode(): Int = when (this) {
        AspectRatioMode.Contain -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        AspectRatioMode.Cover -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        AspectRatioMode.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    }

    /** Stops playback, clears loaded media items, and resets track overrides. */
    override fun stop() {
        requireOpen()
        listener?.let(player::removeListener)
        listener = null
        currentSource = null
        sideloadedSubtitles = emptyList()
        player.stop()
        player.clearMediaItems()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
    }

    /** Releases ExoPlayer resources permanently. */
    override fun close() {
        if (closed) return
        stop()
        closed = true
        attachedView?.player = null
        attachedView = null
        player.clearVideoSurface()
        player.release()
    }

    /** Ensures calls occur on ExoPlayer's main looper while the engine remains open. */
    private fun requireOpen() {
        check(Looper.myLooper() == player.applicationLooper) { "Use the main thread" }
        check(!closed) { "The video engine is closed" }
    }

    /** Extracts nested [HttpDataSource.InvalidResponseCodeException] if present in [error]. */
    private fun findHttpError(error: PlaybackException): HttpDataSource.InvalidResponseCodeException? {
        var current: Throwable? = error.cause
        repeat(6) {
            if (current is HttpDataSource.InvalidResponseCodeException) return current
            current = current?.cause
        }
        return null
    }

    /** Bridges ExoPlayer readiness, first-frame, and HTTP failure callbacks to the active host. */
    private inner class PlaybackListener : Player.Listener {
        private var ready = false

        /** Notifies [onFirstFrame] when the first decoded video frame renders. */
        override fun onRenderedFirstFrame() {
            if (listener === this) onFirstFrame()
        }

        /** Signals [onReady] once ExoPlayer reaches [Player.STATE_READY] for this attempt. */
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (listener !== this || ready || playbackState != Player.STATE_READY) return
            ready = true
            onReady()
        }

        /** Extracts HTTP response status and Retry-After headers on playback failure. */
        override fun onPlayerError(error: PlaybackException) {
            if (listener !== this) return
            val response = findHttpError(error)
            if (response != null) {
                val reason = "HTTP ${response.responseCode}"
                val retryAfter = response.headerFields.entries
                    .firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
                    ?.value?.firstOrNull()
                onHttpFailure?.invoke(reason, response.responseCode, retryAfter) ?: onError(reason)
            } else {
                onHttpFailure?.invoke(error.errorCodeName, null, null) ?: onError(error.errorCodeName)
            }
        }
    }
}
