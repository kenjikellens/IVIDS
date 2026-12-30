package com.kenjigames.ivids.player

import com.kenjigames.ivids.data.I18nCatalog

/** Video scaling modes exposed through [TrackKind.AspectRatio] across all native players. */
enum class AspectRatioMode(
    val id: String,
    val labelKey: String,
    val defaultLabel: String
) {
    Contain("contain", "livetv.aspectContain", "Contain"),
    Cover("cover", "livetv.aspectCover", "Cover"),
    Fill("fill", "livetv.aspectFill", "Fill");

    /** Converts this mode into a localized [TrackOption] under [TrackKind.AspectRatio]. */
    fun toTrackOption(active: Boolean, i18n: I18nCatalog? = null): TrackOption = TrackOption(
        kind = TrackKind.AspectRatio,
        id = id,
        label = i18n?.text(labelKey, defaultLabel) ?: defaultLabel,
        active = active
    )

    companion object {
        /** Builds the [TrackKind.AspectRatio] [TrackGroup] with [current] marked active. */
        fun trackGroup(current: AspectRatioMode, i18n: I18nCatalog? = null): TrackGroup = TrackGroup(
            kind = TrackKind.AspectRatio,
            options = entries.map { it.toTrackOption(active = it == current, i18n = i18n) }
        )

        /** Resolves an [AspectRatioMode] from its [TrackOption.id], or `null` when unknown. */
        fun fromId(id: String): AspectRatioMode? = entries.firstOrNull { it.id == id }
    }
}

/** Returns the localized display title for this [TrackKind] in Stream Options. */
fun TrackKind.displayTitle(i18n: I18nCatalog? = null): String = when (this) {
    TrackKind.Quality -> i18n?.text("livetv.quality", "Quality") ?: "Quality"
    TrackKind.Subtitles -> i18n?.text("livetv.subtitles", "Subtitles") ?: "Subtitles"
    TrackKind.Audio -> i18n?.text("livetv.audioTrack", "Audio") ?: "Audio"
    TrackKind.AspectRatio -> i18n?.text("livetv.aspectRatio", "Aspect Ratio") ?: "Aspect Ratio"
}
