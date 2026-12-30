package com.kenjigames.ivids.livetv

/** Snapshot of one filtered list; new catalog batches cannot reorder an active watch session. */
internal class LiveChannelSequence {
    private var entries = emptyList<LiveChannel>()
    private var index = -1

    fun open(selected: LiveChannel, channels: List<LiveChannel>) {
        entries = channels.toList()
        index = entries.indexOf(selected)
    }

    fun move(delta: Int): LiveChannel? {
        if (index < 0 || entries.size < 2 || delta == 0) return null
        index = (((index.toLong() + delta) % entries.size + entries.size) % entries.size).toInt()
        return entries[index]
    }

    fun clear() { entries = emptyList(); index = -1 }
}
