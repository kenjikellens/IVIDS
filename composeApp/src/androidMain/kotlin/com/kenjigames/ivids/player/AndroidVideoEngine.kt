package com.kenjigames.ivids.player

import android.content.Context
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

/** The caller owns the surface. All engine operations and callbacks run on the main thread. */
@androidx.annotation.OptIn(UnstableApi::class)
class AndroidVideoEngine(
    context: Context,
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit,
    private val onFirstFrame: () -> Unit = {},
) : VideoEngine, TrackSelection {
    private val player = ExoPlayer.Builder(context.applicationContext)
        .setLooper(Looper.getMainLooper())
        .build()
    private var closed = false
    private var listener: Player.Listener? = null

    internal fun mute() {
        requireOpen()
        player.volume = 0f
    }

    fun setVideoSurface(surface: Surface?) {
        requireOpen()
        player.setVideoSurface(surface)
    }

    internal fun attach(view: androidx.media3.ui.PlayerView) {
        requireOpen()
        view.useController = false
        view.player = player
    }

    override fun play(source: StreamSource) {
        requireOpen()
        stop()
        // A separate factory keeps headers scoped to this source, including HLS segments.
        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(source.headers.toMap())
        val item = MediaItem.Builder().setUri(source.url)
        val path = source.url.substringBefore('?').substringBefore('#')
        if (path.endsWith(".m3u8", ignoreCase = true)) {
            item.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        val mediaSource = try {
            DefaultMediaSourceFactory(http).createMediaSource(item.build())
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
        player.playWhenReady = true
        player.prepare()
    }

    override fun pause() {
        requireOpen()
        player.pause()
    }

    override fun resume() {
        requireOpen()
        if (listener == null) return
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
    }

    override fun seekTo(positionMs: Long) {
        requireOpen()
        if (!player.isCurrentMediaItemSeekable) return
        val duration = durationMs()
        player.seekTo(positionMs.coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE))
    }

    override fun positionMs(): Long {
        requireOpen()
        return player.currentPosition.coerceAtLeast(0L)
    }

    override fun durationMs(): Long {
        requireOpen()
        return player.duration.coerceAtLeast(0L)
    }

    override val isPlaying: Boolean
        get() {
            requireOpen()
            return player.isPlaying
        }

    override fun tracks(): List<TrackGroup> {
        requireOpen()
        return TrackKind.entries.mapNotNull { kind ->
            val candidates = candidates(kind)
            if (candidates.isEmpty() || (kind != TrackKind.Subtitles && candidates.size == 1)) {
                return@mapNotNull null
            }
            val options = candidates.map { it.option }
            val defaults = when (kind) {
                TrackKind.Quality -> listOf(TrackOption(kind, "auto", "Auto", options.none { it.active }))
                TrackKind.Subtitles -> listOf(TrackOption(kind, "off", "Off", options.none { it.active }))
                TrackKind.Audio -> emptyList()
            }
            TrackGroup(kind, defaults + options)
        }
    }

    override fun choose(track: TrackOption) {
        requireOpen()
        val kind = track.kind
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

    private class Candidate(val group: Tracks.Group, val index: Int, val option: TrackOption)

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

    private fun Format.labelFor(kind: TrackKind, number: Int): String {
        if (kind == TrackKind.Quality) {
            if (height > 0) return "${height}p"
            if (bitrate > 0) return "${bitrate / 1000} kbps"
        }
        return label?.takeIf { it.isNotBlank() }
            ?: language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase()
            ?: "${kind.name} $number"
    }

    private val TrackKind.mediaType: Int
        get() = when (this) {
            TrackKind.Quality -> C.TRACK_TYPE_VIDEO
            TrackKind.Subtitles -> C.TRACK_TYPE_TEXT
            TrackKind.Audio -> C.TRACK_TYPE_AUDIO
        }

    override fun stop() {
        requireOpen()
        listener?.let(player::removeListener)
        listener = null
        player.stop()
        player.clearMediaItems()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
    }

    override fun close() {
        if (closed) return
        stop()
        closed = true
        player.clearVideoSurface()
        player.release()
    }

    private fun requireOpen() {
        check(Looper.myLooper() == player.applicationLooper) { "Use the main thread" }
        check(!closed) { "The video engine is closed" }
    }

    private inner class PlaybackListener : Player.Listener {
        private var ready = false

        override fun onRenderedFirstFrame() {
            if (listener === this) onFirstFrame()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (listener !== this || ready || playbackState != Player.STATE_READY) return
            ready = true
            onReady()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (listener !== this) return
            val response = error.cause as? HttpDataSource.InvalidResponseCodeException
            onError(response?.let { "HTTP ${it.responseCode}" } ?: error.errorCodeName)
        }
    }
}
