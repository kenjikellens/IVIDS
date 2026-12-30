package com.kenjigames.ivids.home.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kenjigames.ivids.data.I18nCatalog

/** Modal picker displaying all 37 supported languages with live search on Phone and two-column Desktop/TV layout. */
internal class LanguagePickerDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders the language selection sheet on Phone or two-column modal dialog on Desktop/TV. */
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

        if (palette.isPhone) {
            SettingsDialogShell(
                title = controller.text("settings.language", "Language"),
                palette = palette,
                onDismiss = onDismiss,
                backContentDescription = controller.text("details.back", "Back"),
                edgeToEdgeMobile = true,
                scrollableBody = false
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    SettingsTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = controller.text("nav.search", "Search"),
                        palette = palette
                    )
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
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
        } else {
            DesktopTvLanguageModal(currentCode = currentCode)
        }
    }

    /** Renders the two-column landscape language dialog matching `.modal--language` in `global.css`. */
    @Composable
    private fun DesktopTvLanguageModal(currentCode: String) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
            AnimatedVisibility(
                visibleState = visibleState,
                enter = fadeIn(tween(170)) + scaleIn(initialScale = 0.96f, animationSpec = tween(170)),
                exit = fadeOut(tween(130))
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.dialogSurface,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                        .widthIn(max = 860.dp)
                        .fillMaxWidth()
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown &&
                                (event.key == Key.Escape || event.key == Key.Back)
                            ) {
                                onDismiss()
                                true
                            } else false
                        }
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 380.dp, max = 560.dp).padding(32.dp),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.weight(0.36f).fillMaxHeight()) {
                            SettingsIconButton(
                                onClick = onDismiss,
                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = controller.text("details.back", "Back"),
                                palette = palette,
                                containerColor = Color.Transparent,
                                size = 38.dp,
                                modifier = Modifier.align(Alignment.TopStart)
                            )
                            Column(
                                Modifier.align(Alignment.Center).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    controller.text("settings.language", "Language"),
                                    color = Color.White,
                                    fontSize = if (palette.isTv) 26.sp else 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        LazyColumn(
                            Modifier.weight(0.64f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(I18nCatalog.AVAILABLE_LANGUAGES, key = { it.code }) { descriptor ->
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
}
