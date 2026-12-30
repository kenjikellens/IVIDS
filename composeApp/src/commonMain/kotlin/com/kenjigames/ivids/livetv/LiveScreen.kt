package com.kenjigames.ivids.livetv

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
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
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.home.HomeLayout
import com.kenjigames.ivids.resources.Res
import com.kenjigames.ivids.resources.outfit
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.Font

/** Navigation callbacks emitted by [LiveScreen] to the hosting Android or Desktop controller. */
interface LiveNavigation {
    /** A decoder handoff can temporarily own the selected route. */
    fun canPlay(): Boolean = true

    /** Opens fullscreen playback for [channel] using [channels] as the zapping sequence. */
    fun play(channel: LiveChannel, channels: List<LiveChannel>)

    /** Navigates back to the previous application route. */
    fun back()

    /** Opens Live TV or playlist settings. */
    fun settings()

    /** Persists a favorite toggle for [channel]. */
    fun favorite(channel: LiveChannel, enabled: Boolean)
}

/** Responsive Compose Live TV channel guide supporting Phone, Television, and Desktop form factors. */
class LiveScreen(
    private val guide: LiveGuide,
    private val layout: HomeLayout,
    private val navigation: LiveNavigation,
    private val accent: Color = Color(0xff46d369),
    private val i18n: I18nCatalog? = null
) {
    private val phone = layout == HomeLayout.Phone
    private val layoutPolicy = LiveGuideLayoutPolicy()
    private val muted = Color(0xffc2c2c8)
    private val panel = Color(0xff1a1a1c)
    private val widePanel = Color(0xff111113)
    private val mobileSurface = Color(0xff141416)
    private val mobileBorder = Color.White.copy(alpha = 0.10f)
    private val mobileChipBorder = Color.White.copy(alpha = 0.16f)
    private val epgPanelSurface = Color.White.copy(alpha = 0.035f)
    private val shape = RoundedCornerShape(12.dp)
    private val searchMobileShape = RoundedCornerShape(24.dp)

    /** Resolves a localized string from [i18n] with an English fallback. */
    private fun t(key: String, defaultText: String): String = i18n?.text(key, defaultText) ?: defaultText

    /** Renders the guide using the route's scroll state, including after fullscreen playback. */
    @Composable
    fun Content(uiState: LiveGuideUiState, detailsEntered: (() -> Unit)? = null, preview: @Composable (LiveChannel) -> Unit) {
        // The entire responsive visit belongs to this guide identity, not the preceding empty/provider guide.
        // Selection changes and viewport moves within the same guide retain their movable slots.
        key(guide) { ContentVisit(uiState, detailsEntered, preview) }
    }

    /** Hosts the D-pad key handler and adaptive three-pane layout for a single [guide] visit. */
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
        Row(
            Modifier.fillMaxWidth().padding(top = metrics.topPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (phone) 4.dp else 8.dp)
        ) {
            Action(metrics, navigation::back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, t("details.back", "Back"), tint = Color.White)
            }
            Text(t("livetv.title", "Live TV"), fontSize = metrics.title, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            if (!navigation.canPlay()) {
                Text(t("livetv.openingWebPlayer", "Opening web player…"), color = muted, maxLines = 1)
            }
            Action(metrics, navigation::settings) {
                Icon(Icons.Outlined.Settings, t("livetv.settings", "Settings"), tint = Color.White)
            }
        }
    }

    /** Renders touch pill chips on Phone/compact layouts and rounded vertical cards on TV/Desktop. */
    @Composable
    private fun Categories(metrics: GuideLayoutMetrics, horizontal: Boolean, modifier: Modifier, state: LazyListState) {
        val categories = guide.categories
        val content: LazyListScope.() -> Unit = {
            items(categories, key = { it.key }) { category ->
                val active = category.key == guide.categoryKey
                if (phone && horizontal) {
                    MobileCategoryChip(category, active) { guide.selectCategory(category.key) }
                } else {
                    val width = if (horizontal) Modifier else Modifier.fillMaxWidth()
                    Entry(metrics, width, active, { guide.selectCategory(category.key) }) {
                        if (category.key == "favorites") {
                            Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(20.dp), tint = if (active) accent else muted)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(category.label, if (horizontal) Modifier else Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) accent else Color.White)
                        if (!horizontal) {
                            Box(
                                Modifier.background(
                                    if (active) accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f),
                                    CircleShape
                                ).padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(category.count.toString(), color = if (active) accent else muted, fontSize = metrics.countLabel)
                            }
                        }
                    }
                }
            }
        }
        if (horizontal) {
            LazyRow(modifier, state, horizontalArrangement = Arrangement.spacedBy(if (phone) 8.dp else 6.dp), content = content)
        } else {
            LazyColumn(modifier, state, verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        }
    }

    /** Renders a touch-sized OLED pill chip with hover feedback for mobile Live TV categories. */
    @Composable
    private fun MobileCategoryChip(category: LiveCategory, active: Boolean, onClick: () -> Unit) {
        val interactions = remember { MutableInteractionSource() }
        val hovered by interactions.collectIsHoveredAsState()
        val chipColor by animateColorAsState(
            when {
                active -> accent.copy(alpha = 0.14f)
                hovered -> panel
                else -> mobileSurface
            }
        )
        val borderColor by animateColorAsState(if (active) accent else mobileChipBorder)
        Surface(
            onClick = onClick,
            interactionSource = interactions,
            shape = CircleShape,
            color = chipColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.heightIn(min = 44.dp).hoverable(interactions)
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (category.key == "favorites") {
                    Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(16.dp), tint = if (active) accent else muted)
                }
                Text(
                    category.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) accent else Color.White
                )
                Text(
                    category.count.toString(),
                    fontSize = 12.sp,
                    color = if (active) accent.copy(alpha = 0.85f) else muted
                )
            }
        }
    }

    /** Renders the channel search field with responsive mobile/TV styling and clear button. */
    @Composable
    private fun Search(metrics: GuideLayoutMetrics, onFocus: (Boolean) -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val fieldShape = if (phone) searchMobileShape else shape
        val fieldBorder = when {
            focused && !phone -> Color.White
            focused && phone -> accent
            phone -> mobileBorder
            else -> Color.Transparent
        }
        val borderWidth = if (phone && !focused) 1.dp else 2.dp
        BasicTextField(
            guide.searchQuery,
            guide::search,
            Modifier.fillMaxWidth().onFocusChanged {
                focused = it.isFocused
                onFocus(focused)
            }.background(if (phone) mobileSurface else panel, fieldShape)
                .border(borderWidth, fieldBorder, fieldShape),
            textStyle = LocalTextStyle.current,
            singleLine = true,
            cursorBrush = SolidColor(accent),
            decorationBox = { input ->
                Row(
                    Modifier.height(metrics.searchHeight).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Search, null, tint = muted)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (guide.searchQuery.isEmpty()) {
                            Text(t("livetv.searchPlaceholder", "Search channels..."), color = muted, maxLines = 1)
                        }
                        input()
                    }
                    if (guide.searchQuery.isNotEmpty()) Action(metrics, { guide.search("") }) {
                        Icon(Icons.Outlined.Close, t("common.close", "Close"), tint = Color.White)
                    }
                }
            }
        )
    }

    /** Renders flush hairline channel rows on Phone and rounded D-pad focus cards on TV/Desktop. */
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
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("livetv.noChannels", "No channels found"), color = muted)
                Button(onClick = navigation::settings) { Text(t("livetv.settings", "Open settings")) }
            }
        }
        LazyColumn(
            state = state,
            verticalArrangement = Arrangement.spacedBy(if (phone) 0.dp else 4.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            itemsIndexed(channels, key = { _, channel -> guide.rowKey(channel) }) { index, channel ->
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
                if (phone) {
                    if (index == 0) HorizontalDivider(color = mobileBorder)
                    MobileChannelRow(channel, active, favorite)
                    HorizontalDivider(color = mobileBorder)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Entry(
                            metrics,
                            target.weight(1f).onFocusChanged { if (it.isFocused && navigation.canPlay()) guide.select(channel) },
                            active,
                            { play(channel) },
                            { if (navigation.canPlay()) guide.select(channel) },
                            enabled = navigation.canPlay()
                        ) {
                            ChannelRowContent(channel, active, logoSize = metrics.logoSize, mobileRow = false)
                        }
                        Action(metrics, {
                            guide.toggleFavorite(channel)
                            navigation.favorite(channel, channel.id in guide.favorites)
                        }) {
                            Icon(
                                if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                t("livetv.favorites", "Favorites"),
                                tint = if (favorite) accent else muted
                            )
                        }
                    }
                }
            }
        }
    }

    /** Renders an edge-to-edge mobile touch row with animated hover feedback, 56dp target, and 44dp favorite action. */
    @Composable
    private fun MobileChannelRow(channel: LiveChannel, active: Boolean, favorite: Boolean) {
        val interactions = remember { MutableInteractionSource() }
        val hovered by interactions.collectIsHoveredAsState()
        val rowColor by animateColorAsState(
            when {
                active -> accent.copy(alpha = 0.12f)
                hovered -> panel.copy(alpha = 0.55f)
                else -> Color.Transparent
            }
        )
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 56.dp)
                .background(rowColor)
                .hoverable(interactions)
                .clickable(interactionSource = interactions, indication = LocalIndication.current, enabled = navigation.canPlay()) { play(channel) }
                .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (active) {
                Box(Modifier.width(3.dp).height(28.dp).background(accent, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(8.dp))
            } else {
                Spacer(Modifier.width(11.dp))
            }
            Box(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChannelRowContent(channel, active, logoSize = 36.dp, mobileRow = true)
                }
            }
            IconButton(
                onClick = {
                    guide.toggleFavorite(channel)
                    navigation.favorite(channel, channel.id in guide.favorites)
                },
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    t("livetv.favorites", "Favorites"),
                    tint = if (favorite) accent else muted
                )
            }
        }
    }

    /** Renders channel logo, title, optional primary category subtitle on mobile, and active-preview indicator. */
    @Composable
    private fun RowScope.ChannelRowContent(
        channel: LiveChannel,
        active: Boolean,
        logoSize: androidx.compose.ui.unit.Dp,
        mobileRow: Boolean
    ) {
        val logoBoxShape = RoundedCornerShape(8.dp)
        Box(
            Modifier.size(logoSize)
                .background(Color.White.copy(alpha = 0.06f), logoBoxShape)
                .border(1.dp, if (mobileRow) mobileBorder else Color.Transparent, logoBoxShape)
                .padding(4.dp),
            contentAlignment = Alignment.Center
        ) {
            if (channel.logo.isBlank()) {
                Icon(Icons.Outlined.LiveTv, null, Modifier.fillMaxSize(), tint = if (active) accent else muted)
            } else {
                AsyncImage(channel.logo, null, Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                channel.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                color = if (active) accent else Color.White
            )
            if (mobileRow && channel.group.isNotBlank()) {
                Text(
                    channel.group.substringBefore(';').substringBefore('|').trim(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp,
                    color = muted
                )
            }
        }
        if (active) {
            Spacer(Modifier.width(8.dp))
            PreviewRowIndicator()
            if (!mobileRow) {
                Spacer(Modifier.width(6.dp))
                Box(Modifier.width(3.dp).height(18.dp).background(accent, RoundedCornerShape(2.dp)))
            }
        }
    }

    /** Displays an inline active-preview pill on the currently previewed channel row. */
    @Composable
    private fun PreviewRowIndicator() {
        Row(
            Modifier.background(accent.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
                .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(13.dp), tint = accent)
            Text(t("livetv.live", "LIVE"), color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }

    /** Opens fullscreen playback for [channel] when playback navigation is available. */
    private fun play(channel: LiveChannel) {
        if (!navigation.canPlay()) return
        guide.select(channel)
        navigation.play(channel, guide.filteredChannels)
    }

    /** Renders a touch-clean icon action on Phone or a hover/D-pad white-bordered icon button on TV/Desktop. */
    @Composable
    private fun Action(metrics: GuideLayoutMetrics, click: () -> Unit, content: @Composable () -> Unit) {
        val interactions = remember { MutableInteractionSource() }
        val hovered by interactions.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val borderColor by animateColorAsState(
            when {
                focused && !phone -> Color.White
                hovered && !phone -> Color.White.copy(alpha = 0.45f)
                else -> Color.Transparent
            }
        )
        IconButton(
            onClick = click,
            interactionSource = interactions,
            modifier = Modifier.size(metrics.actionSize)
                .onFocusChanged { focused = it.isFocused }
                .hoverable(interactions)
                .border(2.dp, borderColor, shape),
            content = content
        )
    }

    /** Renders an interactive category or channel row with animated hover, active accent, and white D-pad focus border. */
    @Composable
    private fun Entry(metrics: GuideLayoutMetrics, modifier: Modifier, active: Boolean, click: () -> Unit,
                      hover: () -> Unit = {}, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
        val interactions = remember { MutableInteractionSource() }
        val hovered by interactions.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        LaunchedEffect(hovered) { if (hovered) hover() }
        val backgroundColor by animateColorAsState(
            when {
                active -> accent.copy(alpha = .14f)
                focused || hovered -> panel
                else -> Color.Transparent
            }
        )
        val borderColor by animateColorAsState(if (focused && !phone) Color.White else Color.Transparent)
        Row(modifier.heightIn(min = metrics.rowHeight).clip(shape).background(backgroundColor)
            .border(2.dp, borderColor, shape)
            .onFocusChanged { focused = it.isFocused }
            .hoverable(interactions)
            .clickable(interactionSource = interactions, indication = LocalIndication.current, enabled = enabled, onClick = click)
            .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, content = content)
    }

    /** Renders the live preview surface and clean EPG panel matching `livetv.html` & `global.css` / `global-mobile.css`. */
    @Composable
    private fun Details(channel: LiveChannel, modifier: Modifier, metrics: GuideLayoutMetrics,
                        preview: @Composable (LiveChannel) -> Unit, videoSize: Modifier = Modifier) {
        val interactions = remember { MutableInteractionSource() }
        val hovered by interactions.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val previewBorder by animateColorAsState(
            when {
                focused && !phone -> Color.White
                hovered && !phone -> Color.White.copy(alpha = 0.45f)
                else -> Color.Transparent
            }
        )
        Column(modifier, verticalArrangement = Arrangement.spacedBy(if (metrics.portrait) 8.dp else 10.dp)) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(videoSize.aspectRatio(16f / 9f).clip(shape).background(panel)
                    .border(2.dp, previewBorder, shape)
                    .onFocusChanged { focused = it.isFocused }
                    .hoverable(interactions)
                    .clickable(interactionSource = interactions, indication = LocalIndication.current, enabled = navigation.canPlay(), onClickLabel = "${t("livetv.watchLive", "Watch Live")} ${channel.name}") {
                        play(channel)
                    }, contentAlignment = Alignment.Center) {
                    preview(channel)
                }
            }
            val epgShape = RoundedCornerShape(if (phone) 10.dp else 14.dp)
            val epgContainerModifier = if (phone) {
                Modifier.fillMaxWidth().background(widePanel, epgShape).border(1.dp, mobileBorder, epgShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            } else {
                Modifier.fillMaxWidth().background(epgPanelSurface, epgShape)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            }
            Column(epgContainerModifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    channel.name,
                    fontSize = metrics.detailTitle,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (channel.programs.isEmpty() && metrics.epgRows > 0) {
                    Text(t("livetv.noEpgInfo", "No program info available"), color = muted, fontSize = metrics.countLabel)
                } else if (metrics.epgRows > 0) {
                    val visiblePrograms = channel.programs.take(metrics.epgRows)
                    val currentProgram = visiblePrograms.firstOrNull { it.progress != null }
                    val upcomingPrograms = visiblePrograms.filter { it.progress == null }
                    if (currentProgram != null) {
                        Text(t("livetv.playingNow", "Playing Now"), color = accent, fontSize = metrics.countLabel, fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(currentProgram.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Text(currentProgram.timeRange(), color = muted, fontSize = metrics.countLabel)
                        }
                        currentProgram.progress?.let {
                            LinearProgressIndicator(
                                progress = { it },
                                modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                                color = accent,
                                trackColor = Color.White.copy(alpha = 0.12f)
                            )
                        }
                    }
                    if (upcomingPrograms.isNotEmpty()) {
                        if (currentProgram != null) HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                        Text(t("livetv.upcoming", "Upcoming Programs"), color = muted, fontSize = metrics.countLabel, fontWeight = FontWeight.SemiBold)
                        for (program in upcomingPrograms) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(program.timeRange(), color = muted, fontSize = metrics.countLabel)
                                Text(program.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = 0.85f))
                            }
                        }
                    }
                }
            }
        }
    }
}
