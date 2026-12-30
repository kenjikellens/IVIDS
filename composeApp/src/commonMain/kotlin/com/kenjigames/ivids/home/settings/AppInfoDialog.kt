package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Modal dialog displaying installed version, developer credits, platform client, and changelog entry point. */
internal class AppInfoDialog(
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onOpenChangelog: () -> Unit,
    private val onDismiss: () -> Unit
) {
    /** Renders the application version pill, developer, platform details, and View Changelog action. */
    @Composable
    fun Content() {
        val versionBadge = controller.installedVersion.let { if (it.startsWith("v")) it else "v$it" }
        SettingsDialogShell(
            title = controller.text("settings.appInfo", "App Info"),
            palette = palette,
            onDismiss = onDismiss,
            backContentDescription = controller.text("details.back", "Back"),
            cancelLabel = controller.text("common.close", "Close")
        ) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    controller.text("app.name", "IVIDS"),
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 22.sp
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.accent.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.7f))
                ) {
                    Text(
                        versionBadge,
                        color = palette.accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.controlSurface,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoRow(
                        label = controller.text("settings.appVersion", "App Version"),
                        value = versionBadge
                    )
                    HorizontalDivider(color = palette.divider)
                    InfoRow(
                        label = controller.text("settings.appDeveloper", "Developer"),
                        value = "Kenji Games"
                    )
                    HorizontalDivider(color = palette.divider)
                    InfoRow(
                        label = controller.text("settings.appPlatform", "Platform"),
                        value = controller.platformLabel
                    )
                }
            }

            SettingsButton(
                onClick = onOpenChangelog,
                palette = palette,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    controller.text("settings.viewChangelog", "View Changelog"),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    /** Renders one labeled metadata row inside the App Info details card. */
    @Composable
    private fun InfoRow(label: String, value: String) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, color = palette.mutedText, fontSize = 14.sp)
            Text(value, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
    }
}
