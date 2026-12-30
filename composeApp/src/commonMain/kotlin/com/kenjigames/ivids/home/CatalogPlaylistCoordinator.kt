package com.kenjigames.ivids.home

import androidx.compose.runtime.*
import com.kenjigames.ivids.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.Uuid
import kotlin.uuid.ExperimentalUuidApi

/** A typed, owner-bound edit intent; artwork and identity never depend on later navigation. */
internal sealed interface PlaylistDialog {
    val owner: String
    data class Choose(val media: Media, override val owner: String) : PlaylistDialog
    data class Rename(val draft: Playlist, val existing: Boolean, val addedMedia: Media?,
                      override val owner: String) : PlaylistDialog
    data class Delete(val target: Playlist, override val owner: String) : PlaylistDialog
    data class Remove(val target: Playlist, val item: PlaylistItem, override val owner: String) : PlaylistDialog
}

/** Owns one catalogue's visible library, transient edit intent and asynchronous write ordering. */
internal class CatalogPlaylistCoordinator(private val library: CatalogLibraryPort,
    private val id: () -> String = { newId() }) {
    var profile by mutableStateOf<CatalogProfile?>(null)
        private set
    var selectedListId by mutableStateOf<String?>(null)
        private set
    var dialog by mutableStateOf<PlaylistDialog?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var writeError by mutableStateOf(false)
        private set
    private val gate = Mutex()

    fun select(listId: String?) { selectedListId = listId }
    fun clearError() { writeError = false }

    suspend fun refresh() = gate.withLock { adopt(library.profile()) }

    suspend fun refreshForDialog() {
        val expected = dialog
        try { refresh() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            if (dialog == expected) dialog = null
            writeError = true
        }
    }

    private fun adopt(next: CatalogProfile) {
        val previous = profile
        if (previous != null && previous.id != next.id) {
            dialog = null
            selectedListId = null
        }
        profile = next
        val current = dialog
        if (current is PlaylistDialog.Rename && current.existing && next.playlists.none { it.id == current.draft.id }) dialog = null
        if (current is PlaylistDialog.Delete && !current.target.isSystem && next.playlists.none { it.id == current.target.id }) dialog = null
        if (current is PlaylistDialog.Remove && !current.target.isSystem && next.playlists.none { it.id == current.target.id }) dialog = null
        val selected = selectedListId
        if (selected != null && selected != Playlist.HISTORY_ID && next.playlists.none { it.id == selected }) selectedListId = null
    }

    fun choose(info: CatalogDetails) {
        val owner = profile?.id ?: return
        if (busy) return
        val title = info.title
        dialog = PlaylistDialog.Choose(Media(title.id, title.type, title.title, posterPath = info.poster,
            backdropPath = info.backdrop, overview = info.description), owner)
    }

    fun create() {
        if (busy) return
        val owner = profile?.id ?: return
        val media = (dialog as? PlaylistDialog.Choose)?.media
        dialog = PlaylistDialog.Rename(Playlist(id(), "", library.now()), false, media, owner)
    }

    fun edit(owner: String, list: Playlist) {
        if (!busy && !list.isSystem && profile?.id == owner) dialog = PlaylistDialog.Rename(list, true, null, owner)
    }

    fun delete(owner: String, list: Playlist) {
        if (!busy && profile?.id == owner) dialog = PlaylistDialog.Delete(list, owner)
    }

    fun remove(owner: String, list: Playlist, item: PlaylistItem) {
        if (!busy && profile?.id == owner) dialog = PlaylistDialog.Remove(list, item, owner)
    }

    fun dismiss(): Boolean {
        val current = dialog ?: return false
        dialog = if (current is PlaylistDialog.Rename && !current.existing && current.addedMedia != null)
            PlaylistDialog.Choose(current.addedMedia, current.owner) else null
        return true
    }

    fun canAdd(list: Playlist, media: Media): Boolean = list.canAdd(media)

    suspend fun add(list: Playlist) {
        val current = dialog as? PlaylistDialog.Choose ?: return
        val owner = current.owner
        val entry = PlaylistItem(current.media, library.now())
        mutate(owner, list.id, current) { latest ->
            val target = checkNotNull(latest)
            check(canAdd(target, current.media))
            target.add(entry)
        }
    }

    suspend fun confirmName(name: String) {
        val current = dialog as? PlaylistDialog.Rename ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 30) return
        val media = current.addedMedia
        val entry = media?.let { PlaylistItem(it, library.now()) }
        mutate(current.owner, current.draft.id, current) { latest ->
            val named = if (current.existing) checkNotNull(latest).copy(name = trimmed)
                else { check(latest == null); current.draft.copy(name = trimmed) }
            if (entry == null) named else named.add(entry)
        }
    }

    suspend fun confirmDelete() {
        val current = dialog as? PlaylistDialog.Delete ?: return
        mutate(current.owner, current.target.id, current) { latest ->
            val list = checkNotNull(latest)
            if (list.isSystem) list.copy(items = emptyList()) else null
        }
    }

    suspend fun confirmRemove() {
        val current = dialog as? PlaylistDialog.Remove ?: return
        mutate(current.owner, current.target.id, current) { latest ->
            val list = checkNotNull(latest)
            check(current.item in list.items)
            list.copy(items = list.items - current.item)
        }
    }

    suspend fun move(owner: String, shown: Playlist, from: Int, to: Int): PlaylistMoveReceipt? {
        if (shown.isSystem || from !in shown.items.indices || to !in shown.items.indices || from == to || selectedListId != shown.id) return null
        val expected = shown.move(from,to).items
        val committed = mutate(owner, shown.id, null, stillCurrent = { selectedListId == shown.id }) { latest ->
            val current = checkNotNull(latest)
            // Index positions must still name the displayed order; otherwise refresh instead.
            check(current.items == shown.items)
            current.move(from, to)
        }
        val actual = profile?.takeIf { it.id==owner }?.playlists?.firstOrNull{it.id==shown.id} ?: return null
        if (!committed || selectedListId!=shown.id || actual.items!=expected) return null
        return PlaylistMoveReceipt(owner,shown.id,PlaylistMediaKey.of(shown.items[from]),to,actual.items.toList())
    }

    /** Removes all saved recent searches for this installation and adopts the refreshed profile. */
    suspend fun clearRecents() {
        try {
            adopt(library.clearRecents())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            writeError = true
        }
    }

    private suspend fun mutate(owner: String, listId: String, expected: PlaylistDialog?,
                               stillCurrent: () -> Boolean = { true }, change: (Playlist?) -> Playlist?): Boolean {
        if (busy || profile?.id != owner) return false
        busy = true
        try {
            return gate.withLock {
                if (profile?.id != owner || !stillCurrent() || (expected != null && dialog != expected)) return@withLock false
                adopt(library.mutate(owner, listId, change))
                if (dialog == expected) dialog = null
                true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            writeError = true
            // A stale target or profile must be presented as the current snapshot before retry.
            try { refresh() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Keep the last snapshot and the original error. */ }
            return false
        } finally {
            busy = false
        }
    }

    companion object {
        @OptIn(ExperimentalUuidApi::class)
        private fun newId() = Uuid.random().toString()
    }
}
