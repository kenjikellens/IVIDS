package com.kenjigames.ivids.livetv

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import com.kenjigames.ivids.home.HomeLayout
import kotlin.test.*

/** Renders the real shared guide offscreen. The test preview is an owned composable, not a decoder. */
@OptIn(ExperimentalComposeUiApi::class)
class LiveGuideVisitCompositionTest {
    @Test fun delayedGuideMountsExactPreviewAndSameVisitRetainsSlotsAcrossSelectionAndResize() {
        var guide by mutableStateOf(LiveGuide(emptyList()))
        var visible by mutableStateOf(true)
        var ui: LiveGuideUiState? = null
        var mounts = 0
        var disposals = 0
        var last: LiveChannel? = null
        val navigation = object : LiveNavigation {
            override fun play(channel: LiveChannel, channels: List<LiveChannel>) = Unit
            override fun back() = Unit
            override fun settings() = Unit
            override fun favorite(channel: LiveChannel, enabled: Boolean) = Unit
        }
        val scene = ImageComposeScene(1280,720,layoutDirection = LayoutDirection.Ltr) {
            val state = key(guide) { rememberLiveGuideUiState(guide) }
            SideEffect { ui = state }
            if (visible) {
                val screen = remember(guide) { LiveScreen(guide,HomeLayout.Desktop,navigation) }
                screen.Content(state) { channel ->
                    DisposableEffect(Unit) { mounts++; onDispose { disposals++ } }
                    SideEffect { last = channel }
                }
            }
        }
        var frame = 0L
        fun render() {
            Snapshot.sendApplyNotifications()
            repeat(4) { frame += 16_666_667L; scene.render(frame).close() }
        }
        try {
            render()
            assertEquals(0,mounts)
            val first = LiveChannel("live_same","Fixture A","https://fixture.invalid/a.m3u8",group="News")
            val second = LiveChannel("live_same","Fixture B","https://fixture.invalid/b.m3u8",group="News")
            val ready = LiveGuide(listOf(first,second))
            ready.restore(LiveGuideState("genre:news","Fixture",second.id,1,second.url))
            guide = ready
            render()
            assertSame(second,last)
            assertEquals(1,mounts)
            assertEquals(0,disposals)
            val readyUi = checkNotNull(ui)
            ready.select(first)
            render()
            assertSame(first,last)
            assertEquals(1,mounts)
            assertEquals(0,disposals)
            assertSame(readyUi,ui)
            scene.constraints = Constraints(maxWidth = 640,maxHeight = 720)
            render()
            assertSame(first,last)
            assertEquals(1,mounts)
            assertEquals(0,disposals)
            assertSame(readyUi,ui)
            visible = false
            render()
            assertEquals(1,disposals)
            visible = true
            render()
            assertSame(first,last)
            assertSame(readyUi,ui)
            assertEquals(2,mounts)
        } finally { scene.close() }
    }
}
