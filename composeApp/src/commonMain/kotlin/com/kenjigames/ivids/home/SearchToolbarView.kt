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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Renders the responsive search toolbar, recent searches strip, and filter trigger matching `search.html`. */
class SearchToolbarView(
    private val layout: HomeLayout,
    private val accent: Color,
    private val label: (String, String) -> String
) {
    private val isPhone: Boolean get() = layout == HomeLayout.Phone
    private val isTv: Boolean get() = layout == HomeLayout.Television

    /** Renders the search input row, action buttons, and recent searches strip ordered for the active [layout]. */
    @Composable
    fun Content(
        query: String,
        activeFilterCount: Int,
        recentSearches: List<String>,
        onQueryChange: (String) -> Unit,
        onSearch: () -> Unit,
        onOpenFilters: () -> Unit,
        onSelectRecent: (String) -> Unit,
        onClearRecents: () -> Unit,
        modifier: Modifier = Modifier,
        searchFocusRequester: FocusRequester? = null
    ) {
        val fieldFocusRequester = searchFocusRequester ?: remember { FocusRequester() }
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 10.dp else 14.dp)
        ) {
            if (!isPhone && recentSearches.isNotEmpty()) {
                RecentSearchesRow(recentSearches, onSelectRecent, onClearRecents)
            }
            ToolbarRow(
                query = query,
                activeFilterCount = activeFilterCount,
                fieldFocusRequester = fieldFocusRequester,
                onQueryChange = onQueryChange,
                onSearch = onSearch,
                onOpenFilters = onOpenFilters
            )
            if (isPhone && recentSearches.isNotEmpty()) {
                RecentSearchesRow(recentSearches, onSelectRecent, onClearRecents)
            }
        }
    }

    /** Renders the horizontal toolbar containing the dark search input, clear trigger, Search button, and Filters button. */
    @Composable
    private fun ToolbarRow(
        query: String,
        activeFilterCount: Int,
        fieldFocusRequester: FocusRequester,
        onQueryChange: (String) -> Unit,
        onSearch: () -> Unit,
        onOpenFilters: () -> Unit
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isPhone) 8.dp else 10.dp)
        ) {
            SearchField(
                query = query,
                focusRequester = fieldFocusRequester,
                onQueryChange = onQueryChange,
                onSearch = onSearch,
                modifier = Modifier.weight(1f)
            )
            SearchActionButton(onSearch = onSearch)
            FiltersActionButton(activeFilterCount = activeFilterCount, onOpenFilters = onOpenFilters)
        }
    }

    /** Renders the rounded dark search input with optional leading search icon and inline clear (`×`) button. */
    @Composable
    private fun SearchField(
        query: String,
        focusRequester: FocusRequester,
        onQueryChange: (String) -> Unit,
        onSearch: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val placeholder = label(if (isPhone) "search.title" else "search.placeholder", "Search for movies or series...")
        val clearLabel = label("search.clearRecents", "Clear")

        val containerColor by animateColorAsState(
            targetValue = when {
                isPhone && focused -> Color(0xff222222)
                isPhone -> Color(0xff181818)
                focused -> Color.White.copy(alpha = 0.08f)
                hovered -> Color.White.copy(alpha = 0.12f)
                else -> Color.White.copy(alpha = 0.07f)
            },
            animationSpec = tween(150),
            label = "SearchFieldContainer"
        )
        val borderColor by animateColorAsState(
            targetValue = when {
                isPhone && focused -> Color.White.copy(alpha = 0.22f)
                isPhone -> Color.Transparent
                focused -> Color.White
                hovered -> Color.White.copy(alpha = 0.20f)
                else -> Color.White.copy(alpha = 0.12f)
            },
            animationSpec = tween(150),
            label = "SearchFieldBorder"
        )
        val shape: Shape = if (isPhone) RoundedCornerShape(999.dp) else RoundedCornerShape(10.dp)
        val borderWidth = if (isPhone) 1.dp else 2.dp
        val fieldHeight = if (isTv) 52.dp else 44.dp

        Surface(
            shape = shape,
            color = containerColor,
            border = BorderStroke(borderWidth, borderColor),
            interactionSource = hoverInteraction,
            modifier = modifier
                .heightIn(min = fieldHeight)
                .hoverable(hoverInteraction)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (isPhone) 14.dp else 16.dp,
                        end = if (query.isNotEmpty()) 6.dp else 14.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isPhone) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Box(
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = Color(0xffa3a3a3),
                            fontSize = if (isPhone) 14.sp else 16.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        cursorBrush = SolidColor(accent),
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = if (isPhone) 15.sp else 16.sp,
                            fontWeight = if (isPhone) FontWeight.Medium else FontWeight.SemiBold
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onFocusChanged { focused = it.isFocused }
                            .semantics { contentDescription = placeholder }
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown &&
                                    (event.key == Key.Enter || event.key == Key.NumPadEnter)
                                ) {
                                    onSearch()
                                    true
                                } else false
                            }
                    )
                }
                if (query.isNotEmpty()) {
                    ClearQueryButton(
                        clearLabel = clearLabel,
                        onClick = {
                            onQueryChange("")
                            focusRequester.requestFocus()
                        }
                    )
                }
            }
        }
    }

    /** Renders the inline circular `×` clear trigger inside the search field when a query is present. */
    @Composable
    private fun ClearQueryButton(clearLabel: String, onClick: () -> Unit) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val bgColor by animateColorAsState(
            targetValue = when {
                focused && !isPhone -> Color.White.copy(alpha = 0.14f)
                hovered && !isPhone -> Color.White.copy(alpha = 0.10f)
                else -> Color.Transparent
            },
            animationSpec = tween(150),
            label = "ClearQueryBg"
        )
        val borderColor = if (focused && !isPhone) Color.White else Color.Transparent
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = bgColor,
            border = BorderStroke(2.dp, borderColor),
            interactionSource = hoverInteraction,
            modifier = Modifier
                .size(if (isPhone) 38.dp else 32.dp)
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
                .semantics {
                    role = Role.Button
                    contentDescription = clearLabel
                }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "×",
                    color = if (focused || hovered) Color.White else Color(0xffa3a3a3),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }

    /** Renders the accented primary Search button matching desktop/TV translucent and phone solid-white skins. */
    @Composable
    private fun SearchActionButton(onSearch: () -> Unit) {
        val searchLabel = label("search.button", "Search")
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                isPhone -> Color.White
                focused || hovered -> accent.copy(alpha = 0.38f)
                else -> accent.copy(alpha = 0.24f)
            },
            animationSpec = tween(150),
            label = "SearchButtonBg"
        )
        val borderColor by animateColorAsState(
            targetValue = if (focused && !isPhone) Color.White else Color.Transparent,
            animationSpec = tween(150),
            label = "SearchButtonBorder"
        )
        val contentColor = if (isPhone) Color(0xff090909) else Color.White

        if (isPhone) {
            Surface(
                onClick = onSearch,
                shape = CircleShape,
                color = containerColor,
                modifier = Modifier
                    .size(44.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = searchLabel
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Search, searchLabel, tint = contentColor, modifier = Modifier.size(20.dp))
                }
            }
        } else {
            Surface(
                onClick = onSearch,
                shape = RoundedCornerShape(10.dp),
                color = containerColor,
                contentColor = contentColor,
                border = BorderStroke(2.dp, borderColor),
                interactionSource = hoverInteraction,
                modifier = Modifier
                    .height(if (isTv) 52.dp else 44.dp)
                    .hoverable(hoverInteraction)
                    .onFocusChanged { focused = it.isFocused }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.Search, null, tint = contentColor, modifier = Modifier.size(16.dp))
                    Text(searchLabel, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }

    /** Renders the Filters button with an accented count badge whenever [activeFilterCount] is greater than zero. */
    @Composable
    private fun FiltersActionButton(activeFilterCount: Int, onOpenFilters: () -> Unit) {
        val filtersLabel = label("search.filters", "Filters")
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                isPhone -> Color(0xff1c1c1c)
                focused -> Color.White.copy(alpha = 0.20f)
                hovered -> Color.White.copy(alpha = 0.16f)
                else -> Color.White.copy(alpha = 0.09f)
            },
            animationSpec = tween(150),
            label = "FiltersButtonBg"
        )
        val borderColor by animateColorAsState(
            targetValue = if (focused && !isPhone) Color.White else Color.Transparent,
            animationSpec = tween(150),
            label = "FiltersButtonBorder"
        )

        if (isPhone) {
            Box(modifier = Modifier.size(44.dp)) {
                Surface(
                    onClick = onOpenFilters,
                    shape = CircleShape,
                    color = containerColor,
                    modifier = Modifier
                        .size(44.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = filtersLabel
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Tune, filtersLabel, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
                if (activeFilterCount > 0) {
                    FilterCountBadge(
                        count = activeFilterCount,
                        compact = true,
                        modifier = Modifier.align(Alignment.TopEnd)
                    )
                }
            }
        } else {
            Surface(
                onClick = onOpenFilters,
                shape = RoundedCornerShape(10.dp),
                color = containerColor,
                contentColor = Color.White,
                border = BorderStroke(2.dp, borderColor),
                interactionSource = hoverInteraction,
                modifier = Modifier
                    .height(if (isTv) 52.dp else 44.dp)
                    .hoverable(hoverInteraction)
                    .onFocusChanged { focused = it.isFocused }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.Tune, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Text(filtersLabel, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    if (activeFilterCount > 0) {
                        FilterCountBadge(count = activeFilterCount, compact = false)
                    }
                }
            }
        }
    }

    /** Renders the accented pill badge showing the active filter count. */
    @Composable
    private fun FilterCountBadge(count: Int, compact: Boolean, modifier: Modifier = Modifier) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = accent,
            modifier = modifier
        ) {
            Text(
                text = count.toString(),
                color = Color(0xff050505),
                fontSize = if (compact) 11.sp else 12.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(
                    horizontal = if (compact) 5.dp else 7.dp,
                    vertical = if (compact) 1.dp else 2.dp
                )
            )
        }
    }

    /** Renders the horizontal recent searches strip with a Clear Recents action and clickable term chips. */
    @Composable
    private fun RecentSearchesRow(
        recentSearches: List<String>,
        onSelectRecent: (String) -> Unit,
        onClearRecents: () -> Unit
    ) {
        val recentLabel = label("search.recent", "Recent:")
        val clearRecentsLabel = label("search.clearRecents", "Clear")

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isPhone) 8.dp else 12.dp)
        ) {
            if (!isPhone) {
                Text(
                    text = recentLabel,
                    color = Color(0xffa3a3a3),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            ClearRecentsButton(labelText = clearRecentsLabel, onClick = onClearRecents)
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(end = 4.dp)
            ) {
                items(recentSearches, key = { it }) { term ->
                    RecentChip(term = term, onClick = { onSelectRecent(term) })
                }
            }
        }
    }

    /** Renders the Clear Recents trigger as a compact icon button on Phone or labeled button on Desktop/TV. */
    @Composable
    private fun ClearRecentsButton(labelText: String, onClick: () -> Unit) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                isPhone -> Color.Transparent
                focused -> Color.White.copy(alpha = 0.20f)
                hovered -> Color.White.copy(alpha = 0.16f)
                else -> Color.White.copy(alpha = 0.09f)
            },
            animationSpec = tween(150),
            label = "ClearRecentsBg"
        )
        val borderColor by animateColorAsState(
            targetValue = if (focused && !isPhone) Color.White else Color.Transparent,
            animationSpec = tween(150),
            label = "ClearRecentsBorder"
        )

        if (isPhone) {
            Surface(
                onClick = onClick,
                shape = CircleShape,
                color = containerColor,
                modifier = Modifier
                    .size(44.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = labelText
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Delete, labelText, tint = Color(0xffa3a3a3), modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(8.dp),
                color = containerColor,
                contentColor = Color.White,
                border = BorderStroke(2.dp, borderColor),
                interactionSource = hoverInteraction,
                modifier = Modifier
                    .height(34.dp)
                    .hoverable(hoverInteraction)
                    .onFocusChanged { focused = it.isFocused }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.Delete, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Text(labelText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    /** Renders a single clickable recent search chip with focus border on Desktop/TV and pill style on Phone. */
    @Composable
    private fun RecentChip(term: String, onClick: () -> Unit) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                isPhone -> Color(0xff1c1c1c)
                focused -> Color.White.copy(alpha = 0.16f)
                hovered -> Color.White.copy(alpha = 0.13f)
                else -> Color.White.copy(alpha = 0.06f)
            },
            animationSpec = tween(150),
            label = "RecentChipBg"
        )
        val borderColor by animateColorAsState(
            targetValue = if (focused && !isPhone) Color.White else Color.Transparent,
            animationSpec = tween(150),
            label = "RecentChipBorder"
        )

        Surface(
            onClick = onClick,
            shape = if (isPhone) RoundedCornerShape(999.dp) else RoundedCornerShape(8.dp),
            color = containerColor,
            border = if (isPhone) null else BorderStroke(2.dp, borderColor),
            interactionSource = hoverInteraction,
            modifier = Modifier
                .heightIn(min = if (isPhone) 40.dp else 34.dp)
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = term,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
