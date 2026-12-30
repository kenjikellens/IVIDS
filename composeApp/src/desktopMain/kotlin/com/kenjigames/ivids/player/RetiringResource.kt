package com.kenjigames.ivids.player

/** Retain the failed handle until a later explicit cleanup attempt succeeds. */
internal class RetiringResource<T : Any>(private val dispose: (T) -> Unit) {
    var value: T? = null
    fun release(): Boolean {
        val owned = value ?: return true
        return runCatching { dispose(owned); value = null }.isSuccess
    }
}
