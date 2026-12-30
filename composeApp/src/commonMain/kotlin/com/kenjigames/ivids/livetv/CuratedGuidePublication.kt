package com.kenjigames.ivids.livetv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Publishes a curated catalog only when the ordered source descriptors change. */
internal class CuratedGuidePublication {
    private var previous: List<ChannelDescriptor>? = null

    /** Keeps comparison off the UI thread and remembers the result only after the caller applies it. */
    suspend fun publishIfChanged(channels: List<LiveChannel>, deliver: suspend (List<LiveChannel>) -> Unit): Boolean {
        val lastPublished = previous
        val change = withContext(Dispatchers.Default) {
            val ordered = channels.sortedBy { it.name.lowercase() }
            if (lastPublished != null && lastPublished.size == ordered.size &&
                ordered.indices.all { lastPublished[it].matches(ordered[it]) }) null
            else ordered to ordered.map(::ChannelDescriptor)
        } ?: return false
        deliver(change.first)
        previous = change.second
        return true
    }

    /** Stores feed metadata, never UI-owned EPG, focus, selection or favorites. */
    private class ChannelDescriptor(channel: LiveChannel) {
        private val id = channel.id
        private val name = channel.name
        private val url = channel.url
        private val logo = channel.logo
        private val group = channel.group
        private val tvgId = channel.tvgId
        private val headers = channel.headers.toMap()
        private val fallbackUrls = channel.fallbackUrls.toList()
        private val countries = channel.countries.toSet()
        private val sports = channel.isSports

        /** Uses exact field and fallback-order equality rather than hashes or object identity. */
        fun matches(channel: LiveChannel): Boolean =
            id == channel.id && name == channel.name && url == channel.url && logo == channel.logo &&
                group == channel.group && tvgId == channel.tvgId && headers == channel.headers &&
                fallbackUrls == channel.fallbackUrls && countries == channel.countries && sports == channel.isSports
    }
}
