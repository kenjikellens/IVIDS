package com.kenjigames.ivids.home.settings

import androidx.compose.runtime.Composable

/** Modal dialog for toggling Data Saver / Slow Internet mode on mobile and compact screens. */
internal class DataSaverDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders Off/On data saver options and persists the selection to the active profile. */
    @Composable
    fun Content() {
        val options = listOf(
            false to controller.text("settings.adultContentOff", "Off"),
            true to controller.text("settings.adultContentOn", "On")
        )
        SettingsChoiceDialog(
            title = controller.text("settings.dataSaver", "Data Saver / Slow Internet"),
            options = options,
            current = controller.profileSnapshot.settings.dataSaver,
            controller = controller,
            palette = palette,
            warningMessage = { _ ->
                controller.text("settings.dataSaverDesc", "Load lower quality photos and reduce network activity")
            },
            onConfirm = { enabled ->
                controller.updateDataSaver(enabled)
                onDismiss()
            },
            onDismiss = onDismiss
        ).Content()
    }
}
