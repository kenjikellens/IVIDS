package com.kenjigames.ivids.player

internal data class LiveDrawerHeaderFit(val fontSp: Float, val wrap: Boolean)

/** Keeps the live drawer title readable under the actual measured width and font scale. */
internal object LiveDrawerHeaderPolicy {
    fun fit(availablePx: Int, preferredSp: Float, minimumSp: Float = 16f,
            widthPx: (Float) -> Int): LiveDrawerHeaderFit {
        var size = preferredSp.coerceAtLeast(minimumSp)
        while (size > minimumSp && widthPx(size) > availablePx) size = (size - 1f).coerceAtLeast(minimumSp)
        return LiveDrawerHeaderFit(size, widthPx(size) > availablePx)
    }
}
