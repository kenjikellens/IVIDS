package com.kenjigames.ivids.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/** Presents one catalog result grid; its caller retains all query, paging and navigation ownership. */
internal object CatalogSearchResults {
    @Composable
    fun Content(results: List<HomeTitle>, more: Boolean, loading: Boolean, showEmpty: Boolean,
                layout: HomeLayout, grid: LazyGridState, restore: HomeTitle?, focusFirst: Boolean,
                label: (String, String) -> String, onTitle: (HomeTitle) -> Unit, onMore: () -> Unit,
                modifier: Modifier = Modifier) {
        Column(modifier) {
            if (!loading && showEmpty && CatalogSearchPage.isExhausted(results.size, more)) {
                Text(label("search.noResults", "No results"))
            }
            LazyVerticalGrid(GridCells.Adaptive(if (layout == HomeLayout.Phone) 104.dp else 156.dp),
                state = grid, verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                items(results, key = { it.type + it.id }) { title ->
                    val target = remember { FocusRequester() }
                    var focused by remember { mutableStateOf(false) }
                    val initial = (title.id == restore?.id && title.type == restore?.type) ||
                        (restore == null && focusFirst && title == results.firstOrNull())
                    Surface(onClick = { onTitle(title) }, modifier = Modifier.focusRequester(target).semantics { role = Role.Button }
                        .onFocusChanged { focused = it.isFocused },
                        border = if (focused) BorderStroke(2.dp, Color.White) else null) {
                        Column {
                            AsyncImage(title.image, null, Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                                contentScale = ContentScale.Crop)
                            Text(title.title, maxLines = 1)
                        }
                    }
                    LaunchedEffect(initial) { if (initial) target.requestFocus() }
                }
                if (more && !loading) item(span = { GridItemSpan(maxLineSpan) }) {
                    Button(onClick = onMore) { Text(label("common.loadMore", "Load more")) }
                }
            }
        }
    }
}
