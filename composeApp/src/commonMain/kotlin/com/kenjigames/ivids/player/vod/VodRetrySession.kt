package com.kenjigames.ivids.player.vod

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** State transition emitted by [VodRetrySession] for the UI playback controller. */
internal sealed interface VodNext {
    /** Instructs the player to start native playback for [attempt]. */
    class Play(val attempt: VodAttempt) : VodNext

    /** Instructs the player to switch to embedded web playback using [result]. */
    class Embed(val result: VodTierResult.Embedded) : VodNext

    /** Reports failure of an explicit manual candidate selection without auto-fallback. */
    class ManualFailure(val candidate: VodCandidate?, val status: Int?) : VodNext

    /** Reports failure to resolve or start a manually triggered [tier]. */
    class TierFailure(val tier: VodTier, val status: Int?) : VodNext

    /** Indicates an outdated async result that must be ignored by the caller. */
    data object Stale : VodNext
}

/** One route/owner session. Call on the owner's serialized UI dispatcher; every suspend boundary rechecks its generation. */
internal class VodRetrySession(private val resolver: VodResolver, plan: VodPlaybackPlan) {
    private val owner = plan.owner
    private val order = plan.order.toList()
    private val tiers = plan.results.toMutableMap()
    private val initial = plan.active
    private var generation = 0L
    private var closed = false
    private var started = false
    private var active: VodAttempt? = null
    private var pending: Job? = null
    private var firstIndex = 0
    private var directRefreshes = 0
    init { require(owner == resolver.configuration.owner && plan.media == resolver.media) }

    /** Returns the resolved candidate list currently cached for [tier]. */
    fun candidates(tier: VodTier): List<VodCandidate> = (tiers[tier] as? VodTierResult.Native)?.candidates.orEmpty()

    /** Verifies that [token] still matches the active generation and profile owner. */
    private fun current(token: Long) = !closed && generation == token && resolver.isOwnerCurrent()

    /** Advances [generation] and cancels any superseded in-flight tier lookup. */
    private fun begin(): Long {
        generation++
        active = null
        pending?.cancel(); pending = null
        return generation
    }

    /** Closes the retry session and cancels any pending resolution job. */
    fun close() { closed = true; begin() }

    /** Each provider operation is a child of this call, never a caller/route job. Superseding it cancels only that lookup. */
    private suspend fun <T> operation(token: Long, block: suspend () -> T): T? = coroutineScope {
        if (!current(token)) return@coroutineScope null
        val child = async(start = CoroutineStart.LAZY) { block() }
        pending = child
        try {
            val result = child.await()
            if (current(token)) result else null
        } catch (cancelled: CancellationException) {
            if (current(token)) throw cancelled else null
        } finally { if (pending === child) pending = null }
    }

    /** Constructs a [VodNext.Play] transition when [token] remains current. */
    private fun play(tier: VodTier, index: Int, candidate: VodCandidate, stream: VodResolvedStream,
                     token: Long, manual: Boolean): VodNext {
        if (!current(token)) return VodNext.Stale
        val attempt = VodAttempt(owner, token, tier, index, candidate, stream, manual)
        active = attempt
        return VodNext.Play(attempt)
    }

    /** Begins playback from the initial [VodPlaybackPlan] once per session. */
    fun start(): VodNext {
        if (started) return VodNext.Stale
        started = true
        val token = begin()
        if (!current(token)) return VodNext.Stale
        return when (initial) {
            is VodTierResult.Embedded -> VodNext.Embed(initial)
            is VodTierResult.Native -> {
                val index = initial.selectedIndex ?: return VodNext.Embed(resolver.embed())
                firstIndex = index
                play(initial.tier, index, initial.candidates[index], checkNotNull(initial.selectedStream), token, false)
            }
        }
    }

    /** User explicitly opens an unresolved tier. Reuse its resolved result; lookup only the chosen tier.
     * Like the existing web tier button, activation begins automatic retry within this tier, unlike a numbered choice.
     */
    suspend fun triggerTier(tier: VodTier): VodNext {
        if (closed || !resolver.isOwnerCurrent()) return VodNext.Stale
        if (!started || tier == VodTier.Embed || tier !in order) return VodNext.TierFailure(tier, null)
        val token = begin()
        val cached = tiers[tier] as? VodTierResult.Native
        val result = if (cached?.selectedStream != null) cached
            else operation(token) { resolver.safeTier(tier) } as? VodTierResult.Native
        if (!current(token)) return VodNext.Stale
        val index = result?.selectedIndex ?: return VodNext.TierFailure(tier, null)
        val stream = result.selectedStream ?: return VodNext.TierFailure(tier, null)
        if (resolver.blocked(stream)) return VodNext.TierFailure(tier, 429)
        tiers[tier] = result
        firstIndex = index
        directRefreshes = 0
        return play(tier, index, result.candidates[index], stream, token, false)
    }

