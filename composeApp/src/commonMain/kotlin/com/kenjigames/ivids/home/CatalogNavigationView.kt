package com.kenjigames.ivids.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One navigation implementation for Home and secondary catalog routes. */
internal class CatalogNavigationView(private val layout: HomeLayout, private val navigation: HomeNavigation,
                                     private val accent: Color, private val label: (String, String) -> String) {
    private val mobile = layout == HomeLayout.Phone
    private val tv = layout == HomeLayout.Television
    private val focusBorder = BorderStroke(2.dp, Color.White)

    /** Keeps navigation visible on details, search, playlists and settings just as in the web shell. */
    @Composable
    fun Shell(section: HomeDestination, previous: FocusRequester, detail: Boolean, body: @Composable (Dp) -> Unit) {
        val sidebar = remember { FocusRequester() }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val width = maxWidth
            val landscape = mobile && width >= 540.dp && width > maxHeight
            if (mobile && !landscape) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) { body(width) }
                    Content(section, sidebar, { previous }, width, false, detail)
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    Content(section, sidebar, { previous }, width, landscape, detail)
                    Box(Modifier.weight(1f)) { body(width) }
                }
            }
        }
    }

    /** Paints the original route order and viewport-specific navigation chrome. */
    @Composable
    fun Content(section: HomeDestination, sidebar: FocusRequester, previous: () -> FocusRequester,
                width: Dp, landscape: Boolean, detail: Boolean = false) {
        val bottom = mobile && !landscape
        val desktop = layout == HomeLayout.Desktop
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        var railFocused by remember { mutableStateOf(false) }
        val expanded = !mobile && ((!detail && section in expandedSections) || hovered || railFocused)
        val narrowRail = if (tv) (width * .052f).coerceIn(58.dp, 96.dp) else 56.dp
        val broadRail = if (tv) (width * .14f).coerceIn(192.dp, 280.dp) else if (width <= 960.dp) 176.dp else 172.dp
        val railWidth by animateDpAsState(
            targetValue = if (expanded) broadRail else narrowRail,
            animationSpec = tween(durationMillis = 220),
            label = "NavRailWidth"
        )
        val labelAlpha by animateFloatAsState(
            targetValue = if (expanded) 1f else 0f,
            animationSpec = tween(durationMillis = 160),
            label = "NavRailLabelAlpha"
        )
        val showLabels = railWidth > narrowRail + 8.dp
        val size = if (tv) (width * 0.035f).coerceIn(38.dp, 60.dp) else 38.dp
        val iconSize = if (tv) (width * 0.018f).coerceIn(21.dp, 30.dp) else 20.dp
        val routes = if (bottom) listOf(HomeDestination.Home, HomeDestination.Movies,
            HomeDestination.Series, HomeDestination.Search, HomeDestination.Playlists)
        else listOf(HomeDestination.Search, HomeDestination.Home, HomeDestination.Movies,
            HomeDestination.Series, HomeDestination.Playlists, HomeDestination.LiveTv,
            HomeDestination.Account, HomeDestination.Settings)
        val items = @Composable { group: List<HomeDestination> ->
            group.forEach { destination ->
                var focused by remember { mutableStateOf(false) }
                val itemHover = remember { MutableInteractionSource() }
                val itemHovered by itemHover.collectIsHoveredAsState()
                val currentRoute = destination == section
                val selected = currentRoute && (!desktop || !detail)
                val modifier = Modifier
                    .then(if (currentRoute && !mobile) Modifier.focusRequester(sidebar) else Modifier)
                    .focusProperties { if (!mobile) right = previous() }
                    .onFocusChanged { focused = it.isFocused }
                    .hoverable(itemHover)
                    .then(if (bottom) Modifier.size((width / routes.size).coerceAtMost(60.dp), size)
                        else Modifier.fillMaxWidth().height(size))
                val fill = when {
                    bottom -> Color.Transparent
                    selected -> accent.copy(alpha = if (focused || itemHovered) 0.22f else 0.12f)
                    focused -> Color.White.copy(alpha = 0.16f)
                    itemHovered -> Color.White.copy(alpha = 0.08f)
                    else -> Color.Transparent
                }
                Surface(onClick = { navigation.open(destination) }, modifier = modifier,
                    shape = RoundedCornerShape(8.dp), color = fill,
                    interactionSource = itemHover,
                    border = if (focused && !mobile) focusBorder else null) {
                    val color = if (selected) accent else if (focused || itemHovered) Color.White else Color(0xffa3a3a3)
                    if (!bottom && !landscape) {
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                                Icon(icon(destination), null, Modifier.size(iconSize), tint = color)
                            }
                            if (showLabels) {
                                Text(
                                    title(destination),
                                    color = color,
                                    fontSize = if (tv) (width.value * .011f).coerceIn(15f, 20f).sp else 14.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    letterSpacing = 0.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(end = 6.dp).graphicsLayer { alpha = labelAlpha }
                                )
                            }
                        }
                    } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(if (bottom) 48.dp else size, if (bottom) 30.dp else size)
                            .clip(RoundedCornerShape(50))
                            .background(if (bottom && selected) accent.copy(alpha = 0.16f) else Color.Transparent),
                            contentAlignment = Alignment.Center) {
                            Icon(icon(destination), title(destination), Modifier.size(if (mobile) 21.dp else iconSize), tint = color)
                        }
                        if (bottom) Text(when (destination) {
                            HomeDestination.Playlists -> label("nav.you", "You")
                            HomeDestination.LiveTv -> label("nav.livetv", "Live TV")
                            else -> title(destination)
                        },
                            color = if (selected) Color.White else color, fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
        if (bottom) {
            Row(Modifier.fillMaxWidth().background(Color.Black).navigationBarsPadding().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly) { items(routes) }
        } else if (landscape) {
            LazyColumn(Modifier.width(52.dp).fillMaxHeight().background(Color(0xff0c0c0c)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly) {
                items(routes) { route -> items(listOf(route)) }
            }
        } else {
            Column(Modifier.width(railWidth).clipToBounds().fillMaxHeight()
                .hoverable(hover).onFocusChanged { railFocused = it.hasFocus }.focusGroup()
                .background(Color(0xff0c0c0c))
                .then(if (desktop) Modifier.drawWithContent {
                    drawContent()
                    val x = this.size.width - 0.5f
                    drawLine(Color.White.copy(alpha = .08f), Offset(x, 0f), Offset(x, this.size.height))
                } else Modifier)
                .padding(horizontal = (narrowRail - size) / 2, vertical = size * 0.4f),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(size * (if (desktop) 0.125f else 0.14f))) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                        Icon(if (desktop) Icons.Filled.PlayArrow else Icons.Outlined.PlayArrow, null, Modifier.size(iconSize + 4.dp), tint = accent)
                    }
                    if (showLabels) {
                        Text(
                            label("app.name", "IVIDS"),
                            color = Color.White,
                            fontSize = if (tv) 22.sp else 19.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            modifier = Modifier.graphicsLayer { alpha = labelAlpha }
                        )
                    }
                }
                Spacer(Modifier.height(size * (if (desktop) 0.15f else 0.2f)))
                items(routes.dropLast(2))
                Spacer(Modifier.weight(1f))
                HorizontalDivider(color = Color.White.copy(alpha = .12f))
                Spacer(Modifier.height((size * .27f).coerceAtLeast(6.dp)))
                items(routes.takeLast(2))
            }
        }
    }

    /** Resolves the localized navigation label for [destination]. */
    private fun title(destination: HomeDestination) = when (destination) {
        HomeDestination.LiveTv -> label("nav.livetv", "Live TV")
        else -> label("nav." + destination.name.lowercase(), destination.name)
    }

    private companion object {
        val expandedSections = setOf(HomeDestination.Search, HomeDestination.Playlists, HomeDestination.Account, HomeDestination.Settings)
    }

    /** Uses one icon per route, including the compact You avatar glyph. */
    private fun icon(destination: HomeDestination): ImageVector = when (destination) {
        HomeDestination.Home -> Icons.Outlined.Home
        HomeDestination.Movies -> if (layout == HomeLayout.Desktop) Icons.Outlined.Theaters else Icons.Outlined.Movie
        HomeDestination.Series -> Icons.Outlined.Tv
        HomeDestination.Search -> Icons.Outlined.Search
        HomeDestination.Account -> Icons.Outlined.Person
        HomeDestination.Playlists -> when {
            mobile -> Icons.Outlined.Person
            tv -> Icons.AutoMirrored.Outlined.PlaylistPlay
            else -> Icons.AutoMirrored.Outlined.FormatListBulleted
        }
        HomeDestination.LiveTv -> if (layout == HomeLayout.Desktop) Icons.Outlined.OndemandVideo else Icons.Outlined.LiveTv
        HomeDestination.Settings -> Icons.Outlined.Settings
    }
}
