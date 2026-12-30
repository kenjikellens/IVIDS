package com.kenjigames.ivids.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kenjigames.ivids.data.Media
import com.kenjigames.ivids.data.Playlist

/** Displays existing media artwork in reusable, focusable playlist cards without loading a second catalogue. */
internal class PlaylistCollectionView(private val artwork: (Media) -> String,
                                      private val label: (String, String) -> String) {
    /** Adapts the number of columns to the usable viewport. */
    @Composable
    fun Content(lists: List<Playlist>, compact: Boolean, viewport: Dp, initialFocus: FocusRequester,
                header: @Composable () -> Unit, open: (String) -> Unit) {
        BoxWithConstraints(Modifier.widthIn(max = 1320.dp).fillMaxWidth()) {
            val minTile = (viewport * .20f).coerceIn(230.dp, 290.dp)
            val cells = if (compact) GridCells.Fixed(2) else GridCells.Adaptive(minTile)
            val gap = if (compact) 12.dp else (viewport * .016f).coerceIn(14.dp, 20.dp)
            val rowGap = if (compact) 18.dp else (viewport * .022f).coerceIn(20.dp, 28.dp)
            val history = lists.firstOrNull(Playlist::isSystem).takeIf { compact }
            LazyVerticalGrid(cells, modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(bottom = if (compact) 18.dp else 28.dp),
                verticalArrangement = Arrangement.spacedBy(rowGap), horizontalArrangement = Arrangement.spacedBy(gap)) {
                item(span = { GridItemSpan(maxLineSpan) }) { header() }
                history?.let { row ->
                    item(key = row.id, span = { GridItemSpan(maxLineSpan) }) {
                        Card(row, compact, true) { open(row.id) }
                    }
                }
                items(lists.filterNot { it.id == history?.id }, key = { it.id }) { row ->
                    Card(row, compact, false, if (!compact && row.id == lists.firstOrNull()?.id)
                        Modifier.focusRequester(initialFocus) else Modifier) { open(row.id) }
                }
            }
        }
    }

    /** Keeps focus visible, with larger card titles and targets for distant TV viewing. */
    @Composable
    private fun Card(list: Playlist, compact: Boolean, horizontal: Boolean, modifier: Modifier = Modifier, open: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        val images = remember(list) { list.items.asSequence().map { artwork(it.media) }.filter(String::isNotBlank).take(4).toList() }
        val count = if (list.items.size == 1) label("playlists.itemSingle", "1 item") else
            label("playlists.itemPlural", "{count} items").replace("{count}", list.items.size.toString())
        Box(modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = open)) {
            val rim = when {
                compact -> Color.Transparent
                focused -> Color.White
                hovered -> Color.White.copy(alpha = .28f)
                else -> Color.Transparent
            }
            val body: @Composable () -> Unit = {
                Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(list.name, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 20.sp,
                        letterSpacing = (-.16).sp),
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(count, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 16.sp),
                        color = Color(0xffa3a3a3), fontWeight = FontWeight.Medium)
                }
            }
            if (horizontal) BoxWithConstraints {
                val coverWidth = (maxWidth * .38f).coerceAtMost(144.dp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cover(images, compact, rim, Modifier.width(coverWidth))
                    Box(Modifier.weight(1f)) { body() }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 10.dp)) {
                Cover(images, compact, rim, Modifier.fillMaxWidth())
                body()
            }
        }
    }

    /** Uses one cover or a four-item mosaic; empty collections retain a clear placeholder icon. */
    @Composable
    private fun Cover(images: List<String>, compact: Boolean, rim: Color, modifier: Modifier) {
        val shape = RoundedCornerShape(8.dp)
        Box(modifier.aspectRatio(16f / 9f).clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xff222222), Color(0xff161616))))
            .border(BorderStroke(2.dp, rim), shape),
            contentAlignment = Alignment.Center) {
            when {
                images.isEmpty() -> Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, null, Modifier.size(if (compact) 24.dp else 32.dp),
                    tint = Color.White.copy(alpha = .28f))
                images.size < 4 -> AsyncImage(images.first(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Column(Modifier.fillMaxSize()) {
                    images.chunked(2).forEach { band ->
                        Row(Modifier.fillMaxWidth().weight(1f)) {
                            band.forEach { image ->
                                AsyncImage(image, null, Modifier.fillMaxHeight().weight(1f), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                }
            }
        }
    }
}
