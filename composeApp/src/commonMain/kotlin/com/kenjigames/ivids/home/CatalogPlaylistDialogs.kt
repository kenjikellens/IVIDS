package com.kenjigames.ivids.home

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Renders existing playlist modal layouts; all actions go through the owner-bound coordinator. */
internal class CatalogPlaylistDialogs(private val coordinator: CatalogPlaylistCoordinator,
    private val label: (String, String) -> String) {
    @Composable
    fun Content(scope: CoroutineScope) {
        val intent = coordinator.dialog ?: return
        val owner = coordinator.profile
        if (owner == null || intent.owner != owner.id) return
        val dismiss = { coordinator.dismiss(); Unit }
        when (intent) {
            is PlaylistDialog.Rename -> {
                var name by remember(intent) { mutableStateOf(intent.draft.name) }
                AlertDialog(onDismissRequest = dismiss,
                    text = { OutlinedTextField(name, { name = it.take(30) }, singleLine = true,
                        label = { Text(label("playlists.namePlaceholder", "Playlist name")) }) },
                    confirmButton = {
                        TextButton(enabled = name.isNotBlank() && name.length <= 30 && !coordinator.busy,
                            onClick = { scope.launch { coordinator.confirmName(name) } }) {
                            Text(label("playlists.confirmCreate", "Save"))
                        }
                    }, dismissButton = { Cancel(dismiss) })
            }
            is PlaylistDialog.Choose -> AlertDialog(onDismissRequest = dismiss, title = { Text(intent.media.title) },
                text = {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(owner.playlists, key = { it.id }) { list ->
                            TextButton(enabled = !coordinator.busy && coordinator.canAdd(list, intent.media),
                                onClick = { scope.launch { coordinator.add(list) } }) { Text(list.name) }
                        }
                    }
                }, confirmButton = {
                    TextButton(onClick = coordinator::create, enabled = !coordinator.busy) { Text(label("playlists.create", "Create playlist")) }
                }, dismissButton = { Cancel(dismiss) })
            is PlaylistDialog.Delete -> AlertDialog(onDismissRequest = dismiss, title = { Text(intent.target.name) },
                confirmButton = {
                    TextButton(enabled = !coordinator.busy, onClick = { scope.launch { coordinator.confirmDelete() } }) {
                        Text(label("playlists.confirmDelete", "Delete"))
                    }
                }, dismissButton = { Cancel(dismiss) })
            is PlaylistDialog.Remove -> AlertDialog(onDismissRequest = dismiss,
                title = { Text(label("playlists.removeItemTitle", "Remove item")) },
                text = { Text(label("playlists.removeItemMessage", "Are you sure you want to remove this item from the playlist?")) },
                confirmButton = {
                    TextButton(enabled = !coordinator.busy, onClick = { scope.launch { coordinator.confirmRemove() } }) {
                        Text(label("playlists.deleteItem", "Remove item"))
                    }
                }, dismissButton = { Cancel(dismiss) })
        }
    }

    @Composable
    private fun Cancel(dismiss: () -> Unit) {
        TextButton(onClick = dismiss) { Text(label("playlists.cancel", "Cancel")) }
    }
}
