package com.kenjigames.ivids.livetv

/** An empty, successfully resolved schedule differs from an unavailable lookup. */
sealed interface EpgLookupResult {
    data class Resolved(val programs: List<LiveProgram>) : EpgLookupResult
    data object Unavailable : EpgLookupResult
}
