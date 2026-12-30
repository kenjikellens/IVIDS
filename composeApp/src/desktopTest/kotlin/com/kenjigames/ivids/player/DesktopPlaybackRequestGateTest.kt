package com.kenjigames.ivids.player

import kotlin.test.*

class DesktopPlaybackRequestGateTest {
    @Test fun queuedAndDelayedRequestsAreInvalidatedOnSelectionStopAndClose() {
        val gate = DesktopPlaybackRequestGate()
        val first = gate.next()
        val second = gate.next()
        assertFalse(gate.current(first))
        assertTrue(gate.current(second))
        assertEquals(second, gate.capture())
        gate.invalidate()
        assertFalse(gate.current(second))
        val third = gate.next()
        assertTrue(gate.current(third))
        assertTrue(gate.close())
        assertFalse(gate.current(third))
        assertNull(gate.capture())
        assertFalse(gate.close())
        assertFailsWith<IllegalStateException> { gate.next() }
    }
}
