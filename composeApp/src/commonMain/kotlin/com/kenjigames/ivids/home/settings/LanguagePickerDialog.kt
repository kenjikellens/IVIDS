package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kenjigames.ivids.data.I18nCatalog

/** Modal picker displaying all 37 supported languages with live search on Phone and a grid on Desktop/TV. */
internal class LanguagePickerDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders the language selection dialog tailored to the active form factor. */
    @Composable
    fun Content() {
        val currentCode = controller.globalSettings.language
        var query by remember { mutableStateOf("") }
        val filtered = remember(query) {
            val term = query.trim().lowercase()
            if (term.isEmpty()) I18nCatalog.AVAILABLE_LANGUAGES
            else I18nCatalog.AVAILABLE_LANGUAGES.filter {
                it.nativeName.lowercase().contains(term) || it.code.lowercase().contains(term)
            }
        }
        SettingsDialogShell(
            title = controller.text("settings.language", "Language"),
            palette = palette,
            onDismiss = onDismiss,
            backContentDescription = controller.text("details.back", "Back"),
            maxWidth = if (palette.isPhone) 520.dp else 720.dp,
            scrollableBody = false
        ) {
            if (palette.isPhone) {
                SettingsTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = controller.text("nav.search", "Search"),
                    palette = palette
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(filtered, key = { it.code }) { descriptor ->
                        SettingsOptionItem(
                            label = descriptor.nativeName,
                            selected = descriptor.code.equals(currentCode, ignoreCase = true),
                            palette = palette,
                            onClick = {
                                controller.updateLanguage(descriptor.code)
                                onDismiss()
                            }
                        )
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(180.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(filtered, key = { it.code }) { descriptor ->
                            SettingsOptionItem(
                                label = descriptor.nativeName,
                                selected = descriptor.code.equals(currentCode, ignoreCase = true),
                                palette = palette,
                                onClick = {
                                    controller.updateLanguage(descriptor.code)
                                    onDismiss()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
