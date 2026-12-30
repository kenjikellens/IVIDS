package com.kenjigames.ivids.livetv

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kenjigames.ivids.home.HomeLayout
import com.kenjigames.ivids.resources.Res
import com.kenjigames.ivids.resources.outfit
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.Font

interface LiveNavigation {
    /** A decoder handoff can temporarily own the selected route. */
    fun canPlay(): Boolean = true
    fun play(channel: LiveChannel, channels: List<LiveChannel>)
    fun back()
    fun settings()
    fun favorite(channel: LiveChannel, enabled: Boolean)
}

class LiveScreen(
    private val guide: LiveGuide,
    private val layout: HomeLayout,
    private val navigation: LiveNavigation,
    private val accent: Color = Color(0xff46d369)
) {
    private val phone = layout == HomeLayout.Phone
    private val layoutPolicy = LiveGuideLayoutPolicy()
    private val muted = Color(0xffc2c2c8)
    private val panel = Color(0xff1a1a1c)
    private val widePanel = Color(0xff111113)
    private val shape = RoundedCornerShape(12.dp)

    /** Renders the guide using the route's scroll state, including after fullscreen playback. */
    @Composable
    fun Content(uiState: LiveGuideUiState, detailsEntered: (() -> Unit)? = null, preview: @Composable (LiveChannel) -> Unit) {
        // The entire responsive visit belongs to this guide identity, not the preceding empty/provider guide.
        // Selection changes and viewport moves within the same guide retain their movable slots.
        key(guide) { ContentVisit(uiState, detailsEntered, preview) }
    }

    @Composable
    private fun ContentVisit(uiState: LiveGuideUiState, detailsEntered: (() -> Unit)?, preview: @Composable (LiveChannel) -> Unit) {
        val manager = LocalFocusManager.current
        var editing by remember { mutableStateOf(false) }
        val outfit = FontFamily(Font(Res.font.outfit))
        MaterialTheme(colorScheme = darkColorScheme(primary = accent)) {
            BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xff090909)).onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val direction = when (it.key) {
                        Key.DirectionLeft -> FocusDirection.Left
                        Key.DirectionRight -> FocusDirection.Right
                        Key.DirectionDown -> FocusDirection.Down
                        Key.DirectionUp -> FocusDirection.Up
                        Key.Escape, Key.Back -> {
                            if (guide.searchQuery.isNotEmpty()) guide.search("") else navigation.back()
                            return@onPreviewKeyEvent true
                        }
                        else -> return@onPreviewKeyEvent false
                    }
                    if (editing && (direction == FocusDirection.Left || direction == FocusDirection.Right)) {
                        return@onPreviewKeyEvent false
                    }
                    manager.moveFocus(direction)
                    true
                }) {
                val metrics = remember(maxWidth, maxHeight, layout) {
                    layoutPolicy.resolve(GuideViewport(maxWidth, maxHeight, layout))
                }
                ProvideTextStyle(LocalTextStyle.current.copy(fontFamily = outfit, color = Color.White, fontSize = metrics.rowLabel)) {
                    LiveGuideLayoutHost(metrics, uiState, guide.selected != null, widePanel, shape,
                        toolbar = { Toolbar(metrics) },
                        categories = { placement -> Categories(metrics, placement.horizontal, placement.modifier, uiState.categoryScroll) },
                        channels = { modifier ->
                            Column(modifier, verticalArrangement = Arrangement.spacedBy(metrics.gap)) {
                                Search(metrics) { editing = it }
                                Channels(metrics, uiState.channelScroll)
                            }
                        },
                        details = { placement ->
                            guide.selected?.let {
                                detailsEntered?.invoke()
                                Details(it, placement.modifier, metrics, preview, placement.videoSize)
                            }
                        })
                }
            }
        }
    }

    /** Header actions keep their normal back and settings routes on every viewport. */
    @Composable
    private fun Toolbar(metrics: GuideLayoutMetrics) {
        Row(Modifier.fillMaxWidth().padding(top = metrics.topPadding), verticalAlignment = Alignment.CenterVertically) {
            Action(metrics, navigation::back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            Text("Live TV", fontSize = metrics.title, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            if (!navigation.canPlay()) Text("Opening web player…", color = muted, maxLines = 1)
            Action(metrics, navigation::settings) { Icon(Icons.Outlined.Settings, "Settings", tint = Color.White) }
        }
    }

    @Composable
    private fun Categories(metrics: GuideLayoutMetrics, horizontal: Boolean, modifier: Modifier, state: LazyListState) {
        val categories = guide.categories
        val content: LazyListScope.() -> Unit = {
            items(categories, key = { it.key }) { category ->
                val active = category.key == guide.categoryKey
                val width = if (horizontal) Modifier else Modifier.fillMaxWidth()
                Entry(metrics, width, active, { guide.selectCategory(category.key) }) {
                    if (category.key == "favorites") {
                        Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(20.dp), tint = if (active) accent else muted)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(category.label, if (horizontal) Modifier else Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (active) accent else Color.White)
                    if (!horizontal) Text(category.count.toString(), color = if (active) accent else muted, fontSize = metrics.countLabel)
                }
            }
        }
        if (horizontal) LazyRow(modifier, state, horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
        else LazyColumn(modifier, state, verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }

    @Composable
    private fun Search(metrics: GuideLayoutMetrics, onFocus: (Boolean) -> Unit) {
        var focused by remember { mutableStateOf(false) }
        BasicTextField(guide.searchQuery, guide::search, Modifier.fillMaxWidth().onFocusChanged {
            focused = it.isFocused
            onFocus(focused)
        }.background(panel, shape).border(2.dp, if (focused) Color.White else Color.Transparent, shape),
            textStyle = LocalTextStyle.current, singleLine = true, cursorBrush = SolidColor(accent),
            decorationBox = { input ->
                Row(Modifier.height(metrics.searchHeight).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Search, null, tint = muted)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (guide.searchQuery.isEmpty()) Text("Search for channels.", color = muted, maxLines = 1)
                        input()
                    }
                    if (guide.searchQuery.isNotEmpty()) Action(metrics, { guide.search("") }) {
                        Icon(Icons.Outlined.Close, "Clear search", tint = Color.White)
                    }
                }
            })
    }

    @Composable
    private fun Channels(metrics: GuideLayoutMetrics, state: LazyListState) {
        val channels = guide.filteredChannels
        val initial = remember { guide.selected }
        var pending by remember { mutableStateOf(!phone && initial != null) }
        val requester = remember { FocusRequester() }
        var previous by remember { mutableStateOf(guide.categoryKey to guide.searchQuery) }
        LaunchedEffect(Unit) {
            val index = initial?.let(channels::indexOf) ?: -1
            if (index >= 0) {
                val visible = snapshotFlow { state.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
                if (visible.none { it.index == index }) state.scrollToItem(index)
            }
        }
        LaunchedEffect(guide.categoryKey, guide.searchQuery) {
            val filter = guide.categoryKey to guide.searchQuery
            if (previous != filter) {
                pending = false
                previous = filter
                state.scrollToItem(0)
            }
        }
        if (channels.isEmpty()) {
            Text("No channels found", Modifier.padding(12.dp), color = muted)
            TextButton(onClick = navigation::settings) { Text("Open settings") }
        }
        LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(bottom = 16.dp)) {
            items(channels, key = guide::rowKey) { channel ->
                val active = guide.selected === channel
                val favorite = channel.id in guide.favorites
                val target = if (initial === channel) Modifier.focusRequester(requester) else Modifier
                if (initial === channel && pending) LaunchedEffect(requester) {
                    // The newly mounted row and the root's previous fullscreen focus may settle on different frames.
                    repeat(4) {
                        withFrameNanos { }
                        if (requester.requestFocus()) {
                            pending = false
                            return@LaunchedEffect
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Entry(metrics, target.weight(1f).onFocusChanged { if (it.isFocused && navigation.canPlay()) guide.select(channel) },
                        active, { play(channel) }, { if (navigation.canPlay()) guide.select(channel) }, enabled = navigation.canPlay()) {
                        val logo = Modifier.size(metrics.logoSize)
                        if (channel.logo.isBlank()) Icon(Icons.Outlined.LiveTv, null, logo.padding(4.dp),
                            tint = if (active) accent else muted)
                        else AsyncImage(channel.logo, null, logo)
                        Spacer(Modifier.width(12.dp))
                        Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    }
                    Action(metrics, {
                        guide.toggleFavorite(channel)
                        navigation.favorite(channel, channel.id in guide.favorites)
                    }) {
                        Icon(if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            if (favorite) "Remove from favorites" else "Add to favorites",
                            tint = if (favorite) accent else muted)
                    }
                }
            }
        }
    }

    private fun play(channel: LiveChannel) {
        if (!navigation.canPlay()) return
        guide.select(channel)
        navigation.play(channel, guide.filteredChannels)
    }

    @Composable
    private fun Action(metrics: GuideLayoutMetrics, click: () -> Unit, content: @Composable () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        IconButton(onClick = click, modifier = Modifier.size(metrics.actionSize).onFocusChanged { focused = it.isFocused }
            .border(2.dp, if (focused) Color.White else Color.Transparent, shape), content = content)
    }

    @Composable
    private fun Entry(metrics: GuideLayoutMetrics, modifier: Modifier, active: Boolean, click: () -> Unit,
                      hover: () -> Unit = {}, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
        val interactions = remember { MutableInteractionSource() }
        val hovered by interactions.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        LaunchedEffect(hovered) { if (hovered) hover() }
        val color = when {
            active -> accent.copy(alpha = .14f)
            focused || hovered -> panel
            else -> Color.Transparent
        }
        Row(modifier.heightIn(min = metrics.rowHeight).clip(shape).background(color)
            .border(2.dp, if (focused) Color.White else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interactions, indication = LocalIndication.current, enabled = enabled, onClick = click)
            .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, content = content)
    }

    @Composable
    private fun Details(channel: LiveChannel, modifier: Modifier, metrics: GuideLayoutMetrics,
                        preview: @Composable (LiveChannel) -> Unit, videoSize: Modifier = Modifier) {
        var focused by remember { mutableStateOf(false) }
        Column(modifier, verticalArrangement = Arrangement.spacedBy(if (metrics.portrait) 8.dp else 12.dp)) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(videoSize.aspectRatio(16f / 9f).clip(shape).background(panel)
                    .border(2.dp, if (focused) Color.White else Color.Transparent, shape)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(enabled = navigation.canPlay(), onClickLabel = "Watch " + channel.name) { play(channel) }, contentAlignment = Alignment.Center) {
                    preview(channel)
                }
            }
            Text(channel.name, fontSize = metrics.detailTitle,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (channel.programs.isEmpty() && metrics.epgRows > 0) Text("No program info available", color = muted)
            for (program in channel.programs.take(metrics.epgRows)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(program.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(program.start + " - " + program.end, color = muted)
                }
                program.progress?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
            }
        }
    }
}
