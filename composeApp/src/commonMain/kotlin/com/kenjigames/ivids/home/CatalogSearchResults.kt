package com.kenjigames.ivids.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

/** Presents one catalog result grid; its caller retains all query, paging and navigation ownership. */
internal object CatalogSearchResults {
    /** Renders the responsive poster result grid, empty state, and Load More trigger for [results]. */
    @Composable
    fun Content(
        results: List<HomeTitle>,
        more: Boolean,
        loading: Boolean,
        showEmpty: Boolean,
        layout: HomeLayout,
        grid: LazyGridState,
        restore: HomeTitle?,
        focusFirst: Boolean,
        label: (String, String) -> String,
        onTitle: (HomeTitle) -> Unit,
        onMore: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        val isPhone = layout == HomeLayout.Phone
        val isTv = layout == HomeLayout.Television
        val exhausted = !loading && showEmpty && CatalogSearchPage.isExhausted(results.size, more)

        Column(modifier) {
            if (exhausted) {
                EmptyState(
                    message = label("search.noResults", "No results found"),
                    isPhone = isPhone,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (isPhone) 104.dp else 156.dp),
                    state = grid,
                    verticalArrangement = Arrangement.spacedBy(if (isPhone) 10.dp else 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(results, key = { it.type + it.id }) { title ->
                        val initial = (title.id == restore?.id && title.type == restore?.type) ||
                            (restore == null && focusFirst && title == results.firstOrNull())
                        ResultPosterTile(
                            title = title,
                            isPhone = isPhone,
                            isTv = isTv,
                            requestInitialFocus = initial,
                            onClick = { onTitle(title) }
                        )
                    }
                    if (loading) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(30.dp),
                                    strokeWidth = 3.dp
                                )
                            }
                        }
                    } else if (more) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            LoadMoreButton(
                                text = label("common.loadMore", "Load more"),
                                isPhone = isPhone,
                                onClick = onMore
                            )
                        }
                    }
                }
            }
        }
    }

    /** Renders a dark rounded poster card with hover/focus border states and a single-line ellipsis title. */
    @Composable
    private fun ResultPosterTile(
        title: HomeTitle,
        isPhone: Boolean,
        isTv: Boolean,
        requestInitialFocus: Boolean,
        onClick: () -> Unit
    ) {
        val target = remember { FocusRequester() }
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val borderColor by animateColorAsState(
            targetValue = when {
                focused && !isPhone -> Color.White
                hovered && !isPhone -> Color.White.copy(alpha = 0.36f)
                else -> Color.Transparent
            },
            animationSpec = tween(150),
            label = "PosterTileBorder"
        )
        val cornerRadius = if (isPhone) 8.dp else 12.dp
        val shape = RoundedCornerShape(cornerRadius)

        Surface(
            onClick = onClick,
            shape = shape,
            color = Color(0xff222222),
            border = BorderStroke(2.dp, borderColor),
            interactionSource = hoverInteraction,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(target)
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
                .semantics { role = Role.Button }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius))
                        .background(Color(0xff1a1a1a)),
                    contentAlignment = Alignment.Center
                ) {
                    if (title.image.isNotBlank()) {
                        AsyncImage(
                            model = title.image,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = title.title,
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = if (isPhone) 12.sp else 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                Text(
                    text = title.title,
                    color = Color.White,
                    fontSize = if (isTv) 15.sp else if (isPhone) 12.sp else 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        horizontal = if (isPhone) 6.dp else 10.dp,
                        vertical = if (isPhone) 6.dp else 8.dp
                    )
                )
            }
        }
        LaunchedEffect(requestInitialFocus) {
            if (requestInitialFocus) target.requestFocus()
        }
    }

    /** Renders the centered `.empty-state` placeholder when search or filter results are exhausted. */
    @Composable
    private fun EmptyState(message: String, isPhone: Boolean, modifier: Modifier = Modifier) {
        Box(modifier = modifier.padding(horizontal = 16.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isPhone) Color.Transparent else Color.White.copy(alpha = 0.03f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.42f),
                        modifier = Modifier.size(38.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = message,
                        color = Color(0xffa3a3a3),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    /** Renders the styled Load More pagination button across the full grid width. */
    @Composable
    private fun LoadMoreButton(text: String, isPhone: Boolean, onClick: () -> Unit) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                focused && !isPhone -> Color.White.copy(alpha = 0.20f)
                hovered && !isPhone -> Color.White.copy(alpha = 0.16f)
                else -> Color.White.copy(alpha = 0.09f)
            },
            animationSpec = tween(150),
            label = "LoadMoreBg"
        )
        val borderColor by animateColorAsState(
            targetValue = if (focused && !isPhone) Color.White else Color.Transparent,
            animationSpec = tween(150),
            label = "LoadMoreBorder"
        )

        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            color = containerColor,
            border = BorderStroke(2.dp, borderColor),
            interactionSource = hoverInteraction,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = text,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
