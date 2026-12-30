package com.kenjigames.ivids.player.vod

import kotlin.math.ceil

/** The owner of a route supplies canonical raw-host keys and platform HTTP-date parsing, never proxy hosts. */
internal class VodCooldownPolicy(private val nowMillis: () -> Long, private val parseHttpDate: (String) -> Long? = { null }) {
    private val limited = mutableMapOf<String, Long>()
    fun remaining(host: String): Long {
        val now = nowMillis()
        limited.entries.removeAll { it.value <= now }
        val until = limited[host.lowercase()] ?: return 0
        return ceil((until.toDouble() - now.toDouble()) / 1000).toLong().coerceAtLeast(0)
    }
    fun retrySeconds(retryAfter: String?): Long {
        val value = retryAfter?.trim().orEmpty()
        if (value.isEmpty()) return 60
        val seconds = if (value.all { it in '0'..'9' }) value.toLongOrNull()
            else parseHttpDate(value)?.let { ceil((it.toDouble() - nowMillis().toDouble()) / 1000).toLong() }
        return seconds?.takeIf { it in 0..9_007_199_254_740_991L }?.coerceAtLeast(1) ?: 60
    }
    fun record429(host: String, retryAfter: String?): Long {
        val seconds = maxOf(remaining(host), retrySeconds(retryAfter))
        if (host.isNotBlank()) {
            val now = nowMillis()
            val duration = seconds.coerceAtMost(Long.MAX_VALUE / 1000) * 1000
            limited[host.lowercase()] = if (now > Long.MAX_VALUE - duration) Long.MAX_VALUE else now + duration
        }
        return seconds
    }
}
