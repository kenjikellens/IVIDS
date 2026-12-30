package com.kenjigames.ivids.player

import kotlinx.coroutines.CompletableDeferred

internal enum class DesktopFxStage { RUNTIME_READY, RUNTIME_FAILED, PANEL_ALLOCATED, PANEL_FAILED, SCENE_READY, SCENE_FAILED, WAIT_TIMEOUT }

/** Retains the exact surface through asynchronous allocation, timeout, and closure. */
internal class DesktopEngineInitialization<P : Any>(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
                                                     private val timeoutMs: Long = 8_000L) {
    init { require(timeoutMs > 0) }
    private var startedAt = 0L
    private var timedOut = false
    private var publicationFailed = false
    private var started = false
    private var allocating = false
    private var terminal = false
    private var ready = false
    private var retained: P? = null
    private var settled: (() -> Unit)? = null
    val result = CompletableDeferred<Boolean>()

    @Synchronized fun begin(): Boolean {
        if (started || terminal) return false
        started = true
        startedAt = nowMs()
        return true
    }

    @Synchronized fun claimAllocation(): Boolean {
        expireIfNeeded()
        if (!started || terminal || allocating || retained != null) return false
        allocating = true
        return true
    }

    /** A nested EDT event loop may request close before JFXPanel returns. Never lose that allocation. */
    fun allocated(value: P?): Boolean {
        val (proceed, callback) = synchronized(this) {
            check(allocating)
            allocating = false
            retained = value
            expireIfNeeded()
            if (value == null) { terminal = true; result.complete(false) }
            val callback = settled.also { settled = null }
            (!terminal && value != null) to callback
        }
        callback?.invoke()
        return proceed
    }

    @Synchronized fun canConfigure(): Boolean { expireIfNeeded(); return !terminal && retained != null }
    @Synchronized fun publishReady(publish: () -> Unit = {}): Boolean {
        expireIfNeeded()
        if (terminal || retained == null || ready) return false
        try { publish() }
        catch (_: Exception) { publicationFailed = true; fail(); return false }
        catch (_: LinkageError) { publicationFailed = true; fail(); return false }
        // Both actual publication and the original deadline must succeed before acknowledging readiness.
        expireIfNeeded()
        if (terminal) return false
        ready = true
        result.complete(true)
        return true
    }
    @Synchronized fun isReady(): Boolean { expireIfNeeded(); return ready && !terminal }
    @Synchronized fun didTimeOut(): Boolean { expireIfNeeded(); return timedOut }
    @Synchronized fun didPublicationFail() = publicationFailed

    /** Every caller shares the first attempt's monotonic budget, independent of selection cancellation. */
    @Synchronized fun remainingMs(): Long {
        expireIfNeeded()
        return if (!started || terminal || ready) 0L else remainingUnchecked()
    }
    private fun remainingUnchecked() = (timeoutMs - (nowMs() - startedAt).coerceAtLeast(0L)).coerceAtLeast(0L)
    private fun expireIfNeeded() {
        if (started && !ready && !terminal && remainingUnchecked() == 0L) { timedOut = true; fail() }
    }
    @Synchronized fun resource(): P? = retained

    @Synchronized fun expireBudget(): Boolean {
        expireIfNeeded()
        return timedOut
    }

    @Synchronized fun failIfPending(): Boolean {
        expireIfNeeded()
        if (ready || terminal) return false
        fail()
        return true
    }

    @Synchronized fun fail() {
        terminal = true
        ready = false
        result.complete(false)
    }

    /** A close may only claim no resource after any in-flight Swing allocation has settled. */
    fun closeWhenSettled(callback: () -> Unit) {
        val now = synchronized(this) {
            fail()
            if (allocating) { check(settled == null); settled = callback; false } else true
        }
        if (now) callback()
    }

    @Synchronized fun clearReleased(value: P) { if (retained === value) retained = null }
}
