package com.kenjigames.ivids.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kenjigames.ivids.data.Playlist
import com.kenjigames.ivids.data.PlaylistItem

internal data class PlaylistMediaKey(val type: String, val id: String) {
    companion object { fun of(item: PlaylistItem) = PlaylistMediaKey(item.media.mediaType, item.media.id) }
}
internal data class PlaylistMoveReceipt(val owner: String, val listId: String, val mediaKey: PlaylistMediaKey,
                                        val index: Int, val items: List<PlaylistItem>)
internal data class PlaylistMoveCommand(val owner: String, val shown: Playlist, val mediaKey: PlaylistMediaKey,
                                        val from: Int, val to: Int, val revision: Long) {
    val expected: List<PlaylistItem> get() = shown.move(from, to).items
}
internal data class PlaylistMoveFocus(val owner: String, val listId: String, val key: PlaylistMediaKey, val revision: Long)

/** One owner/list/row visit, never an optimistic order. A late commit cannot re-enter an exited mode. */
internal class PlaylistMoveSession {
    private data class Visit(val owner: String, val listId: String, val key: PlaylistMediaKey,
                             val items: List<PlaylistItem>, val revision: Long)
    private var visit by mutableStateOf<Visit?>(null)
    private var pending by mutableStateOf<PlaylistMoveCommand?>(null)
    private var revision = 0L
    var focus by mutableStateOf<PlaylistMoveFocus?>(null)
        private set
    val movingKey get() = visit?.key
    val active get() = visit != null
    val waiting get() = pending != null

    fun enter(owner: String, list: Playlist, item: PlaylistItem, busy: Boolean): Boolean {
        if (busy || pending != null || list.isSystem || list.items.size < 2 || item !in list.items) return false
        val key=PlaylistMediaKey.of(item)
        visit=Visit(owner,list.id,key,list.items.toList(),++revision)
        focus=PlaylistMoveFocus(owner,list.id,key,revision)
        return true
    }

    fun request(owner: String, list: Playlist, columns: Int, direction: PlaylistMoveDirection, busy: Boolean): PlaylistMoveCommand? {
        val current=visit ?: return null
        if (busy || pending != null) return null
        if (current.owner!=owner || current.listId!=list.id || current.items!=list.items) return null
        val from=list.items.indexOfFirst { PlaylistMediaKey.of(it)==current.key }
        val to=PlaylistGridMovePolicy.target(from,list.items.size,columns,direction)
        if (from<0 || to==from) return null
        return PlaylistMoveCommand(owner,list,current.key,from,to,current.revision).also { pending=it }
    }

    fun complete(command: PlaylistMoveCommand, receipt: PlaylistMoveReceipt?) {
        if (pending !== command) return
        pending=null
        val current=visit
        if (current==null) {
            // Back may exit while its already authorized transaction finishes. Request the same key once more, never re-enter.
            val retained=focus
            if (retained?.owner==command.owner && retained.listId==command.shown.id && retained.key==command.mediaKey)
                focus=retained.copy(revision=++revision)
            return
        }
        if (current.revision!=command.revision) return
        if (receipt==null || receipt.owner!=command.owner || receipt.listId!=command.shown.id ||
            receipt.mediaKey!=command.mediaKey || receipt.index!=command.to || receipt.items!=command.expected) {
            exit(); return
        }
        visit=current.copy(items=receipt.items.toList())
        focus=PlaylistMoveFocus(current.owner,current.listId,current.key,++revision)
    }

    /** Aborts a replaced list or stale snapshot, but permits the exact result of our current transaction. */
    fun reconcile(owner: String, list: Playlist) {
        val current=visit
        if (current!=null && (current.owner!=owner || current.listId!=list.id ||
                (list.items!=current.items && list.items!=pending?.expected))) {
            if (current.owner!=owner || current.listId!=list.id) invalidate(current.owner,current.listId) else exit()
        }
        val retained=focus
        if (retained!=null && (retained.owner!=owner || retained.listId!=list.id || list.items.none{PlaylistMediaKey.of(it)==retained.key})) focus=null
    }

    fun exit(): Boolean {
        val current=visit ?: return false
        visit=null
        focus=PlaylistMoveFocus(current.owner,current.listId,current.key,++revision)
        // If a committed operation arrives after exit it is ignored; the existing item key remains valid.
        return true
    }
    fun acknowledgeFocus(target: PlaylistMoveFocus) { if (!active && !waiting && focus==target) focus=null }

    fun invalidate(owner: String, listId: String) {
        if (visit?.let{it.owner==owner&&it.listId==listId}==true) visit=null
        if (pending?.let{it.owner==owner&&it.shown.id==listId}==true) pending=null
        if (focus?.let{it.owner==owner&&it.listId==listId}==true) focus=null
    }
}
