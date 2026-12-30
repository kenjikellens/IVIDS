package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Selects which update sub-dialog [UpdateSettingsDialog] displays on open. */
internal enum class UpdateDialogSection {
    ModeSelector,
    CheckAndReleases
}

/** Modal dialog for configuring update mode, triggering GitHub release checks, and viewing release notes. */
internal class UpdateSettingsDialog(
    private val initialSection: UpdateDialogSection,
    private val controller: SettingsController,
    private val updateClient: AppUpdateClient,
    private val palette: SettingsPalette,
    private val onOpenDownloadUrl: ((AppRelease, ReleaseAsset?) -> Unit)? = null,
    private val onDismiss: () -> Unit
) {
    /** Renders either the update mode picker with developer warning or the live GitHub update/changelog checker. */
    @Composable
    fun Content() {
        if (initialSection == UpdateDialogSection.ModeSelector) {
            ModeSelectorContent()
        } else {
            CheckAndReleasesContent()
        }
    }

    /** Renders the update mode picker (`auto`, `manual`, `advanced`, `none`) with developer warning. */
    @Composable
    private fun ModeSelectorContent() {
        val modes = listOf(
            "auto" to controller.text("settings.mode.auto", "Auto"),
            "manual" to controller.text("settings.mode.manual", "Manual"),
            "advanced" to controller.text("settings.mode.advanced", "Developer"),
            "none" to controller.text("settings.mode.none", "Off")
        )
        SettingsChoiceDialog(
            title = controller.text("settings.updateMode", "Update Mode"),
            options = modes,
            current = controller.globalSettings.updateMode,
            controller = controller,
            palette = palette,
            warningMessage = { selected ->
                if (selected == "advanced") {
                    controller.text(
                        "settings.advancedWarning",
                        "Warning: Developer mode allows downloading updates directly from the repository. This is recommended for developers only and may contain unstable builds."
                    )
                } else null
            },
            onConfirm = { chosen ->
                controller.updateUpdateMode(chosen)
                onDismiss()
            },
            onDismiss = onDismiss
        ).Content()
    }

    /** Runs the GitHub Releases check and renders either update status or the developer build list. */
    @Composable
    private fun CheckAndReleasesContent() {
        val scope = rememberCoroutineScope()
        val isDeveloperMode = controller.globalSettings.updateMode.equals("advanced", ignoreCase = true)
        var checking by remember { mutableStateOf(true) }
        var result by remember { mutableStateOf<UpdateCheckResult?>(null) }
        var selectedRelease by remember { mutableStateOf<AppRelease?>(null) }

        /** Starts an asynchronous update check against [AppUpdateClient]. */
        fun triggerCheck() {
            checking = true
            selectedRelease = null
            scope.launch {
                result = updateClient.checkForUpdates(
                    installedVersion = controller.installedVersion,
                    updateMode = controller.globalSettings.updateMode,
                    platformLabel = controller.platformLabel,
                    isTv = palette.isTv
                )
                checking = false
            }
        }

        LaunchedEffect(controller.globalSettings.updateMode) {
            triggerCheck()
        }

        val dialogTitle = when {
            selectedRelease != null -> selectedRelease!!.name
            isDeveloperMode -> controller.text("settings.devConsoleTitle", "Developer Console")
            else -> controller.text("settings.checkNow", "Check for Updates")
        }

        SettingsDialogShell(
            title = dialogTitle,
            palette = palette,
            onDismiss = {
                if (selectedRelease != null) selectedRelease = null else onDismiss()
            },
            backContentDescription = controller.text("details.back", "Back"),
            cancelLabel = controller.text("common.close", "Close"),
            maxWidth = 640.dp
        ) {
            val activeRelease = selectedRelease
            if (activeRelease != null) {
                ReleaseNotesCard(activeRelease)
                return@SettingsDialogShell
            }

            if (checking) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = palette.accent,
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp
                    )
                    Text(
                        controller.text("settings.checking", "Searching..."),
                        color = Color.White,
                        fontSize = 15.sp
                    )
                }
            } else {
                when (val current = result) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.accent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, palette.accent),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "${controller.text("settings.updateFound", "Update Available")} · ${current.release.tagName}",
                                    color = palette.accent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    controller.text("settings.updateFoundDesc", "A new version of IVIDS is ready to install."),
                                    color = Color.White,
                                    fontSize = 14.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (onOpenDownloadUrl != null && current.asset != null) {
                                        SettingsButton(
                                            onClick = { onOpenDownloadUrl.invoke(current.release, current.asset) },
                                            palette = palette,
                                            primary = true
                                        ) {
                                            Text(controller.text("settings.downloadButton", "Download"), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    SettingsButton(
                                        onClick = { selectedRelease = current.release },
                                        palette = palette
                                    ) {
                                        Text(controller.text("settings.viewChangelog", "View Changelog"))
                                    }
                                }
                            }
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        Text(
                            controller.text("settings.noUpdate", "Up to date"),
                            color = palette.accent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            "${controller.text("settings.noUpdateDesc", "You are running the latest version of IVIDS.")} (${controller.installedVersion})",
                            color = palette.mutedText,
                            fontSize = 14.sp
                        )
                        current.latestRelease?.let { latest ->
                            SettingsButton(onClick = { selectedRelease = latest }, palette = palette) {
                                Text(controller.text("settings.viewChangelog", "View Changelog"))
                            }
                        }
                    }
                    is UpdateCheckResult.DeveloperList -> {
                        Text(
                            controller.text("settings.devConsoleDesc", "Explore bleeding-edge branch builds and release deployments"),
                            color = palette.mutedText,
                            fontSize = 13.sp
                        )
                        current.releases.forEach { release ->
                            val isInstalled = AppUpdateClient.compareVersions(release.tagName, controller.installedVersion) == 0
                            val asset = AppUpdateClient.selectPlatformAsset(release, controller.platformLabel, palette.isTv)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.controlSurface,
                                border = BorderStroke(1.dp, if (isInstalled) palette.accent else Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            release.tagName,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                        if (isInstalled) {
                                            Text(
                                                controller.text("settings.installed", "Installed"),
                                                color = palette.accent,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                    if (release.name != release.tagName) {
                                        Text(release.name, color = palette.mutedText, fontSize = 13.sp)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SettingsButton(onClick = { selectedRelease = release }, palette = palette) {
                                            Text(controller.text("settings.changes", "Changes"), fontSize = 13.sp)
                                        }
                                        if (onOpenDownloadUrl != null && asset != null) {
                                            SettingsButton(
                                                onClick = { onOpenDownloadUrl.invoke(release, asset) },
                                                palette = palette,
                                                primary = true
                                            ) {
                                                Text(controller.text("settings.downloadButton", "Download"), fontSize = 13.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is UpdateCheckResult.Error -> {
                        Text(
                            controller.text("settings.updateError", "Error checking"),
                            color = Color(0xffffb4ab),
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            controller.text(
                                if (isDeveloperMode) "settings.failedToFetchReleases" else "settings.updateErrorDesc",
                                current.message
                            ),
                            color = palette.mutedText,
                            fontSize = 13.sp
                        )
                    }
                    null -> Unit
                }
                Spacer(Modifier.height(4.dp))
                SettingsButton(onClick = { triggerCheck() }, palette = palette) {
                    Text(controller.text("settings.refresh", "Refresh"), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    /** Renders release changelog text and an optional platform download action for [release]. */
    @Composable
    private fun ReleaseNotesCard(release: AppRelease) {
        Text(
            controller.text("settings.whatsNew", "What's New:"),
            color = palette.accent,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
        Text(
            release.tagName,
            color = palette.mutedText,
            fontSize = 13.sp
        )
        HorizontalDivider(color = palette.divider)
        Text(
            release.body.ifBlank { controller.text("settings.noUpdateDesc", "You are running the latest version of IVIDS.") },
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
        val asset = AppUpdateClient.selectPlatformAsset(release, controller.platformLabel, palette.isTv)
        if (onOpenDownloadUrl != null && asset != null) {
            Spacer(Modifier.height(4.dp))
            SettingsButton(
                onClick = { onOpenDownloadUrl.invoke(release, asset) },
                palette = palette,
                primary = true
            ) {
                Text(controller.text("settings.downloadButton", "Download") + " (${asset.name})")
            }
        }
    }
}