    /** User chooses one exact candidate. Failure returns to this selection, never an automatic alternate. */
    suspend fun select(tier: VodTier, index: Int): VodNext {
        val token = begin()
        if (!current(token)) return VodNext.Stale
        val candidate = candidates(tier).getOrNull(index) ?: return VodNext.ManualFailure(null, null)
        val result = operation(token) { safeCandidate(candidate) } ?: return VodNext.Stale
        if (!current(token)) return VodNext.Stale
        return when (result) {
            is VodCandidateResolution.Ready -> play(tier, index, candidate, result.stream, token, true)
            VodCandidateResolution.CooledDown -> VodNext.ManualFailure(candidate, 429)
            VodCandidateResolution.Unavailable -> VodNext.ManualFailure(candidate, null)
        }
    }

    /** Switches the active session directly to embed server [id]. */
    fun selectEmbed(id: String): VodNext {
        val token = begin()
        if (!current(token)) return VodNext.Stale
        val original = resolver.embed()
        val server = original.servers.firstOrNull { it.id == id } ?: return VodNext.ManualFailure(null, null)
        return VodNext.Embed(VodTierResult.Embedded(original.servers, server))
    }

    /** Resolves [candidate] while propagating cancellation and mapping unexpected errors to [VodCandidateResolution.Unavailable]. */
    private suspend fun safeCandidate(candidate: VodCandidate): VodCandidateResolution = try { resolver.resolveCandidate(candidate) }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { VodCandidateResolution.Unavailable }

    /** Direct wraps once, Debrid has the original six-candidate fallback bound; refresh only appends unseen URLs. */
    suspend fun failed(attempt: VodAttempt, status: Int? = null, retryAfter: String? = null): VodNext {
        if (active !== attempt || !current(attempt.generation)) return VodNext.Stale
        active = null
        val token = attempt.generation
        if (status == 429) resolver.record429(attempt.stream, retryAfter)
        if (attempt.manual) return VodNext.ManualFailure(attempt.candidate, status)
        val tier = attempt.tier
        var rows = candidates(tier)
        val end = if (tier == VodTier.DirectHttp) rows.size + firstIndex else minOf(rows.size, 6)
        val offset = if (attempt.index < firstIndex) rows.size else 0
        if (rows.isNotEmpty()) for (next in attempt.index + offset + 1 until end) {
            val index = next % rows.size
            val candidate = rows[index]
            if (resolver.blocked(candidate) || (status == 429 && candidate.raw.url.isEmpty())) continue
            val stream = (operation(token) { safeCandidate(candidate) } as? VodCandidateResolution.Ready)?.stream
            if (!current(token)) return VodNext.Stale
            if (stream != null) return play(tier, index, candidate, stream, token, false)
        }
        if (tier == VodTier.DirectHttp && status != 429 && directRefreshes < 4) {
            directRefreshes++
            val fresh = operation(token) { resolver.safeTier(tier) } as? VodTierResult.Native
            if (!current(token)) return VodNext.Stale
            val known = rows.mapTo(HashSet()) { it.raw.url }
            val extra = fresh?.candidates.orEmpty().filter { known.add(it.raw.url) }
            val firstNew = rows.size
            rows = rows + extra
            tiers[tier] = VodTierResult.Native(tier, rows, null, null)
            for (index in firstNew until rows.size) {
                val candidate = rows[index]
                if (resolver.blocked(candidate)) continue
                val stream = (operation(token) { safeCandidate(candidate) } as? VodCandidateResolution.Ready)?.stream
                if (!current(token)) return VodNext.Stale
                if (stream != null) {
                    firstIndex = 0
                    return play(tier, index, candidate, stream, token, false)
                }
            }
        }
        for (nextTier in order.drop((order.indexOf(tier) + 1).coerceAtLeast(0))) {
            currentCoroutineContext().ensureActive()
            val cached = tiers[nextTier]
            val result = if (cached is VodTierResult.Native && cached.selectedStream != null) cached
                else operation(token) { resolver.safeTier(nextTier) }
            if (!current(token)) return VodNext.Stale
            if (result == null) continue
            tiers[nextTier] = result
            when (result) {
                is VodTierResult.Embedded -> return VodNext.Embed(result)
                is VodTierResult.Native -> {
                    val index = result.selectedIndex ?: continue
                    val stream = result.selectedStream ?: continue
                    if (resolver.blocked(stream)) continue
                    firstIndex = index
                    return play(nextTier, index, result.candidates[index], stream, token, false)
                }
            }
        }
        return if (current(token)) VodNext.Embed(resolver.embed()) else VodNext.Stale
    }
}
