package com.kenjigames.ivids.player

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class DesktopCloseReceiptTest {
    @Test fun pendingTimeoutFailedReleaseAndLateReceiptCannotAuthorizeHandoff() = runBlocking {
        val receipt = DesktopCloseReceipt()
        val first = assertNotNull(receipt.begin(false))
        assertNull(receipt.begin(false))
        assertFalse(receipt.await(1))
        receipt.complete(first, false)
        assertFalse(receipt.await(5))
        assertNull(receipt.begin(false))
        val retry = assertNotNull(receipt.begin(true))
        receipt.complete(first, true) // stale result cannot complete retry
        assertFalse(receipt.await(1))
        receipt.complete(retry, true)
        assertTrue(receipt.await(5))
        assertTrue(receipt.released())
    }

    @Test fun failedResourceRetainsOnlyItsHandleForExplicitRetry() {
        var failed = true
        var successfulCalls = 0
        val decoder = RetiringResource<String> { if (failed) error("failed") }
        val proxy = RetiringResource<String> { successfulCalls++ }
        decoder.value = "decoder"; proxy.value = "proxy"
        assertFalse(decoder.release()); assertTrue(proxy.release())
        assertEquals("decoder", decoder.value); assertNull(proxy.value)
        failed = false
        assertTrue(decoder.release()); assertTrue(proxy.release())
        assertNull(decoder.value); assertEquals(1, successfulCalls)
    }
}
