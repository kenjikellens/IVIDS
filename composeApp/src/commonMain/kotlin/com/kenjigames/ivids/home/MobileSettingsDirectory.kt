package com.kenjigames.ivids.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Fixed mapping to the nine existing phone settings categories; no provider data crosses this route. */
enum class CatalogSettingsTarget(val id: String, val labelKey: String, val fallback: String) {
    Language("language", "settings.language", "Language"),
    Appearance("appearance", "settings.appearance", "Appearance"),
    ResponseDelay("responseDelay", "settings.delayAction", "Response Delay"),
    AdultContent("adultContent", "settings.adultContent", "Adult Content"),
    DataSaver("dataSaver", "settings.dataSaver", "Data Saver / Slow Internet"),
    PlaybackSources("playbackSources", "settings.playbackSourcesMobile", "Playback Sources"),
    LiveTvPlaylists("liveTvPlaylists", "settings_livetv.playlistSettings", "Live TV Playlists"),
    Updates("updates", "settings.updates", "App Updates"),
    AppInfo("appInfo", "settings.appInfo", "App Info"),
}

/** Reuses the existing flat mobile settings directory instead of presenting a partial dialog. */
internal class MobileSettingsDirectory(private val label: (String, String) -> String,
                                       private val select: (CatalogSettingsTarget) -> Unit) {
    /** Opens the original feature-complete secure editor for the selected category. */
    @Composable
    fun Content() {
        LazyColumn {
            items(CatalogSettingsTarget.entries, key = { it.id }) { target ->
                Surface(onClick = { select(target) }, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(label(target.labelKey, target.fallback), modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Color(0xffa3a3a3))
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = .09f))
            }
        }
    }
}
