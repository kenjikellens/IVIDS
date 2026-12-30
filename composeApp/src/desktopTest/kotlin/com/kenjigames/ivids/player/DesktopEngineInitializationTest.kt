package com.kenjigames.ivids.player

import kotlin.test.*

class DesktopEngineInitializationTest {
    @Test fun startupIsProcessOwnedAndAlreadyInitializedNeedsFxHandshake() {
        var worker: (() -> Unit)? = null
        var fx: (() -> Unit)? = null
        var starts = 0
        var keepAlive = 0
        val runtime = DesktopFxStartup(
            startup = { starts++; throw IllegalStateException("already initialized") },
            dispatch = { fx = it }, keepAlive = { keepAlive++ }, spawn = { worker = it })
        assertNull(runtime.existing())
        val first = runtime.start()
        assertSame(first,runtime.start())
        assertFalse(first.isDone)
        worker!!.invoke()
        assertEquals(1,starts)
        assertFalse(first.isDone)
        fx!!.invoke()
        assertEquals(true,first.getNow(false))
        assertEquals(1,keepAlive)
        assertSame(first,runtime.start())
    }

    @Test fun lateGlobalStartupCannotAllocateAfterEngineTimeoutOrClose() {
        val engine = DesktopEngineInitialization<Any>()
        assertTrue(engine.begin())
        assertFalse(engine.begin())
        assertTrue(engine.failIfPending())
        assertFalse(engine.claimAllocation())
        assertFalse(engine.publishReady())
        var closed = 0
        engine.closeWhenSettled { closed++ }
        assertEquals(1,closed)
        assertNull(engine.resource())
        assertFalse(engine.isReady())
    }

    @Test fun nestedEdtCloseWaitsForExactAllocationAndRetainsUntilRealRelease() {
        val engine = DesktopEngineInitialization<Any>()
        val panel = Any()
        assertTrue(engine.begin())
        assertTrue(engine.claimAllocation())
        var settled = 0
        engine.closeWhenSettled { settled++; assertSame(panel,engine.resource()) }
        assertEquals(0,settled)
        assertFalse(engine.allocated(panel))
        assertEquals(1,settled)
        assertFalse(engine.canConfigure())
        assertFalse(engine.publishReady())
        assertSame(panel,engine.resource())
        engine.clearReleased(Any())
        assertSame(panel,engine.resource())
        engine.clearReleased(panel)
        assertNull(engine.resource())
    }

    @Test fun readinessPublishesOnlyAfterSceneAndTimeoutCannotReviveFailedSurface() {
        val engine = DesktopEngineInitialization<Any>()
        val panel = Any()
        assertTrue(engine.begin()); assertTrue(engine.claimAllocation()); assertTrue(engine.allocated(panel))
        assertTrue(engine.canConfigure()); assertFalse(engine.isReady())
        assertTrue(engine.failIfPending())
        var published = false
        assertFalse(engine.publishReady { published = true })
        assertFalse(published)
        assertSame(panel,engine.resource())
        val next = DesktopEngineInitialization<Any>()
        assertTrue(next.begin()); assertTrue(next.claimAllocation()); assertTrue(next.allocated(panel))
        assertTrue(next.publishReady { published = true })
        assertTrue(published); assertTrue(next.isReady()); assertFalse(next.failIfPending())
        assertFalse(next.publishReady())
    }

    @Test fun repeatedSelectionWaitsUseOneDeadlineAndLateAllocationCannotRevive() {
        var now = 100L
        val engine = DesktopEngineInitialization<Any>(nowMs = { now }, timeoutMs = 8_000L)
        assertTrue(engine.begin())
        assertEquals(8_000L,engine.remainingMs())
        now += 3_000
        assertFalse(engine.begin()) // replacement selected while the first caller has cancelled
        assertEquals(5_000L,engine.remainingMs())
        assertTrue(engine.claimAllocation())
        val panel = Any()
        now += 4_999
        assertEquals(1L,engine.remainingMs())
        now++
        assertEquals(0L,engine.remainingMs())
        assertTrue(engine.didTimeOut())
        assertTrue(engine.result.isCompleted)
        assertFalse(engine.allocated(panel))
        assertFalse(engine.canConfigure())
        assertFalse(engine.publishReady())
        assertSame(panel,engine.resource())
    }

    @Test fun publicationCrossingOriginalDeadlineCannotAcknowledgeReady() {
        var now = 0L
        val engine = DesktopEngineInitialization<Any>(nowMs = { now }, timeoutMs = 10L)
        val panel = Any()
        assertTrue(engine.begin()); assertTrue(engine.claimAllocation()); assertTrue(engine.allocated(panel))
        now = 9L
        assertFalse(engine.publishReady { now = 10L })
        assertTrue(engine.didTimeOut())
        assertFalse(engine.isReady())
        assertSame(panel,engine.resource())
    }

    @Test fun throwingPublicationNeverAcknowledgesReadyOrDropsOwnedPanel() {
        val engine = DesktopEngineInitialization<Any>()
        val panel = Any()
        assertTrue(engine.begin()); assertTrue(engine.claimAllocation()); assertTrue(engine.allocated(panel))
        assertFalse(engine.publishReady { throw IllegalStateException("surface publish failed") })
        assertTrue(engine.didPublicationFail())
        assertFalse(engine.isReady())
        assertTrue(engine.result.isCompleted)
        assertSame(panel,engine.resource())
        assertFalse(engine.publishReady())
        engine.closeWhenSettled { assertSame(panel,engine.resource()) }
    }

    @Test fun failedRuntimeDoesNotRestartOrClaimReady() {
        var count = 0
        val runtime = DesktopFxStartup(startup = { count++; throw UnsupportedOperationException() },
            dispatch = { error("not already-started") }, keepAlive = { error("not ready") }, spawn = { it() })
        val first = runtime.start()
        assertEquals(false,first.getNow(true))
        assertSame(first,runtime.start())
        assertEquals(1,count)
    }
}
