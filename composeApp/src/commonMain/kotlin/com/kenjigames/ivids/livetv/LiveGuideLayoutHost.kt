package com.kenjigames.ivids.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

data class GuideCategoryPlacement(val horizontal: Boolean, val modifier: Modifier)
data class GuideDetailPlacement(val modifier: Modifier, val videoSize: Modifier)

/** Packs the same content slots into responsive arrangements while moving, not remaking, the preview. */
@Composable
fun LiveGuideLayoutHost(
    metrics: GuideLayoutMetrics,
    uiState: LiveGuideUiState,
    hasDetails: Boolean,
    panelColor: Color,
    panelShape: Shape,
    toolbar: @Composable () -> Unit,
    categories: @Composable (GuideCategoryPlacement) -> Unit,
    channels: @Composable (Modifier) -> Unit,
    details: @Composable (GuideDetailPlacement) -> Unit
) {
    val currentCategories = rememberUpdatedState(categories)
    val currentDetails = rememberUpdatedState(details)
    val categoryContent = remember { movableContentOf<GuideCategoryPlacement> { currentCategories.value(it) } }
    val detailContent = remember { movableContentOf<GuideDetailPlacement> { currentDetails.value(it) } }
    val videoSize = Modifier.heightIn(max = metrics.previewMaxHeight)
    val panelModifier = if (metrics.wide) Modifier.background(panelColor, panelShape).padding(metrics.gap / 2) else Modifier
    Column(Modifier.fillMaxSize().padding(horizontal = metrics.padding),
        verticalArrangement = Arrangement.spacedBy(metrics.gap)) {
        toolbar()
        if (!metrics.wide) categoryContent(GuideCategoryPlacement(true, Modifier.fillMaxWidth()))
        if (metrics.portrait && hasDetails) {
            detailContent(GuideDetailPlacement(Modifier.fillMaxWidth(), videoSize))
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(metrics.gap)) {
            if (metrics.wide) categoryContent(GuideCategoryPlacement(false, Modifier.width(metrics.railWidth).then(panelModifier)))
            channels(if (metrics.portrait) Modifier.fillMaxWidth() else Modifier.width(metrics.channelWidth).then(panelModifier))
            if (!metrics.portrait) {
                val detailModifier = Modifier.weight(1f).verticalScroll(uiState.detailScroll)
                if (hasDetails) detailContent(GuideDetailPlacement(detailModifier, videoSize))
                else Spacer(Modifier.weight(1f))
            }
        }
    }
}
