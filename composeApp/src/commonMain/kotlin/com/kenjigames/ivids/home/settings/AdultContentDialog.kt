package com.kenjigames.ivids.home.settings

import androidx.compose.runtime.Composable

/** Modal dialog for toggling adult content visibility with an 18+ warning when enabled. */
internal class AdultContentDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders Off/On adult content options and displays the warning notice before saving. */
    @Composable
    fun Content() {
        val options = listOf(
            false to controller.text("settings.adultContentOff", "Off"),
            true to controller.text("settings.adultContentOn", "On")
        )
        SettingsChoiceDialog(
            title = controller.text("settings.adultContent", "Adult Content"),
            options = options,
            current = controller.profileSnapshot.settings.includeAdult,
            controller = controller,
            palette = palette,
            warningMessage = { enabled ->
                if (enabled) controller.text(
                    "settings.adultContentWarning",
                    "Warning: Enabling this will show explicit adult content. This setting is only recommended for users 18+."
                ) else null
            },
            onConfirm = { enabled ->
                controller.updateAdultContent(enabled)
                onDismiss()
            },
            onDismiss = onDismiss
        ).Content()
    }
}
