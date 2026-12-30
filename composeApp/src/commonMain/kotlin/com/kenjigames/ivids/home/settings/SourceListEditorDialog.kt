package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.kenjigames.ivids.data.Source

/** Selects which source collection [SourceListEditorDialog] edits and validates. */
internal enum class SourceListMode {
    PlayerProviders,
    M3uPlaylists
}

/** Shared reorderable URL list editor for embed providers and Live TV M3U/Xtream sources. */
internal class SourceListEditorDialog(
    private val mode: SourceListMode,
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val onDismiss: () -> Unit
) {
    /** Renders the editable source items, custom item controls, optional Xtream fields, and validation actions. */
    @Composable
    fun Content() {
        val snapshot = controller.profileSnapshot
        val initialSources = remember(mode, snapshot) {
            val base = if (mode == SourceListMode.PlayerProviders) {
                snapshot.settings.playerProviders
            } else {
                snapshot.settings.m3uPlaylists
            }
            base.map { Source(it.id, it.name, it.url, it.isCustom) }
        }
        var items by remember(initialSources) { mutableStateOf(initialSources) }
        var nextCustomCounter by remember { mutableIntStateOf(items.size + 1) }

        var xtreamServer by remember(snapshot.xtream) { mutableStateOf(snapshot.xtream?.server.orEmpty()) }
        var xtreamUser by remember(snapshot.xtream) { mutableStateOf(snapshot.xtream?.username.orEmpty()) }
        var xtreamPassword by remember(snapshot.xtream) { mutableStateOf(snapshot.xtream?.password.orEmpty()) }
        var showXtreamPassword by remember { mutableStateOf(false) }
        var errorText by remember { mutableStateOf<String?>(null) }

        val title = if (mode == SourceListMode.PlayerProviders) {
            controller.text("settings.playerProviders", "Player Providers")
        } else {
            controller.text("settings_livetv.playlistSettings", "Live TV Playlists")
        }
        val addLabel = if (mode == SourceListMode.PlayerProviders) {
            controller.text("settings.addProvider", "Add Provider")
        } else {
            controller.text("settings.addM3uPlaylist", "Add Playlist")
        }
        val urlPlaceholder = if (mode == SourceListMode.PlayerProviders) {
            "https://example.com/embed"
        } else {
            controller.text("settings_livetv.placeholder", "https://example.com/playlist.m3u")
        }

        SettingsDialogShell(
            title = title,
            palette = palette,
            onDismiss = onDismiss,
            backContentDescription = controller.text("details.back", "Back"),
            cancelLabel = controller.text("common.cancel", "Cancel"),
            applyLabel = controller.text("common.apply", "Apply"),
            errorText = errorText,
            maxWidth = 640.dp,
            onApply = {
                val listResult = if (mode == SourceListMode.PlayerProviders) {
                    controller.savePlayerProviders(items)
                } else {
                    controller.saveM3uPlaylists(items)
                }
                if (listResult is SettingsUpdateResult.Invalid) {
                    errorText = controller.text(listResult.messageKey, listResult.fallbackMessage)
                    return@SettingsDialogShell
                }
                if (mode == SourceListMode.M3uPlaylists) {
                    val xtreamResult = controller.saveXtreamConfig(xtreamServer, xtreamUser, xtreamPassword)
                    if (xtreamResult is SettingsUpdateResult.Invalid) {
                        errorText = controller.text(xtreamResult.messageKey, xtreamResult.fallbackMessage)
                        return@SettingsDialogShell
                    }
                }
                onDismiss()
            }
        ) {
            items.forEachIndexed { index, entry ->
                SourceEntryCard(
                    index = index,
                    total = items.size,
                    entry = entry,
                    urlPlaceholder = urlPlaceholder,
                    onUpdate = { updated ->
                        errorText = null
                        items = items.toMutableList().apply { set(index, updated) }
                    },
                    onMove = { targetIndex ->
                        errorText = null
                        items = items.toMutableList().apply {
                            val moved = removeAt(index)
                            add(targetIndex, moved)
                        }
                    },
                    onDelete = {
                        errorText = null
                        items = items.toMutableList().apply { removeAt(index) }
                    }
                )
            }

            SettingsButton(
                onClick = {
                    errorText = null
                    val defaultName = if (mode == SourceListMode.PlayerProviders) {
                        "${controller.text("settings.playerProvider", "Player Provider")} $nextCustomCounter"
                    } else {
                        "${controller.text("playlists.type_label", "Playlist")} $nextCustomCounter"
                    }
                    val newEntry = Source(
                        id = "custom_${nextCustomCounter++}",
                        name = defaultName,
                        url = "",
                        isCustom = true
                    )
                    items = items + newEntry
                },
                palette = palette
            ) {
                Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(addLabel, fontWeight = FontWeight.SemiBold)
            }

            if (mode == SourceListMode.M3uPlaylists) {
                HorizontalDivider(color = palette.divider, modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        controller.text("livetv.xtream", "Xtream Codes IPTV"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    if (xtreamServer.isNotBlank() || xtreamUser.isNotBlank() || xtreamPassword.isNotBlank()) {
                        SettingsButton(
                            onClick = {
                                xtreamServer = ""
                                xtreamUser = ""
                                xtreamPassword = ""
                                errorText = null
                            },
                            palette = palette
                        ) {
                            Text(controller.text("settings_livetv.clear", "Clear"), fontSize = 13.sp)
                        }
                    }
                }
                SettingsTextField(
                    value = xtreamServer,
                    onValueChange = { xtreamServer = it; errorText = null },
                    label = controller.text("settings_livetv.m3uUrl", "M3U Playlist URL"),
                    placeholder = "https://xtream.example.com:8080",
                    palette = palette
                )
                SettingsTextField(
                    value = xtreamUser,
                    onValueChange = { xtreamUser = it; errorText = null },
                    label = controller.text("login.usernameLabel", "Username"),
                    palette = palette
                )
                SettingsTextField(
                    value = xtreamPassword,
                    onValueChange = { xtreamPassword = it; errorText = null },
                    label = controller.text("login.passwordLabel", "Password"),
                    palette = palette,
                    visualTransformation = if (showXtreamPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showXtreamPassword = !showXtreamPassword }) {
                            Icon(
                                if (showXtreamPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = null,
                                tint = palette.mutedText
                            )
                        }
                    }
                )
            }
        }
    }

    /** Renders one editable provider or playlist card with reorder and custom-only delete controls. */
    @Composable
    private fun SourceEntryCard(
        index: Int,
        total: Int,
        entry: Source,
        urlPlaceholder: String,
        onUpdate: (Source) -> Unit,
        onMove: (Int) -> Unit,
        onDelete: () -> Unit
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = palette.controlSurface,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "${index + 1}. ${entry.name}",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (index > 0) {
                        SettingsIconButton(
                            onClick = { onMove(index - 1) },
                            icon = Icons.Filled.ArrowUpward,
                            contentDescription = controller.text("playlists.moveUp", "Move Item Up"),
                            palette = palette,
                            containerColor = Color(0xff2c2c2c),
                            size = 34.dp
                        )
                    }
                    if (index < total - 1) {
                        SettingsIconButton(
                            onClick = { onMove(index + 1) },
                            icon = Icons.Filled.ArrowDownward,
                            contentDescription = controller.text("playlists.moveDown", "Move Item Down"),
                            palette = palette,
                            containerColor = Color(0xff2c2c2c),
                            size = 34.dp
                        )
                    }
                    if (entry.isCustom) {
                        SettingsIconButton(
                            onClick = onDelete,
                            icon = Icons.Outlined.Delete,
                            contentDescription = controller.text("settings.deleteProvider", "Delete"),
                            palette = palette,
                            tint = Color(0xffff8a80),
                            containerColor = palette.dangerBg.copy(alpha = 0.28f),
                            size = 34.dp
                        )
                    }
                }
                if (entry.isCustom) {
                    SettingsTextField(
                        value = entry.name,
                        onValueChange = { onUpdate(Source(entry.id, it, entry.url, true)) },
                        label = controller.text("profiles.nameLabel", "Name"),
                        palette = palette
                    )
                }
                SettingsTextField(
                    value = entry.url,
                    onValueChange = { onUpdate(Source(entry.id, entry.name, it, entry.isCustom)) },
                    label = urlPlaceholder,
                    placeholder = urlPlaceholder,
                    palette = palette
                )
            }
        }
    }
}
