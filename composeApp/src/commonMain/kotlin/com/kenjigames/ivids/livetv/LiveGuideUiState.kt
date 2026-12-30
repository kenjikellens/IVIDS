package com.kenjigames.ivids.livetv

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** One screen's scroll state remains owned by the guide, not its current viewport arrangement. */
class LiveGuideUiState(
    val categoryScroll: LazyListState,
    val channelScroll: LazyListState,
    val detailScroll: ScrollState
)

/** Initializes from the existing selection while retaining positions during resizing. */
@Composable
fun rememberLiveGuideUiState(categoryIndex: Int, channelIndex: Int): LiveGuideUiState {
    val category = rememberLazyListState(categoryIndex.coerceAtLeast(0))
    val channel = rememberLazyListState(channelIndex.coerceAtLeast(0))
    val detail = rememberScrollState()
    return remember(category, channel, detail) { LiveGuideUiState(category, channel, detail) }
}

/** Initializes once per guide so temporary fullscreen playback cannot discard its scroll offsets. */
@Composable
fun rememberLiveGuideUiState(guide: LiveGuide): LiveGuideUiState = rememberLiveGuideUiState(
    remember(guide) { guide.categories.indexOfFirst { it.key == guide.categoryKey } },
    remember(guide) { guide.selected?.let(guide.filteredChannels::indexOf) ?: 0 }
)
