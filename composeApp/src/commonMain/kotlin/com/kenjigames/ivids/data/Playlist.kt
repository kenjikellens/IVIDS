package com.kenjigames.ivids.data

/** The same numeric catalog ID can identify a movie and a series. */
data class Media(
    val id: String,
    val mediaType: String,
    val title: String,
    val name: String = title,
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val overview: String? = null,
) {
    fun sameTitleAs(other: Media): Boolean = id == other.id && mediaType == other.mediaType
}

data class HistoryEntry(
    val media: Media,
    val timestamp: Long,
    val season: Int? = null,
    val episode: Int? = null,
)

data class PlaylistItem(
    val media: Media,
    val addedAt: Long,
    val season: Int? = null,
    val episode: Int? = null,
)

data class Playlist(
    val id: String,
    val name: String,
    val createdAt: Long,
    val items: List<PlaylistItem> = emptyList(),
) {
    val isSystem: Boolean
        get() = id == HISTORY_ID

    /** Shares the same admission rule between disabled controls and the transactional mutation. */
    fun canAdd(media: Media): Boolean =
        !isSystem && items.size < 200 && items.none { it.media.sameTitleAs(media) }

    fun add(item: PlaylistItem): Playlist {
        if (!canAdd(item.media)) return this
        return copy(items = items + item)
    }

    fun move(fromIndex: Int, toIndex: Int): Playlist {
        if (isSystem) return this
        return copy(items = items.moved(fromIndex, toIndex))
    }

    companion object {
        const val HISTORY_ID = "history"
    }
}

internal fun <T> List<T>.moved(fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex !in indices || toIndex !in indices || fromIndex == toIndex) return this
    val reordered = toMutableList()
    val item = reordered.removeAt(fromIndex)
    reordered.add(toIndex, item)
    return reordered
}
