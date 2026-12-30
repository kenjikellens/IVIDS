package com.kenjigames.ivids.player

import kotlin.test.*

class LiveDrawerHeaderPolicyTest {
    @Test fun fitsLargeAndSmallDrawerWithoutEllipsis() {
        assertEquals(LiveDrawerHeaderFit(23f, false), LiveDrawerHeaderPolicy.fit(240, 23f) { (it * 8).toInt() })
        assertEquals(LiveDrawerHeaderFit(18f, false), LiveDrawerHeaderPolicy.fit(150, 23f) { (it * 8).toInt() })
        assertEquals(LiveDrawerHeaderFit(16f, true), LiveDrawerHeaderPolicy.fit(100, 23f) { (it * 8).toInt() })
    }
}
