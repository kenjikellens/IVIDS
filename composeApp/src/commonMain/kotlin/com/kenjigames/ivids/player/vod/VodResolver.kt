package com.kenjigames.ivids.player.vod

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Production source manager: one ordered, cancellable plan using the existing provider port. */
internal class VodResolver(val configuration: VodConfiguration, val media: VodMediaIdentity,
                           private val provider: VodProviderPort, private val cooldown: VodCooldownPolicy,
                           private val ownerCurrent: (String) -> Boolean) {
    /** Returns true when this resolver's [configuration] owner still owns active playback. */
    fun isOwnerCurrent() = ownerCurrent(configuration.owner)

    /** Ensures the coroutine is active and the profile owner has not changed. */
    private suspend fun ensureCurrent() {
        currentCoroutineContext().ensureActive()
        if (!isOwnerCurrent()) throw CancellationException("Inactive VOD owner")
    }

    /** Reports whether [candidate]'s host is currently on HTTP 429 cooldown. */
    fun blocked(candidate: VodCandidate) = cooldown.remaining(provider.canonicalHost(candidate.raw.url)) > 0

    /** Reports whether [stream]'s canonical host is currently on HTTP 429 cooldown. */
    fun blocked(stream: VodResolvedStream) = cooldown.remaining(stream.hostKey) > 0

    /** Records an HTTP 429 cooldown window for [stream] using optional [retryAfter] metadata. */
    fun record429(stream: VodResolvedStream, retryAfter: String?) = cooldown.record429(stream.hostKey, retryAfter)

    /** Builds the fallback [VodTierResult.Embedded] descriptor from [configuration]. */
    fun embed() = VodTierResult.Embedded(configuration.servers, configuration.selectedEmbed)

    /** No new lookup for direct URLs; the injected port maps to the existing authorized transport. */
    suspend fun resolveCandidate(candidate: VodCandidate): VodCandidateResolution {
        ensureCurrent()
        if (blocked(candidate)) return VodCandidateResolution.CooledDown
        val resolved = when (candidate.tier) {
            VodTier.DirectHttp -> provider.directStream(candidate, configuration)
            VodTier.Debrid -> provider.resolveDebrid(candidate, configuration)
            VodTier.Embed -> null
        }
        ensureCurrent()
        return when {
            resolved == null -> VodCandidateResolution.Unavailable
            blocked(resolved) -> VodCandidateResolution.CooledDown
            else -> VodCandidateResolution.Ready(resolved)
        }
    }

    /** Resolves candidates and selects the first playable stream for [tier]. */
    suspend fun resolveTier(tier: VodTier): VodTierResult? {
        ensureCurrent()
        if (tier == VodTier.Embed) return embed().takeIf { it.servers.isNotEmpty() }
        if (media.imdbId.isBlank()) return null
        if (tier == VodTier.DirectHttp && !configuration.hasDirectAddon) return null
        if (tier == VodTier.Debrid) {
            if (!configuration.hasDebridAddon || !provider.hasDebridCredentials(configuration)) return null
            ensureCurrent()
            if (!provider.hasDebridPremium(configuration)) return null
        }
        ensureCurrent()
        val raw = provider.lookup(tier, media, configuration)
        ensureCurrent()
        val candidates = if (tier == VodTier.DirectHttp) VodCandidateRanking.direct(raw) else VodCandidateRanking.debrid(raw)
        if (candidates.isEmpty()) return null
        val limit = if (tier == VodTier.Debrid) minOf(candidates.size, 4) else candidates.size
        for (index in 0 until limit) {
            val stream = (resolveCandidate(candidates[index]) as? VodCandidateResolution.Ready)?.stream ?: continue
            return VodTierResult.Native(tier, candidates, index, stream)
        }
        // Web keeps cooled-down direct candidates visible; a non-playable Debrid tier is unavailable.
        return if (tier == VodTier.DirectHttp) VodTierResult.Native(tier, candidates, null, null) else null
    }

    /** Resolves [tier] while propagating cancellation and mapping unexpected errors to null. */
    suspend fun safeTier(tier: VodTier): VodTierResult? {
        val result = try { resolveTier(tier) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        ensureCurrent()
        return result
    }

    /** Evaluates tiers in configured order until the first playable native or embed plan is found. */
    suspend fun resolveInitial(onTier: (VodTier) -> Unit = {}): VodPlaybackPlan {
        val results = linkedMapOf<VodTier, VodTierResult>()
        for (tier in configuration.order) {
            ensureCurrent()
            onTier(tier)
            val result = safeTier(tier)
            ensureCurrent()
            if (result == null) continue
            results[tier] = result
            if (result is VodTierResult.Embedded || (result is VodTierResult.Native && result.selectedStream != null))
                return VodPlaybackPlan(configuration.owner, media, configuration.order, results.toMap(), result)
        }
        ensureCurrent()
        return VodPlaybackPlan(configuration.owner, media, configuration.order, results.toMap(), embed())
    }
}
