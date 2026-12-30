package com.kenjigames.ivids.data

/** Installation-wide state. Each profile owns its own library and player settings. */
data class IvidsLibrary(
    val activeProfileId: String,
    val globalSettings: GlobalSettings,
    val profiles: List<Profile>,
    val recentSearches: List<String> = emptyList(),
) {
    init {
        require(profiles.distinctBy { it.id }.size == profiles.size)
        require(profiles.any { it.id == activeProfileId })
    }

    val activeProfile: Profile
        get() = profiles.first { it.id == activeProfileId }

    fun recordSearch(query: String): IvidsLibrary {
        if (query.trim().length < 2) return this
        val previous = recentSearches.filterNot { it.equals(query, ignoreCase = true) }
        return copy(recentSearches = (listOf(query) + previous).take(5))
    }
}

/** A profile's ordered media collections, independent of provider credentials. */
data class CatalogProfile(val id: String, val playlists: List<Playlist>, val history: List<HistoryEntry>,
                          val recentSearches: List<String>) {
    /** Exposes watch history through the same list controls as user playlists. */
    fun historyPlaylist(name: String) = Playlist(Playlist.HISTORY_ID, name, 0,
        history.map { PlaylistItem(it.media, it.timestamp, it.season, it.episode) })
}

data class Profile(
    val id: String,
    val name: String,
    val color: String?,
    val settings: ProfileSettings,
    val playlists: List<Playlist> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
) {
    val isGuest: Boolean
        get() = id == GUEST_ID

    /** The system playlist always reflects history, including manual reordering. */
    fun historyPlaylist(localizedName: String): Playlist = Playlist(
        id = Playlist.HISTORY_ID,
        name = localizedName,
        createdAt = 0,
        items = history.map { PlaylistItem(it.media, it.timestamp, it.season, it.episode) },
    )

    fun recordWatch(entry: HistoryEntry): Profile {
        val remaining = history.filterNot { it.media.sameTitleAs(entry.media) }
        return copy(history = (listOf(entry) + remaining).take(20))
    }

    fun moveHistoryEntry(fromIndex: Int, toIndex: Int): Profile =
        copy(history = history.moved(fromIndex, toIndex))

    fun addPlaylist(playlist: Playlist): Profile {
        if (playlist.isSystem || playlists.size >= 50 || playlists.any { it.id == playlist.id }) {
            return this
        }
        return copy(playlists = playlists + playlist)
    }

    companion object {
        const val GUEST_ID = "anon"
    }
}
