package com.kenjigames.ivids.player

enum class TrackKind { Quality, Subtitles, Audio }

data class TrackOption(
    val kind: TrackKind,
    val id: String,
    val label: String,
    val active: Boolean
)

data class TrackGroup(val kind: TrackKind, val options: List<TrackOption>)

interface TrackSelection {
    fun tracks(): List<TrackGroup>
    fun choose(track: TrackOption)
}
