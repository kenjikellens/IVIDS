package com.kenjigames.ivids.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.*
import com.kenjigames.ivids.data.*

/** Existing playlist layout, independent from catalogue routing and persistence. */
internal class CatalogPlaylistView(private val coordinator: CatalogPlaylistCoordinator, private val layout: HomeLayout,
    artwork: (Media) -> String, poster: (Media) -> String, private val label: (String, String) -> String,
    private val summary: @Composable () -> Unit, private val browse: () -> Unit,
    private val open: (Media) -> Unit, private val play: (PlaylistItem) -> Unit) {
    private val playlistCollection = PlaylistCollectionView(artwork, label)
    private val playlistDetail = PlaylistDetailView(poster, label)
    fun dismissOptions(): Boolean = playlistDetail.dismissOptions()
    /** Displays user playlists and the system history for the selected profile. */
    @Composable
    fun Content(owner: CatalogProfile, viewport: Dp, scope: CoroutineScope) {
        val lists = listOf(owner.historyPlaylist(label("nav.recently_watched", "Recently Watched"))) + owner.playlists
        val list = lists.firstOrNull { it.id == coordinator.selectedListId }
        val compact = layout == HomeLayout.Phone
        val horizontal = when (layout) {
            HomeLayout.Phone -> 16.dp
            HomeLayout.Television -> (viewport * .028f).coerceIn(20.dp, 68.dp)
            HomeLayout.Desktop -> (viewport * .017f).coerceIn(16.dp, 28.dp)
        }
        val gridFocus = remember { FocusRequester() }
        if (list == null && !compact && lists.isNotEmpty()) LaunchedEffect(owner.id, lists.size) {
            runCatching { gridFocus.requestFocus() }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = horizontal, vertical = if (compact) 0.dp else 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (list == null) {
                playlistCollection.Content(lists, compact, viewport, gridFocus, header = {
                    Column {
                        if (compact) summary()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(label("playlists.title", "Playlists"), style = MaterialTheme.typography.headlineSmall.copy(
                                    fontSize = if (layout == HomeLayout.Television) (viewport.value * .022f).coerceIn(28f, 42f).sp else 26.sp,
                                    letterSpacing = (-.52).sp), fontWeight = FontWeight.Bold)
                                val count = if (lists.size == 1) "1 " + label("playlists.type_label", "Playlist") else
                                    label("settings.playlistsCount", "{count} Playlists").replace("{count}", lists.size.toString())
                                Text(count, color = Color(0xffa3a3a3), style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold)
                            }
                            val create = label("playlists.create_new", "Create New Playlist")
                            if (compact) IconButton(onClick = { coordinator.create() }, enabled = !coordinator.busy) {
                                Icon(Icons.Filled.Add, create)
                            } else Button(onClick = { coordinator.create() }, enabled = !coordinator.busy, shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xff242424), contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)) {
                                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(create, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (!compact) Spacer(Modifier.height(if (layout == HomeLayout.Desktop) 5.dp else 8.dp))
                    }
                }) { coordinator.select(it) }
            } else {
                playlistDetail.Content(owner.id, list, compact, layout == HomeLayout.Television, viewport, coordinator.busy, PlaylistDetailActions(
                    back = { coordinator.select(null) }, browse = browse,
                    open = open,
                    play = play,
                    edit = { coordinator.edit(owner.id, list) }, delete = { coordinator.delete(owner.id, list) },
                    move = { from, to -> coordinator.move(owner.id, list, from, to) },
                    remove = { coordinator.remove(owner.id, list, it) }
                ))
            }
        }
    }
}
