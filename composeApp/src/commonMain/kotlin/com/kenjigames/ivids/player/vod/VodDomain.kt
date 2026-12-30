package com.kenjigames.ivids.player.vod

import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.player.StreamSource

/** Identifies the three configurable VOD playback priority tiers. */
internal enum class VodTier(val wireId: String) {
    DirectHttp("direct_http"),
    Embed("embed_servers"),
    Debrid("debrid_primary");

    companion object {
        /** Maps a serialized tier wire identifier (including legacy `debrid_backup`) to its [VodTier]. */
        fun fromWire(id: String): VodTier? = entries.firstOrNull {
            it.wireId == if (id == "debrid_backup") "direct_http" else id
        }
    }
}

/** An already resolved catalog identity; the source manager never starts a second catalog request. */
internal data class VodMediaIdentity(
    val tmdbId: String,
    val mediaType: String,
    val imdbId: String,
    val season: Int = 1,
    val episode: Int = 1
) {
    init {
        require(tmdbId.isNotBlank() && mediaType in listOf("movie", "tv") && season >= 0 && episode > 0)
    }
}

/** Owner-bound, immutable snapshot of the existing settings; no API credentials are transferred. */
internal class VodConfiguration(val owner: String, settings: ProfileSettings, credentialConfigured: Boolean) {
    val order = VodTierPolicy.order(settings.playbackSourceOrder, settings.hasCustomSourceOrder, credentialConfigured)
    val servers: List<Source> = settings.playerProviders.toList()
    private val playerBase = settings.playerBaseUrl.trimEnd('/')
    val selectedEmbed: Source? = servers.firstOrNull { it.url == playerBase } ?: servers.firstOrNull()
    val addons = settings.debridConfig
    val hasDirectAddon = addons.httpAddonUrl.isNotBlank()
    val hasDebridAddon = addons.primaryAddonUrl.isNotBlank()

    init {
        require(owner.isNotBlank())
    }

    /** Returns a redaction-safe type label without exposing user settings or URLs. */
    override fun toString() = "VodConfiguration"
}

/** Resolves the effective playback tier evaluation order from saved preferences and credential availability. */
internal object VodTierPolicy {
    private val standard = listOf(VodTier.DirectHttp, VodTier.Embed, VodTier.Debrid)

    /** Returns ordered distinct [VodTier] entries, prioritizing Debrid ahead of embeds when configured. */
    fun order(saved: List<String>, custom: Boolean, credentialConfigured: Boolean): List<VodTier> {
        val default = if (credentialConfigured) listOf(VodTier.DirectHttp, VodTier.Debrid, VodTier.Embed) else standard
        return if (!custom) default else (saved.mapNotNull { VodTier.fromWire(it) } + standard).distinct()
    }
}

/** A provider payload already obtained by an authorized platform port; never log URLs or opaque references. */
internal class VodRawCandidate(
    val url: String = "",
    val name: String = "",
    val title: String = "",
    val description: String = "",
    val providerReference: String? = null,
    val fileIndex: Int? = null
) {
    /** Returns a redaction-safe type label without exposing raw stream links. */
    override fun toString() = "VodRawCandidate"
}

/** Scored and labeled stream candidate derived from a raw provider item. */
internal class VodCandidate(
    val tier: VodTier,
    val originalIndex: Int,
    val label: String,
    val score: Int,
    val raw: VodRawCandidate
) {
    /** Returns a redaction-safe type label without exposing candidate stream links. */
    override fun toString() = "VodCandidate"
}

/** Platform-owned canonical host belongs to the actual transport, not a local proxy address. */
internal class VodResolvedStream(val source: StreamSource, val hostKey: String) {
    /** Returns a redaction-safe type label without exposing resolved stream URLs. */
    override fun toString() = "VodResolvedStream"
}

/** Result of resolving a single [VodCandidate] into a playable stream or failure state. */
internal sealed interface VodCandidateResolution {
    /** Candidate resolved to a playable [stream]. */
    class Ready(val stream: VodResolvedStream) : VodCandidateResolution

    /** Candidate host is currently throttled due to a prior HTTP 429 cooldown. */
    data object CooledDown : VodCandidateResolution

    /** Candidate failed or returned no playable link. */
    data object Unavailable : VodCandidateResolution
}

/** Active playback attempt bound to one owner, session generation, tier, and candidate. */
internal class VodAttempt(
    val owner: String,
    val generation: Long,
    val tier: VodTier,
    val index: Int,
    val candidate: VodCandidate,
    val stream: VodResolvedStream,
    val manual: Boolean
) {
    /** Returns a redaction-safe type label without exposing stream credentials. */
    override fun toString() = "VodAttempt"
}

/** Aggregated resolution outcome for a single [VodTier]. */
internal sealed interface VodTierResult {
    val tier: VodTier

    /** Native candidate list for Direct HTTP or Real-Debrid tiers with optional resolved initial stream. */
    class Native(
        override val tier: VodTier,
        val candidates: List<VodCandidate>,
        val selectedIndex: Int?,
        val selectedStream: VodResolvedStream?
    ) : VodTierResult {
        init {
            require((selectedIndex == null) == (selectedStream == null))
            require(selectedIndex == null || selectedIndex in candidates.indices)
        }

        /** Returns a redaction-safe type label. */
        override fun toString() = "VodTierResult.Native"
    }

    /** Embedded web server list fallback when native streams are unavailable or skipped. */
    class Embedded(val servers: List<Source>, val selected: Source?) : VodTierResult {
        override val tier = VodTier.Embed

        /** Returns a redaction-safe type label. */
        override fun toString() = "VodTierResult.Embedded"
    }
}

/** Complete initial VOD resolution plan holding all evaluated tiers and the initial active tier. */
internal class VodPlaybackPlan(
    val owner: String,
    val media: VodMediaIdentity,
    val order: List<VodTier>,
    val results: Map<VodTier, VodTierResult>,
    val active: VodTierResult
) {
    /** Returns a redaction-safe type label. */
    override fun toString() = "VodPlaybackPlan"
}

/** Platform provider port supplying authorized Stremio HTTP/Debrid lookups and link unrestriction. */
internal interface VodProviderPort {
    /** Queries candidate raw streams for [tier] and [media] under [configuration]. */
    suspend fun lookup(tier: VodTier, media: VodMediaIdentity, configuration: VodConfiguration): List<VodRawCandidate>

    /** Checks whether Real-Debrid credentials exist for [configuration]. */
    suspend fun hasDebridCredentials(configuration: VodConfiguration): Boolean

    /** Verifies whether the Real-Debrid account for [configuration] holds an active Premium subscription. */
    suspend fun hasDebridPremium(configuration: VodConfiguration): Boolean

    /** Extracts a canonical lowercase host key from [rawUrl] for rate-limit tracking. */
    fun canonicalHost(rawUrl: String): String

    /** Maps a direct candidate to a [VodResolvedStream] using authorized transport policy without fetching. */
    fun directStream(candidate: VodCandidate, configuration: VodConfiguration): VodResolvedStream?

    /** Resolves a Debrid candidate (direct link or infoHash magnet) into a playable [VodResolvedStream]. */
    suspend fun resolveDebrid(candidate: VodCandidate, configuration: VodConfiguration): VodResolvedStream?
}
