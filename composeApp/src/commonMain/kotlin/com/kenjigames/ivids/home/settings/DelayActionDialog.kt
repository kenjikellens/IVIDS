package com.kenjigames.ivids.home.settings

import androidx.compose.runtime.Composable
import com.kenjigames.ivids.data.AppConstants

/** Modal dialog for choosing button and navigation press response delay (`0ms`, `100ms`, `250ms`, `500ms`). */
internal class DelayActionDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders the response delay option picker and persists the selected delay in milliseconds. */
    @Composable
    fun Content() {
        val options = AppConstants.DELAY_OPTIONS.map { (delay, key, fallback) ->
            delay to controller.text(key, fallback)
        }
        SettingsChoiceDialog(
            title = controller.text("settings.delayAction", "Response Delay"),
            options = options,
            current = controller.globalSettings.delayAction,
            controller = controller,
            palette = palette,
            onConfirm = { chosen ->
                controller.updateDelayAction(chosen)
                onDismiss()
            },
            onDismiss = onDismiss
        ).Content()
    }
}
