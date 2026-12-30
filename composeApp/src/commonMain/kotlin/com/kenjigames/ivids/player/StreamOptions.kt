package com.kenjigames.ivids.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kenjigames.ivids.data.I18nCatalog

/** Renders the hierarchical Stream Options, Select Server, and Track selection overlay. */
class StreamOptions(
    private val session: PlayerSession,
    private val mobile: Boolean,
    private val accent: Color,
    private val back: () -> Unit,
    private val live: Boolean = false,
    private val dismissOutside: (() -> Unit)? = null,
    private val webFallback: (() -> Unit)? = null,
    private val i18n: I18nCatalog? = null
) {
    /** Represents one display row inside [StreamOptions]. */
    private class RowItem(
        val label: String,
        val value: String,
        val active: Boolean,
        val action: () -> Unit
    )

    /** Composes the active Stream Options menu sheet or TV/Desktop modal. */
    @Composable
    fun Content(activeMenu: PlayerSession.Menu? = session.menu) {
        val menu = activeMenu ?: return
        val servers = menu == PlayerSession.Menu.Servers
        val track = session.tracks.firstOrNull { it.kind == session.category }
        val serverItems = if (servers || menu == PlayerSession.Menu.Options) session.serverMenuItems() else emptyList()
        val rows = if (servers) {
            buildList {
                serverItems.forEach { item ->
                    add(RowItem(item.label, item.subtitle.orEmpty(), item.active) {
                        session.selectServerItem(item)
                    })
                }
                // Only a failed manual Windows VOD choice exposes this exact-source recovery.
                if (!live) session.directWebChoice?.let { choice ->
                    add(RowItem(text("player.useWebPlayer", "Use web player"), "", false) {
                        session.useDirectWeb(choice)
                    })
                }
            }
        } else if (menu == PlayerSession.Menu.Tracks) {
            track?.options.orEmpty().map { choice ->
                RowItem(choice.label, "", choice.active) { session.chooseTrack(choice) }
            }
        } else {
            buildList {
                if (serverItems.isNotEmpty() || session.sourceCount > 0 || session.servers.isNotEmpty()) {
                    add(RowItem(text("player.selectServer", "Select Server"), session.currentServer, false, session::openServers))
                }
                session.tracks.forEach { group ->
                    val value = group.options.firstOrNull { it.active }?.label.orEmpty()
                    add(RowItem(group.kind.displayTitle(i18n), value, false) { session.openTracks(group.kind) })
                }
                session.nextEpisode?.let {
                    add(RowItem(text("player.nextEpisode", "Next Episode"), it.label, false, session::nextEpisode))
                }
                if (live) webFallback?.let {
                    add(RowItem(text("player.useWebPlayer", "Use web player"), "", false, it))
                }
            }
        }
        val selected = when (menu) {
            PlayerSession.Menu.Servers -> {
                val activeIdx = serverItems.indexOfFirst { it.active }
                if (activeIdx >= 0) activeIdx else session.focusedServer
            }
            PlayerSession.Menu.Tracks -> rows.indexOfFirst { it.active }.coerceAtLeast(0)
            else -> if (track == null) 0 else session.tracks.indexOf(track) +
                if (serverItems.isNotEmpty() || session.sourceCount > 0 || session.servers.isNotEmpty()) 1 else 0
        }.coerceIn(0, rows.lastIndex.coerceAtLeast(0))

        val focus = remember(menu, selected) { FocusRequester() }
        var pending by remember(focus) { mutableStateOf(true) }
        val initialFocus = Modifier.focusRequester(focus).onGloballyPositioned {
            if (pending && session.menu != null && focus.requestFocus()) pending = false
        }
        val list = rememberLazyListState()
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (live) 0f else 0.78f))
                .padding(if (mobile || live) 0.dp else 24.dp),
            contentAlignment = if (live) Alignment.CenterEnd else Alignment.Center
        ) {
            val scale = if (mobile) 1f else (maxWidth.value / 1280f).coerceIn(1f, 1.28f)
            val drawerWidth = if (mobile) minOf(270.dp, maxWidth * .8f)
            else minOf(maxWidth, (maxWidth * .28f).coerceIn(300.dp, 390.dp))
            if (live && dismissOutside != null) {
                Box(
                    Modifier.align(Alignment.CenterStart).width(maxWidth - drawerWidth).fillMaxHeight()
                        .pointerInput(dismissOutside) { detectTapGestures { dismissOutside.invoke() } }
                )
            }
            val panel = if (live) {
                Modifier.width(drawerWidth).fillMaxHeight().safeDrawingPadding()
            } else if (mobile) {
                Modifier.fillMaxSize().background(Color(0xff090909)).safeDrawingPadding()
            } else {
                Modifier.widthIn(max = 560.dp * scale).fillMaxWidth()
            }
            Surface(
                modifier = panel,
                color = if (live) Color(0xff0a0a0a).copy(alpha = .94f) else if (mobile) Color(0xff090909) else Color(0xff161616),
                shape = RoundedCornerShape(if (mobile || live) 0.dp else 14.dp),
                border = if (mobile && !live) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
            ) {
                Column(
                    Modifier.padding(
                        horizontal = if (live) 16.dp else if (mobile) 0.dp else 24.dp,
                        vertical = if (live) 16.dp else if (mobile) 0.dp else 20.dp
                    )
                ) {
                    val title = when (menu) {
                        PlayerSession.Menu.Servers -> text("player.selectServer", "Select Server")
                        PlayerSession.Menu.Tracks -> track?.kind?.displayTitle(i18n).orEmpty()
                        else -> text("livetv.streamOptions", "Stream Options")
                    }
                    Header(title, if (rows.isEmpty()) initialFocus else Modifier, scale, menu == PlayerSession.Menu.Options)
                    if (servers) session.error?.let { errMsg ->
                        val bannerText = if (session.isVodMode || session.rateLimitSeconds != null) errMsg
                        else "HTTP ${session.focusedServer + 1} · $errMsg"
                        Text(
                            bannerText,
                            color = Color(0xffff938d),
                            fontSize = 14.sp * scale,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                        )
                    }
                    if (menu == PlayerSession.Menu.Tracks && session.category == TrackKind.Subtitles) {
                        session.subtitleStatus?.let { statusMsg ->
                            Text(
                                statusMsg,
                                color = Color(0xffff938d),
                                fontSize = 14.sp * scale,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                            )
                        }
                    }
                    LazyColumn(
                        state = list,
                        contentPadding = PaddingValues(vertical = if (mobile) 0.dp else 12.dp),
                        verticalArrangement = Arrangement.spacedBy(if (mobile) 0.dp else 8.dp)
                    ) {
                        itemsIndexed(rows) { index, item ->
                            Option(
                                item = item,
                                choice = menu != PlayerSession.Menu.Options,
                                modifier = if (index == selected) initialFocus else Modifier,
                                scale = scale
                            )
                        }
                    }
                }
            }
        }
        LaunchedEffect(menu, selected, rows.size) {
            if (rows.isNotEmpty()) list.scrollToItem(selected)
        }
    }

    /** Renders the panel header with animated hover/focus back button and localized section title. */
    @Composable
    private fun Header(title: String, focus: Modifier, scale: Float, rootMenu: Boolean) {
        var focused by remember { mutableStateOf(false) }
        val interactionSource = remember { MutableInteractionSource() }
        val hovered by interactionSource.collectIsHoveredAsState()
        val highlighted = (focused || hovered) && !mobile
        val fill by animateColorAsState(
            if (highlighted) Color.White.copy(alpha = 0.14f) else Color.Transparent,
            animationSpec = tween(150)
        )
        val borderColor by animateColorAsState(
            if (highlighted) Color.White else Color.Transparent,
            animationSpec = tween(150)
        )
        val backLabel = if (rootMenu) text("livetv.close", "Close") else text("details.back", "Back")
        Box(
            Modifier.fillMaxWidth().heightIn(min = 56.dp * scale)
                .padding(horizontal = if (mobile) 8.dp else 0.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                onClick = back,
                modifier = Modifier.align(Alignment.CenterStart).size(44.dp * scale)
                    .then(focus)
                    .hoverable(interactionSource)
                    .onFocusChanged { focused = it.isFocused },
                shape = RoundedCornerShape(8.dp),
                color = fill,
                border = if (!mobile && borderColor.alpha > 0f) BorderStroke(2.dp, borderColor) else null
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, backLabel, Modifier.size(22.dp * scale), tint = Color.White)
                }
            }
            if (live) LiveTitle(title, scale)
            else Text(
                title,
                fontSize = if (mobile) 19.sp else 23.sp * scale,
                color = Color.White,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 52.dp * scale),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
    }

    /** Symmetric reservation for the actual close action; wrap only when minimum size cannot fit. */
    @Composable
    private fun LiveTitle(title: String, scale: Float) {
        val measure = rememberTextMeasurer()
        val style = LocalTextStyle.current.copy(fontWeight = FontWeight.Bold)
        val density = LocalDensity.current
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 48.dp * scale)) {
            val available = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
            val fit = LiveDrawerHeaderPolicy.fit(available, if (mobile) 19f else 23f * scale) { size ->
                measure.measure(AnnotatedString(title), style.copy(fontSize = size.sp), softWrap = false, maxLines = 1).size.width
            }
            Text(
                title,
                style = style,
                color = Color.White,
                fontSize = fit.fontSp.sp,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                textAlign = TextAlign.Center,
                maxLines = if (fit.wrap) Int.MAX_VALUE else 1
            )
        }
    }

    /** Renders a single option row styled for Phone touch lists or TV/Desktop animated hover/focus cards. */
    @Composable
    private fun Option(item: RowItem, choice: Boolean, modifier: Modifier, scale: Float) {
        var focused by remember { mutableStateOf(false) }
        val interactionSource = remember { MutableInteractionSource() }
        val hovered by interactionSource.collectIsHoveredAsState()
        val highlighted = (focused || hovered) && !mobile
        val targetFill = when {
            item.active && highlighted -> accent.copy(alpha = 0.20f)
            item.active -> accent.copy(alpha = 0.10f)
            mobile -> Color.Transparent
            highlighted -> Color.White.copy(alpha = 0.14f)
            else -> Color.White.copy(alpha = 0.055f)
        }
        val fill by animateColorAsState(targetFill, animationSpec = tween(150))
        val targetBorder = when {
            highlighted -> Color.White
            item.active && !mobile -> accent.copy(alpha = 0.65f)
            else -> Color.Transparent
        }
        val borderColor by animateColorAsState(targetBorder, animationSpec = tween(150))
        val border = if (!mobile && borderColor.alpha > 0f) {
            BorderStroke(if (highlighted) 2.dp else 1.dp, borderColor)
        } else {
            null
        }
        Surface(
            onClick = item.action,
            modifier = modifier
                .fillMaxWidth()
                .hoverable(interactionSource)
                .onFocusChanged { focused = it.isFocused },
            color = fill,
            shape = RoundedCornerShape(if (mobile) 0.dp else 8.dp),
            border = border
        ) {
            Row(
                Modifier.heightIn(min = if (mobile) 58.dp else 54.dp * scale)
                    .padding(horizontal = 18.dp * scale, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    item.label,
                    modifier = Modifier.weight(1f),
                    color = if (item.active) accent else Color.White,
                    fontWeight = FontWeight.Medium,
                    fontSize = 16.sp * scale
                )
                if (choice) {
                    if (item.value.isNotEmpty()) {
                        Text(
                            item.value,
                            color = Color(0xffbcbcbc),
                            fontSize = 14.sp * scale,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(0.75f),
                            textAlign = TextAlign.End
                        )
                    }
                    if (item.active) Icon(Icons.Filled.Check, null, Modifier.size(18.dp * scale), tint = accent)
                } else {
                    Text(
                        item.value,
                        color = Color(0xffbcbcbc),
                        fontSize = 15.sp * scale,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(0.8f),
                        textAlign = TextAlign.End
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        null,
                        Modifier.size(16.dp * scale),
                        tint = Color(0xffa3a3a3)
                    )
                }
            }
        }
        if (mobile) HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
    }

    /** Resolves a localized label for [key] with [fallback]. */
    private fun text(key: String, fallback: String): String = i18n?.text(key, fallback) ?: fallback
}
