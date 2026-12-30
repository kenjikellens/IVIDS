package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Modal editor for reordering the three playback source tiers (`direct_http`, `debrid_primary`, `embed_servers`). */
internal class SourceOrderDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders the ordered tier list with D-pad and pointer friendly Move Up / Move Down buttons. */
    @Composable
    fun Content() {
        val initialOrder = remember(controller.profileSnapshot.settings.playbackSourceOrder) {
            SettingsController.normalizeSourceOrder(controller.profileSnapshot.settings.playbackSourceOrder)
        }
        var order by remember(initialOrder) { mutableStateOf(initialOrder) }

        SettingsDialogShell(
            title = controller.text("settings.sourceOrder", "Playback Order"),
            palette = palette,
            onDismiss = onDismiss,
            backContentDescription = controller.text("details.back", "Back"),
            cancelLabel = controller.text("common.cancel", "Cancel"),
            applyLabel = controller.text("common.apply", "Apply"),
            onApply = {
                controller.updateSourceOrder(order)
                onDismiss()
            }
        ) {
            Text(
                controller.text("settings.sourceOrderDesc", "Choose priority order between servers and Debrid"),
                color = palette.mutedText,
                fontSize = 13.sp
            )
            order.forEachIndexed { index, tierId ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.controlSurface,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "${index + 1}. ${controller.tierLabel(tierId)}",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (index > 0) {
                            SettingsIconButton(
                                onClick = { order = swapAdjacent(order, index, index - 1) },
                                icon = Icons.Filled.ArrowUpward,
                                contentDescription = controller.text("playlists.moveUp", "Move Item Up"),
                                palette = palette,
                                containerColor = Color(0xff2c2c2c),
                                size = 36.dp
                            )
                        }
                        if (index < order.lastIndex) {
                            SettingsIconButton(
                                onClick = { order = swapAdjacent(order, index, index + 1) },
                                icon = Icons.Filled.ArrowDownward,
                                contentDescription = controller.text("playlists.moveDown", "Move Item Down"),
                                palette = palette,
                                containerColor = Color(0xff2c2c2c),
                                size = 36.dp
                            )
                        }
                    }
                }
            }
        }
    }

    /** Returns a copy of [list] with elements at [from] and [to] swapped. */
    private fun swapAdjacent(list: List<String>, from: Int, to: Int): List<String> =
        list.toMutableList().apply {
            val item = removeAt(from)
            add(to, item)
        }
}
