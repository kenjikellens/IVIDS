package com.kenjigames.ivids.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.serialization.json.*
import kotlin.test.*

/** An actual result grid receives an empty partial page and then displays the merged page in visual order. */
@OptIn(ExperimentalComposeUiApi::class)
class CatalogSearchResultsCompositionTest {
    @Test fun emptyPartialPageLoadsNextAndTheDisplayedCardsHaveMergedOrder() {
        fun row(id: String, popularity: Int) = buildJsonObject { put("id", id); put("popularity", popularity) }
        val page = CatalogDiscoveryMerge.combine(listOf(
            CatalogDiscoveryBatch("movie", listOf(row("1", 50), row("2", 10)), false),
            CatalogDiscoveryBatch("tv", listOf(row("1", 90)), false)), "popularity.desc") { raw, type ->
            val id = raw.getValue("id").jsonPrimitive.content
            HomeTitle("$type:$id", "", id, type)
        }
        var displayed by mutableStateOf(CatalogSearchPage(emptyList(), true))
        var requested = 0
        val clicked = mutableListOf<HomeTitle>()
        val scene = ImageComposeScene(360, 480, layoutDirection = LayoutDirection.Ltr) {
            MaterialTheme {
                CatalogSearchResults.Content(displayed.items, displayed.hasMore, false, true,
                    HomeLayout.Phone, rememberLazyGridState(), null, false,
                    { _, fallback -> fallback }, { clicked += it }, { requested++; displayed = page },
                    Modifier.fillMaxSize())
            }
        }
        var frame = 0L
        fun render() {
            Snapshot.sendApplyNotifications()
            repeat(4) { frame += 16_666_667L; scene.render(frame).close() }
        }
        fun click(x: Float, y: Float) {
            val point = Offset(x, y)
            scene.sendPointerEvent(PointerEventType.Press, point, button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, point, button = PointerButton.Primary)
            render()
        }
        try {
            render()
            click(60f, 24f) // Real Load more control on the otherwise empty grid.
            assertEquals(1, requested)
            assertTrue(clicked.isEmpty())
            // Fixed width 360 at density 1 -> three 112dp phone cells separated by 12dp.
            click(56f, 50f)
            click(180f, 50f)
            click(304f, 50f)
            assertEquals(listOf("tv:1", "movie:1", "movie:2"), clicked.map { it.title })
            assertEquals(1, requested)
        } finally { scene.close() }
    }
}
