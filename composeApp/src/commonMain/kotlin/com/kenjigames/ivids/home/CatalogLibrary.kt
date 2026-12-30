package com.kenjigames.ivids.home

import com.kenjigames.ivids.data.*

/** Accesses one active owner's lists through the platform's serialized database worker. */
interface CatalogLibraryPort {
    val now: () -> Long
    suspend fun profile(): CatalogProfile
    suspend fun mutate(owner: String, listId: String, change: (Playlist?) -> Playlist?): CatalogProfile

    /** Clears installation recent searches and returns the updated active profile snapshot. */
    suspend fun clearRecents(): CatalogProfile = profile()
}

class CatalogLibrary(override val now: () -> Long, private val access: suspend ((LibraryStore) -> CatalogProfile) -> CatalogProfile) : CatalogLibraryPort {
    /** Loads the current profile without asking the UI to decode stored credentials. */
    override suspend fun profile(): CatalogProfile = access { store -> store.activeProfile() }

    /** Resolves the mutation against the latest serialized snapshot for this same owner. */
    override suspend fun mutate(owner: String, listId: String, change: (Playlist?) -> Playlist?): CatalogProfile = access { store ->
        store.mutateActivePlaylist(owner, listId, change)
    }

    /** Clears all stored recent search entries and returns the refreshed profile snapshot. */
    override suspend fun clearRecents(): CatalogProfile = access { store ->
        store.replaceSearches(emptyList())
        store.activeProfile()
    }
}
