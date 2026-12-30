package com.kenjigames.ivids.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.key.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kenjigames.ivids.data.Media
import com.kenjigames.ivids.data.Playlist
import com.kenjigames.ivids.data.PlaylistItem
import kotlinx.coroutines.launch

/** Navigation and persistence remain outside the reusable playlist detail view. */
internal data class PlaylistDetailActions(
    val back: () -> Unit,
    val browse: () -> Unit,
    val open: (Media) -> Unit,
    val play: (PlaylistItem) -> Unit,
    val edit: () -> Unit,
    val delete: () -> Unit,
    val move: suspend (Int, Int) -> PlaylistMoveReceipt?,
    val remove: (PlaylistItem) -> Unit
)

/** Renders the web catalogue's poster grid and separate playlist/item options. */
internal class PlaylistDetailView(
    private val artwork: (Media) -> String, private val label: (String, String) -> String
) {
    private sealed interface Menu {
        data object Playlist : Menu
        data class Item(val entry: PlaylistItem) : Menu
    }

    private var menu by mutableStateOf<Menu?>(null)
    private val moveSession = PlaylistMoveSession()
    private fun enterMove(owner: String, list: Playlist, entry: PlaylistItem, busy: Boolean): Boolean {
        menu=null
        return moveSession.enter(owner,list,entry,busy)
    }

    /** Back closes the active menu before returning to the collection screen. */
    fun dismissOptions(): Boolean {
        if (moveSession.exit()) return true
        if (menu == null) return false
        menu = null
        return true
    }

    @Composable
    fun Content(owner: String, list: Playlist, compact: Boolean, television: Boolean, viewport: Dp,
                busy: Boolean, actions: PlaylistDetailActions) {
        val desktop = !compact && !television
        val grid = key(owner,list.id) { rememberLazyGridState() }
        val scope = rememberCoroutineScope()
        var initialFocused by remember(owner,list.id) { mutableStateOf(false) }
        val poster = when {
            compact -> (viewport * .26f).coerceIn(82.dp, 124.dp)
            television -> (viewport * .105f).coerceIn(108.dp, 254.dp)
            else -> (viewport * .0875f).coerceIn(98.dp, 126.dp)
        }
        val gap = (viewport * .015f).coerceIn(12.dp, 18.dp)
        DisposableEffect(owner,list.id) { onDispose { menu=null; moveSession.invalidate(owner,list.id) } }
        LaunchedEffect(owner,list.id,list.items) { moveSession.reconcile(owner,list) }
        val target = moveSession.focus?.takeIf{it.owner==owner&&it.listId==list.id}
        LaunchedEffect(target,list.items) {
            val index = list.items.indexOfFirst { PlaylistMediaKey.of(it)==target?.key }
            // The full-span header occupies index 0. Keep an already visible item exactly where it is.
            if(index>=0 && grid.layoutInfo.visibleItemsInfo.none{it.index==index+1}) grid.scrollToItem(index+1)
        }
        val moving = moveSession.active
        var swallowedRelease by remember(owner,list.id) { mutableStateOf<Key?>(null) }
        val commandScope = Modifier.onPreviewKeyEvent { event ->
            if(event.type==KeyEventType.KeyUp && event.key==swallowedRelease) { swallowedRelease=null; return@onPreviewKeyEvent true }
            if(!moveSession.active || event.type!=KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val direction=when(event.key) {
                Key.DirectionLeft -> PlaylistMoveDirection.Left
                Key.DirectionRight -> PlaylistMoveDirection.Right
                Key.DirectionUp -> PlaylistMoveDirection.Up
                Key.DirectionDown -> PlaylistMoveDirection.Down
                Key.Enter,Key.NumPadEnter,Key.DirectionCenter,Key.Spacebar,Key.Escape,Key.Back -> { swallowedRelease=event.key; moveSession.exit(); return@onPreviewKeyEvent true }
                else -> return@onPreviewKeyEvent false
            }
            val command=moveSession.request(owner,list,grid.layoutInfo.maxSpan,direction,busy)
            if(command!=null) scope.launch {
                var receipt: PlaylistMoveReceipt? = null
                try { receipt=actions.move(command.from,command.to) }
                finally { moveSession.complete(command,receipt) }
            }
            true
        }
        Box(Modifier.widthIn(max = 1320.dp).fillMaxSize().then(commandScope)) {
            LazyVerticalGrid(GridCells.Adaptive(poster), Modifier.fillMaxSize(), state=grid,
                contentPadding = PaddingValues(top = if (compact) 12.dp else 0.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(gap), horizontalArrangement = Arrangement.spacedBy(if (desktop) 12.dp else gap)) {
                item(span = { GridItemSpan(maxLineSpan) }) { Header(list, compact, desktop, busy || moving, actions, moving) }
                if (list.items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label("playlists.emptyPlaylist", "This playlist is empty."), color = Color(0xffa3a3a3))
                        TextButton(onClick = actions.browse) { Text(label("nav.home", "Home")) }
                    }
                }
                itemsIndexed(list.items, key = { _, entry -> entry.media.mediaType + ":" + entry.media.id }) { index, entry ->
                    val key=PlaylistMediaKey.of(entry)
                    val requester=remember{FocusRequester()}
                    val requested=target?.takeIf{it.key==key}
                    LaunchedEffect(requested,owner,list.id,index==0) {
                        if(requested!=null) {
                            withFrameNanos{}
                            if(requester.requestFocus()) moveSession.acknowledgeFocus(requested)
                        } else if(!compact && index==0 && !initialFocused && !moveSession.active && target==null) {
                            requester.requestFocus();initialFocused=true
                        }
                    }
                    Poster(entry, index, list.items.lastIndex, !list.isSystem, busy || moveSession.waiting, desktop, compact,
                        moving,moveSession.movingKey==key,actions,
                        onEnterMove={enterMove(owner,list,entry,busy)},onExitMove={moveSession.exit()},
                        onCompactMove={from,to->scope.launch{actions.move(from,to)}},modifier=Modifier.focusRequester(requester))
                }
            }
            if (menu == Menu.Playlist) {
                Spacer(Modifier.matchParentSize().background(Color.Black.copy(alpha = .55f)).clickable { dismissOptions() })
                PlaylistOptions(list, actions, Modifier.align(Alignment.CenterEnd)
                    .width((viewport * .28f).coerceIn(300.dp, 390.dp)).fillMaxHeight())
            }
        }
    }

    @Composable
    private fun Header(list: Playlist, compact: Boolean, desktop: Boolean, busy: Boolean, actions: PlaylistDetailActions, moving: Boolean) {
        val count = if (list.items.size == 1) label("playlists.itemSingle", "1 item") else
            label("playlists.itemPlural", "{count} items").replace("{count}", list.items.size.toString())
        val controls: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                list.items.firstOrNull()?.let { entry ->
                    Button(onClick = { actions.play(entry) }, enabled = !moving, shape = RoundedCornerShape(8.dp),
                        modifier = if (desktop) Modifier.heightIn(min = 44.dp) else Modifier,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = .24f),
                            contentColor = Color.White)) {
                        Text(label("playlists.playAll", "Play All"), fontWeight = FontWeight.Bold)
                    }
                }
                if (!list.isSystem || list.items.isNotEmpty()) {
                    val title = label("playlists.options", "Options")
                    if (compact) IconButton(onClick = { menu = Menu.Playlist }, enabled = !busy) {
                        Icon(Icons.Filled.Settings, title)
                    } else Button(onClick = { menu = Menu.Playlist }, enabled = !busy, shape = RoundedCornerShape(8.dp),
                        modifier = if (desktop) Modifier.heightIn(min = 44.dp) else Modifier,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xff242424), contentColor = Color.White)) {
                        Icon(Icons.Filled.Settings, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(title, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        val heading: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconButton(onClick = { if(!moveSession.exit()) actions.back() }, modifier = Modifier.size(40.dp).background(Color(0xff080808), CircleShape)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, label("common.back", "Back"))
                }
                Column {
                    Text(list.name, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp), fontWeight = FontWeight.Bold, maxLines = 2)
                    Text(count, color = Color(0xffa3a3a3), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (compact) Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) { heading(); controls() }
        else Row(Modifier.fillMaxWidth().padding(bottom = if (desktop) 12.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { heading() }
            controls()
        }
    }

    @Composable
    private fun PlaylistOptions(list: Playlist, actions: PlaylistDetailActions, modifier: Modifier) {
        val close = remember { FocusRequester() }
        LaunchedEffect(Unit) { close.requestFocus() }
        Surface(modifier.focusGroup(), color = Color(0xff0a0a0a), border = BorderStroke(1.dp, Color(0xff2b2b2b))) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { dismissOptions() }, modifier = Modifier.focusRequester(close)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White)
                    Spacer(Modifier.width(10.dp))
                    Text(label("playlists.options", "Options"), color = Color.White, fontWeight = FontWeight.ExtraBold)
                }
                if (!list.isSystem) TextButton(onClick = { dismissOptions(); actions.edit() }) {
                    Text(label("playlists.editInfo", "Edit Info"), color = Color.White)
                }
                TextButton(onClick = { dismissOptions(); actions.delete() }) {
                    Text(if (list.isSystem) label("playlists.clearHistory", "Clear History")
                        else label("playlists.delete", "Delete Playlist"), color = Color(0xffff5c66))
                }
            }
        }
    }

    @Composable
    private fun Poster(entry: PlaylistItem, index: Int, last: Int, canMove: Boolean, busy: Boolean, desktop: Boolean,
                       compact: Boolean, moving: Boolean, selectedForMove: Boolean, actions: PlaylistDetailActions,
                       onEnterMove: () -> Unit, onExitMove: () -> Unit, onCompactMove: (Int,Int) -> Unit, modifier: Modifier) {
        var focused by remember { mutableStateOf(false) }
        val source = artwork(entry.media)
        Column(Modifier.alpha(if(moving&&!selectedForMove) .45f else 1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(onClick = { if(moving)onExitMove() else actions.open(entry.media) }, shape = RoundedCornerShape(8.dp),
                modifier = modifier.fillMaxWidth().aspectRatio(2f / 3f).onFocusChanged { focused = it.isFocused },
                border = BorderStroke(if(selectedForMove) 3.dp else if (desktop) 1.5.dp else 2.dp, if(selectedForMove) MaterialTheme.colorScheme.primary else if (focused) Color.White else Color.Transparent), color = Color(0xff202020)) {
                Box(Modifier.background(Brush.linearGradient(listOf(Color(0xff222222), Color(0xff161616)))),
                    contentAlignment = Alignment.Center) {
                    Text(entry.media.title, maxLines = 3, modifier = Modifier.padding(12.dp), fontWeight = FontWeight.Bold)
                    if (source.isNotBlank()) AsyncImage(source, entry.media.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            if(moving) Spacer(Modifier.height(if(desktop) 35.dp else 37.dp)) else Box(Modifier.padding(top = if (desktop) 3.dp else 0.dp)) {
                if (desktop) {
                    var optionFocused by remember { mutableStateOf(false) }
                    Surface(onClick = { menu = Menu.Item(entry) }, enabled = !busy,
                        modifier = Modifier.size(32.dp).onFocusChanged { optionFocused = it.isFocused },
                        shape = CircleShape, color = Color(0xff242424),
                        border = if (optionFocused) BorderStroke(2.dp, Color.White) else null) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Settings, label("common.options", "Options"), Modifier.size(16.dp))
                        }
                    }
                } else IconButton(onClick = { menu = Menu.Item(entry) }, enabled = !busy,
                    modifier = Modifier.padding(top = 5.dp).size(32.dp).background(Color(0xff242424), CircleShape)) {
                    Icon(Icons.Filled.Settings, label("common.options", "Options"))
                }
                DropdownMenu(expanded = menu == Menu.Item(entry), onDismissRequest = { dismissOptions() }) {
                    DropdownMenuItem(text = { Text(label("details.play", "Play")) },
                        onClick = { dismissOptions(); actions.play(entry) })
                    if (canMove && last > 0 && !compact) {
                        DropdownMenuItem(text = { Text(label("playlists.moveItem", "Move Item")) },
                            enabled = !busy, onClick = onEnterMove)
                    } else if (canMove && compact) {
                        DropdownMenuItem(text = { Text(label("playlists.moveUp", "Move item up")) }, enabled = index > 0,
                            onClick = { dismissOptions(); onCompactMove(index, index - 1) })
                        DropdownMenuItem(text = { Text(label("playlists.moveDown", "Move item down")) }, enabled = index < last,
                            onClick = { dismissOptions(); onCompactMove(index, index + 1) })
                    }
                    DropdownMenuItem(text = { Text(label("playlists.deleteItem", "Remove item")) },
                        onClick = { dismissOptions(); actions.remove(entry) })
                }
            }
        }
    }
}
