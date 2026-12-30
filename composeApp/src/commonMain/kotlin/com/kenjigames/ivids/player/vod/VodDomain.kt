package com.kenjigames.ivids.player.vod

import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.player.StreamSource

internal enum class VodTier(val wireId: String) {
    DirectHttp("direct_http"), Embed("embed_servers"), Debrid("debrid_primary");
    companion object {
        fun fromWire(id: String): VodTier? = entries.firstOrNull { it.wireId == if (id == "debrid_backup") "direct_http" else id }
    }
}

/** An already resolved catalog identity. The source manager never starts a second catalog request. */
internal data class VodMediaIdentity(val tmdbId: String, val mediaType: String, val imdbId: String,
                                     val season: Int = 1, val episode: Int = 1) {
    init { require(tmdbId.isNotBlank() && mediaType in listOf("movie", "tv") && season >= 0 && episode > 0) }
}

/** Owner-bound, immutable snapshot of the existing settings. No API credentials are transferred. */
internal class VodConfiguration(val owner: String, settings: ProfileSettings, credentialConfigured: Boolean) {
    val order = VodTierPolicy.order(settings.playbackSourceOrder, settings.hasCustomSourceOrder, credentialConfigured)
    val servers: List<Source> = settings.playerProviders.toList()
    private val playerBase = settings.playerBaseUrl.trimEnd('/')
    val selectedEmbed: Source? = servers.firstOrNull { it.url == playerBase } ?: servers.firstOrNull()
    val addons = settings.debridConfig
    val hasDirectAddon = addons.httpAddonUrl.isNotBlank()
    val hasDebridAddon = addons.primaryAddonUrl.isNotBlank()
    init { require(owner.isNotBlank()) }
    override fun toString() = "VodConfiguration"
}

internal object VodTierPolicy {
    private val standard = listOf(VodTier.DirectHttp, VodTier.Embed, VodTier.Debrid)
    fun order(saved: List<String>, custom: Boolean, credentialConfigured: Boolean): List<VodTier> {
        val default = if (credentialConfigured) listOf(VodTier.DirectHttp, VodTier.Debrid, VodTier.Embed) else standard
        return if (!custom) default else (saved.mapNotNull { VodTier.fromWire(it) } + standard).distinct()
    }
}

/** A provider payload already obtained by an authorized platform port. Never log URLs or opaque references. */
internal class VodRawCandidate(val url: String = "", val name: String = "", val title: String = "",
                               val description: String = "", val providerReference: String? = null,
                               val fileIndex: Int? = null) {
    override fun toString() = "VodRawCandidate"
}

internal class VodCandidate(val tier: VodTier, val originalIndex: Int, val label: String, val score: Int,
                            val raw: VodRawCandidate) {
    override fun toString() = "VodCandidate"
}

/** Platform-owned canonical host belongs to the actual transport, not a local proxy address. */
internal class VodResolvedStream(val source: StreamSource, val hostKey: String) {
    override fun toString() = "VodResolvedStream"
}

internal sealed interface VodCandidateResolution {
    class Ready(val stream: VodResolvedStream) : VodCandidateResolution
    data object CooledDown : VodCandidateResolution
    data object Unavailable : VodCandidateResolution
}

internal class VodAttempt(val owner: String, val generation: Long, val tier: VodTier, val index: Int,
                          val candidate: VodCandidate, val stream: VodResolvedStream, val manual: Boolean) {
    override fun toString() = "VodAttempt"
}

internal sealed interface VodTierResult {
    val tier: VodTier
    class Native(override val tier: VodTier, val candidates: List<VodCandidate>,
                 val selectedIndex: Int?, val selectedStream: VodResolvedStream?) : VodTierResult {
        init { require((selectedIndex == null) == (selectedStream == null)); require(selectedIndex == null || selectedIndex in candidates.indices) }
        override fun toString() = "VodTierResult.Native"
    }
    class Embedded(val servers: List<Source>, val selected: Source?) : VodTierResult {
        override val tier = VodTier.Embed
        override fun toString() = "VodTierResult.Embedded"
    }
}

internal class VodPlaybackPlan(val owner: String, val media: VodMediaIdentity, val order: List<VodTier>,
                               val results: Map<VodTier, VodTierResult>, val active: VodTierResult) {
    override fun toString() = "VodPlaybackPlan"
}

/** The actual platform later supplies the existing approved provider transport and secure credential boundary. */
internal interface VodProviderPort {
    suspend fun lookup(tier: VodTier, media: VodMediaIdentity, configuration: VodConfiguration): List<VodRawCandidate>
    suspend fun hasDebridCredentials(configuration: VodConfiguration): Boolean
    suspend fun hasDebridPremium(configuration: VodConfiguration): Boolean
    fun canonicalHost(rawUrl: String): String
    /** Direct mapping must use the existing authorized transport/proxy policy and must not fetch. */
    fun directStream(candidate: VodCandidate, configuration: VodConfiguration): VodResolvedStream?
    suspend fun resolveDebrid(candidate: VodCandidate, configuration: VodConfiguration): VodResolvedStream?
}
