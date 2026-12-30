package com.kenjigames.ivids.player

/** Identifies the category of stream or display option exposed in Stream Options. */
enum class TrackKind { Quality, Subtitles, Audio, AspectRatio }

/** Represents a selectable track, subtitle, or aspect ratio choice in the player menu. */
data class TrackOption(
    val kind: TrackKind,
    val id: String,
    val label: String,
    val active: Boolean
)

/** Groups track choices under a single [TrackKind] section. */
data class TrackGroup(val kind: TrackKind, val options: List<TrackOption>)

/** Exposes selectable video, audio, subtitle, and aspect ratio tracks from a playback engine. */
interface TrackSelection {
    /** Returns the currently available track groups for the active stream. */
    fun tracks(): List<TrackGroup>

    /** Applies the selected [track] option to the active playback engine. */
    fun choose(track: TrackOption)
}
