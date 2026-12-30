package com.kenjigames.ivids.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** One nonblocking closure result, shared by ordinary close and the explicit handoff. */
internal class DesktopCloseReceipt {
    private var current: CompletableDeferred<Boolean>? = null
    private var result: Boolean? = null

    @Synchronized fun begin(retryFailed: Boolean): CompletableDeferred<Boolean>? {
        if (current != null && (result != false || !retryFailed)) return null
        result = null
        return CompletableDeferred<Boolean>().also { current = it }
    }

    @Synchronized fun complete(receipt: CompletableDeferred<Boolean>, released: Boolean) {
        if (current !== receipt || result != null) return
        result = released
        receipt.complete(released)
    }

    fun snapshot(): CompletableDeferred<Boolean>? = synchronized(this) { current }

    suspend fun await(timeoutMs: Long): Boolean {
        val pending = snapshot() ?: return false
        return withTimeoutOrNull(timeoutMs) { pending.await() } == true
    }

    @Synchronized fun released() = result == true
}
