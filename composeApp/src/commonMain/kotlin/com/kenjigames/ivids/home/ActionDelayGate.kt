package com.kenjigames.ivids.home

/** Enforces the configured minimum response delay between interactive navigation actions. */
class ActionDelayGate(private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    private var lastAcceptedAtMs: Long = 0L

    /** Returns `true` and records the action timestamp when at least [delayMs] milliseconds have elapsed. */
    fun tryAcquire(delayMs: Int): Boolean {
        val threshold = delayMs.coerceAtLeast(0)
        if (threshold == 0) return true
        val now = nowMs()
        if (lastAcceptedAtMs != 0L && now - lastAcceptedAtMs < threshold) return false
        lastAcceptedAtMs = now
        return true
    }
}
