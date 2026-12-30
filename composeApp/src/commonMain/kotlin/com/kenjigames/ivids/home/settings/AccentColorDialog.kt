package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kenjigames.ivids.data.AppConstants

/** Modal dialog for selecting one of the 6 preset accent colors or entering a custom `#RRGGBB` hex code. */
internal class AccentColorDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders preset color options and a validated `#RRGGBB` hex color field. */
    @Composable
    fun Content() {
        var draftHex by remember(controller.accentColorHex) { mutableStateOf(controller.accentColorHex) }
        var errorText by remember { mutableStateOf<String?>(null) }
        val previewValid = SettingsController.isValidHexColor(draftHex)
        val previewColor = if (previewValid) SettingsPalette.parseAccent(draftHex) else palette.accent

        SettingsDialogShell(
            title = controller.text("settings.accentColor", "Accent Color"),
            palette = palette,
            onDismiss = onDismiss,
            backContentDescription = controller.text("details.back", "Back"),
            cancelLabel = controller.text("common.cancel", "Cancel"),
            applyLabel = controller.text("common.apply", "Apply"),
            errorText = errorText,
            onApply = {
                when (val result = controller.updateAccentColor(draftHex)) {
                    SettingsUpdateResult.Saved -> onDismiss()
                    is SettingsUpdateResult.Invalid -> errorText = controller.text(result.messageKey, result.fallbackMessage)
                }
            }
        ) {
            AppConstants.ACCENT_COLORS.forEach { (hex, labelKey) ->
                val chipColor = SettingsPalette.parseAccent(hex)
                SettingsOptionItem(
                    label = controller.text(labelKey, hex),
                    selected = draftHex.equals(hex, ignoreCase = true),
                    palette = palette,
                    leading = {
                        Box(Modifier.size(18.dp).clip(CircleShape).background(chipColor))
                    },
                    onClick = {
                        draftHex = hex
                        errorText = null
                        if (palette.isPhone) {
                            controller.updateAccentColor(hex)
                            onDismiss()
                        }
                    }
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = previewColor,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                    modifier = Modifier.size(34.dp)
                ) {}
                SettingsTextField(
                    value = draftHex,
                    onValueChange = {
                        draftHex = it
                        errorText = null
                    },
                    label = controller.text("settings.accentColorSelect", "Select Color"),
                    placeholder = "#46d369",
                    palette = palette,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
