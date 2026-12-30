package com.kenjigames.ivids.data

/** Stores the active Live TV filter, search query, and last played channel per profile. */
data class PersistedLiveState(
    val categoryKey: String = "all",
    val searchQuery: String = "",
    val lastChannelId: String = ""
)
