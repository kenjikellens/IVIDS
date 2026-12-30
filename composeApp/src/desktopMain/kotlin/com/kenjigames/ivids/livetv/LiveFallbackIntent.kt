package com.kenjigames.ivids.livetv

import java.security.MessageDigest
import com.kenjigames.ivids.player.PlayerSession
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** An opaque reference to the current authorized provider row, never a playable URL or header. */
internal data class LiveFallbackIntent(
    val owner: String, val category: String, val search: String,
    val rowId: String, val urlDigest: String, val selectedIndex: Int
) {
    fun encode() = buildJsonObject {
        put("action", "webLive")
        put("owner", owner)
        put("category", category)
        put("search", search)
        put("rowId", rowId)
        put("urlDigest", urlDigest)
        put("selectedIndex", selectedIndex)
    }.toString()

    companion object {
        fun capture(owner: String, state: LiveGuideState, channel: LiveChannel): LiveFallbackIntent? {
            if (!owner.matches(Regex("[A-Za-z0-9_-]{1,100}")) || !channel.id.matches(Regex("(?:live_|sport_|xtream_)[A-Za-z0-9_.-]{1,128}")) ||
                state.searchQuery.length > 512 || state.categoryKey.length > 128 || state.selectedIndex !in 0..100_000) return null
            val digest = MessageDigest.getInstance("SHA-256").digest(channel.url.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return LiveFallbackIntent(owner, state.categoryKey, state.searchQuery, channel.id, digest, state.selectedIndex)
        }
    }
}

/** The native mode and guide must still be exactly the visit that requested the transfer. */
internal class LiveFallbackOperation(
    val id: Int, val guide: LiveGuide, val owner: String, val routeRevision: Long,
    val playbackRevision: Long, val watching: Boolean, val intent: LiveFallbackIntent,
    private val session: PlayerSession? = null
) {
    private val navigationRevision = guide.navigationRevision
    private val state = guide.snapshot()
    private val interactionRevision = session?.interactionRevision
    fun isCurrent(current: LiveGuide, owner: String, routeRevision: Long, playbackRevision: Long, watching: Boolean,
                  currentSession: PlayerSession? = null) =
        guide === current && this.owner == owner && this.routeRevision == routeRevision &&
            this.playbackRevision == playbackRevision && this.watching == watching &&
            session === currentSession && interactionRevision == currentSession?.interactionRevision &&
            navigationRevision == current.navigationRevision && state == current.snapshot()

    /** A timeout, failed release or superseded visit must never publish a marker. */
    suspend fun publishAfterRelease(release: suspend () -> Boolean, isCurrent: () -> Boolean,
                                    teardown: () -> Unit, publish: () -> Unit): Boolean {
        if (!isCurrent() || !release() || !isCurrent()) return false
        teardown()
        publish()
        return true
    }
}
