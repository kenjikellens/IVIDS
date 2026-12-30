package com.kenjigames.ivids.livetv

import androidx.compose.ui.unit.dp
import com.kenjigames.ivids.home.HomeLayout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveGuideLayoutPolicyTest {
    private val policy = LiveGuideLayoutPolicy()

    @Test
    fun portraitAndShortViewportKeepPreviewAndTouchableRows() {
        for ((width, height) in listOf(360 to 800, 360 to 360, 360 to 300, 500 to 800, 900 to 1200)) {
            val metrics = policy.resolve(GuideViewport(width.dp, height.dp, HomeLayout.Phone))
            assertEquals(GuideLayoutMode.CompactPortrait, metrics.mode)
            assertTrue(metrics.previewMaxHeight >= 48.dp)
            assertTrue(metrics.rowHeight >= 48.dp && metrics.actionSize >= 48.dp)
            assertEquals(0.dp, metrics.railWidth)
        }
    }

    @Test
    fun landscapeMobileAndCompactDesktopHaveTwoPositiveColumns() {
        for ((width, height) in listOf(640 to 360, 800 to 480)) {
            val metrics = policy.resolve(GuideViewport(width.dp, height.dp, HomeLayout.Phone))
            assertEquals(GuideLayoutMode.CompactLandscape, metrics.mode)
            assertTrue(metrics.channelWidth >= 208.dp)
            assertTrue(width.dp - metrics.padding * 2 - metrics.channelWidth - metrics.gap >= 216.dp)
            assertTrue(metrics.previewMaxHeight > 0.dp)
        }
    }

    @Test
    fun wideDesktopAndTelevisionHaveRailAndReadableSpecificSizing() {
        for ((width, height, layout) in listOf(Triple(1280,720,HomeLayout.Desktop),
            Triple(1920,1080,HomeLayout.Television), Triple(2560,1220,HomeLayout.Desktop))) {
            val metrics = policy.resolve(GuideViewport(width.dp,height.dp,layout))
            val tv = layout == HomeLayout.Television
            assertEquals(if (tv) GuideLayoutMode.WideTV else GuideLayoutMode.WideDesktop,metrics.mode)
            assertTrue(metrics.railWidth >= if (tv) 210.dp else 170.dp)
            assertTrue(metrics.channelWidth >= if (tv) 340.dp else 280.dp)
            assertTrue(width.dp - metrics.padding * 2 - metrics.gap * 2 - metrics.railWidth -
                metrics.channelWidth >= if (tv) 360.dp else 320.dp)
            assertTrue(!tv || metrics.rowHeight >= 64.dp)
        }
    }
}
