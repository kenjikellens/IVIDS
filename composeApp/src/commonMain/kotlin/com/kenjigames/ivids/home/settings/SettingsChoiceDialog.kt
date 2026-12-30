package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Reusable modal picker for discrete options, auto-applying on Phone sheets and confirming on Desktop/TV. */
internal class SettingsChoiceDialog<T>(
    private val title: String,
    private val options: List<Pair<T, String>>,
    private val current: T,
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val warningMessage: ((T) -> String?)? = null,
    private val onConfirm: (T) -> Unit,
    private val onDismiss: () -> Unit
) {
    private val widgets = SettingsComponents(palette)

    /** Renders the option list inside [SettingsComponents.DialogShell]. */
    @Composable
    fun Content() {
        var selected by remember(current) { mutableStateOf(current) }
        widgets.DialogShell(
            title = title,
            onDismiss = onDismiss,
            backContentDescription = controller.text("details.back", "Back"),
            cancelLabel = if (palette.isPhone) null else controller.text("common.cancel", "Cancel"),
            applyLabel = if (palette.isPhone) null else controller.text("common.apply", "Apply"),
            edgeToEdgeMobile = palette.isPhone,
            onApply = if (palette.isPhone) null else ({ onConfirm(selected) })
        ) {
            options.forEach { (value, label) ->
                widgets.OptionItem(
                    label = label,
                    selected = selected == value,
                    onClick = {
                        selected = value
                        if (palette.isPhone) onConfirm(value)
                    }
                )
            }
            val warning = warningMessage?.invoke(selected)
            if (!warning.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.warningBg,
                    border = BorderStroke(1.dp, Color(0xffff6b35).copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (palette.isPhone) Modifier.padding(horizontal = 16.dp, vertical = 8.dp) else Modifier)
                ) {
                    Text(
                        warning,
                        color = palette.warningText,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }
}
