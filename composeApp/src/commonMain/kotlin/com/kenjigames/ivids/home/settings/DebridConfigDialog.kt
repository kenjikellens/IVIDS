package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Modal editor for Real-Debrid API key, Stremio addon URLs, and `.env` backup readiness status. */
internal class DebridConfigDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders masked Real-Debrid key input, Stremio addon URL fields, and `.env` backup badge when active. */
    @Composable
    fun Content() {
        val snapshot = controller.profileSnapshot
        val initialKey = remember(controller.owner, snapshot) {
            if (snapshot.apiKeyConfigured) controller.loadDebridApiKey() else ""
        }
        var apiKey by remember(initialKey) { mutableStateOf(initialKey) }
        var primaryUrl by remember(snapshot.settings.debridConfig.primaryAddonUrl) {
            mutableStateOf(snapshot.settings.debridConfig.primaryAddonUrl)
        }
        var httpUrl by remember(snapshot.settings.debridConfig.httpAddonUrl) {
            mutableStateOf(snapshot.settings.debridConfig.httpAddonUrl)
        }
        var showKey by remember { mutableStateOf(false) }
        var errorText by remember { mutableStateOf<String?>(null) }

        SettingsDialogShell(
            title = controller.text("settings.debridConfig", "Debrid & Stremio"),
            palette = palette,
            onDismiss = onDismiss,
            backContentDescription = controller.text("details.back", "Back"),
            cancelLabel = controller.text("common.cancel", "Cancel"),
            applyLabel = controller.text("common.apply", "Apply"),
            errorText = errorText,
            onApply = {
                when (val result = controller.saveDebridConfig(apiKey, primaryUrl, httpUrl)) {
                    SettingsUpdateResult.Saved -> onDismiss()
                    is SettingsUpdateResult.Invalid -> errorText = controller.text(result.messageKey, result.fallbackMessage)
                }
            }
        ) {
            if (snapshot.envBackupAvailable) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.accent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            controller.text("settings.debridEnvReady", ".env Backup"),
                            color = palette.accent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            controller.text("settings.debridEnvBackup", ".env backup active (leave blank to use)"),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            SettingsTextField(
                value = apiKey,
                onValueChange = { apiKey = it; errorText = null },
                label = controller.text("settings.debridApiKey", "Real-Debrid API Key"),
                placeholder = if (snapshot.envBackupAvailable) {
                    controller.text("settings.debridEnvBackup", ".env backup active (leave blank to use)")
                } else "",
                palette = palette,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = null,
                            tint = palette.mutedText
                        )
                    }
                }
            )

            SettingsTextField(
                value = primaryUrl,
                onValueChange = { primaryUrl = it; errorText = null },
                label = controller.text("settings.debridPrimaryAddon", "Primary Stremio Addon URL"),
                placeholder = "https://torrentio.strem.fun",
                palette = palette
            )

            SettingsTextField(
                value = httpUrl,
                onValueChange = { httpUrl = it; errorText = null },
                label = controller.text("settings.directHttpAddon", "Free HTTP Addon URL"),
                placeholder = "https://addon.notorrent2.workers.dev",
                palette = palette
            )
        }
    }
}
