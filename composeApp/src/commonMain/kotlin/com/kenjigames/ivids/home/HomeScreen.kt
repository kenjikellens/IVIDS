package com.kenjigames.ivids.home

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.unit.TextUnit
import com.kenjigames.ivids.resources.Res
import com.kenjigames.ivids.resources.outfit
import org.jetbrains.compose.resources.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

enum class HomeLayout { Phone, Television, Desktop }

class HomeScreen(
    private val catalog: Home,
    private val layout: HomeLayout,
    private val navigation: HomeNavigation,
    private val scroll: LazyListState = LazyListState(),
    private val rails: MutableMap<String, LazyListState> = mutableMapOf(),
    private val restore: HomeTitle? = null,
    private val section: HomeDestination = HomeDestination.Home,
    private val recipes: List<CatalogRecipe> = emptyList(),
    private val load: (suspend (CatalogRecipe) -> HomeRow)? = null,
    private val cache: MutableMap<String, HomeRow> = mutableMapOf(),
    private val label: (String, String) -> String = { _, fallback -> fallback }
) {
    private val mobile = layout == HomeLayout.Phone
    private val tv = layout == HomeLayout.Television
    private val background = if (mobile) Color(0xff090909) else Color(0xff101010)
    private val accent = catalog.accent.removePrefix("#").takeIf { it.length == 6 }
        ?.toIntOrNull(16)?.let { Color(it or 0xff000000.toInt()) } ?: Color(0xff46d369)
    private val focusBorder = BorderStroke(2.dp, Color.White)
    private val navigationView = CatalogNavigationView(layout, navigation, accent, label)

    @Composable
    fun Content() {
        val outfit = FontFamily(Font(Res.font.outfit))
        val type = Typography()
        MaterialTheme(
            colorScheme = darkColorScheme(primary = accent, background = background),
            typography = type.copy(
                bodyLarge = type.bodyLarge.copy(fontFamily = outfit),
                labelLarge = type.labelLarge.copy(fontFamily = outfit)
            )
        ) {
            val first = remember { FocusRequester() }
            val sidebar = remember { FocusRequester() }
            val previous = remember { mutableStateOf(first) }
            val initialFocus = remember { mutableStateOf(!mobile && (restore == null || restore === catalog.featured)) }
            val restoringCard = remember { mutableStateOf(!mobile && restore != null && restore !== catalog.featured) }
            val focusManager = LocalFocusManager.current
            BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val direction = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    Key.DirectionLeft -> FocusDirection.Left
                    Key.DirectionRight -> FocusDirection.Right
                    else -> return@onPreviewKeyEvent false
                }
                focusManager.moveFocus(direction)
                true
            }) {
                val screenWidth = maxWidth
                val landscape = mobile && maxWidth >= 540.dp && maxWidth > maxHeight
                val heading = when {
                    landscape -> (maxHeight.value * 0.055f).coerceIn(18f, 24f).sp
                    mobile -> (maxWidth.value * 0.058f).coerceIn(22f, 28f).sp
                    tv -> (maxWidth.value * 0.0345f).coerceIn(30f, 74f).sp
                    else -> (maxWidth.value * 0.026f).coerceIn(28f, 40f).sp
                }
                val padding = when {
                    mobile -> 16.dp
                    tv -> (maxWidth * 0.028f).coerceIn(20.dp, 68.dp)
                    else -> (maxWidth * 0.017f).coerceIn(16.dp, 28.dp)
                }
                val poster = when {
                    landscape -> (maxHeight * 0.31f).coerceIn(82.dp, 138.dp)
                    mobile -> (maxWidth * 0.26f).coerceIn(82.dp, 124.dp)
                    tv -> (maxWidth * 0.105f).coerceIn(108.dp, 254.dp)
                    else -> (maxWidth * 0.083f).coerceIn(98.dp, 126.dp)
                }
                val banner = when {
                    landscape -> maxHeight * 0.42f
                    mobile -> (maxHeight * 0.36f).coerceIn(232.dp, 344.dp)
                    tv -> maxHeight * 0.5f
                    else -> (maxHeight * 0.36f).coerceIn(260.dp, 350.dp)
                }
                val content = @Composable {
                    LazyColumn(Modifier.fillMaxSize().background(background), state = scroll) {
                        item { Feature(first, sidebar, previous, initialFocus, padding, banner, heading, landscape) }
                        items(catalog.rows) { row -> Rail(row, sidebar, previous, padding, poster, restoringCard) }
                        items(recipes, key = { it.id }) { recipe ->
                            val cacheKey = section.name + recipe.id
                            var row by remember(recipe) { mutableStateOf(cache[cacheKey]) }
                            LaunchedEffect(recipe) {
                                if (row == null && load != null) {
                                    try {
                                        row = load.invoke(recipe).also { cache[cacheKey] = it }
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        row = HomeRow(recipe.name, emptyList())
                                    }
                                }
                            }
                            val current = row
                            if (current == null) Spacer(Modifier.height(poster * 1.5f))
                            else if (current.items.isNotEmpty()) Rail(current, sidebar, previous, padding, poster, restoringCard)
                        }
                    }
                }
                if (mobile && !landscape) {
                    Column(Modifier.fillMaxSize().background(background)) {
                        Box(Modifier.weight(1f)) { content() }
                        navigationView.Content(section, sidebar, { previous.value }, screenWidth, false)
                    }
                } else {
                    Row(Modifier.fillMaxSize().background(background)) {
                        navigationView.Content(section, sidebar, { previous.value }, screenWidth, landscape)
                        Box(Modifier.weight(1f)) { content() }
                    }
                }
            }
        }
    }

    @Composable
    private fun Feature(
        first: FocusRequester, sidebar: FocusRequester, previous: MutableState<FocusRequester>,
        initialFocus: MutableState<Boolean>, padding: Dp, height: Dp, heading: TextUnit, landscape: Boolean
    ) {
        var focused by remember { mutableStateOf(false) }
        val centered = mobile && !landscape
        Box(Modifier.fillMaxWidth().height(height)) {
            AsyncImage(catalog.featured.image, null,
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(if (centered) 1f else 0.84f),
                alignment = BiasAlignment(0f, -0.36f), contentScale = ContentScale.Crop)
            val scrim = if (centered) {
                Brush.verticalGradient(0.24f to Color.Transparent, 0.54f to background.copy(alpha = 0.58f),
                    0.74f to background.copy(alpha = 0.88f), 0.98f to background)
            } else {
                Brush.verticalGradient(0.48f to Color.Transparent, 0.84f to background.copy(alpha = 0.7f),
                    0.99f to background)
            }
            Box(Modifier.fillMaxSize().background(scrim))
            if (!centered) {
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                    0.16f to background, 0.28f to background.copy(alpha = 0.86f),
                    0.44f to background.copy(alpha = 0.55f), 0.74f to Color.Transparent
                )))
            }
            Column(
                Modifier.align(if (centered) Alignment.BottomCenter else Alignment.BottomStart)
                    .padding(horizontal = padding, vertical = if (mobile) 20.dp else if (tv) 64.dp else 26.dp)
                    .fillMaxWidth(if (centered) 1f else 0.54f),
                horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(catalog.metadata.substringBefore(" • "), fontSize = 13.sp, color = Color.White)
                    if (" • " in catalog.metadata) {
                        Text("  •  ", color = Color.Gray, fontSize = 13.sp)
                        Icon(Icons.Outlined.Star, null, Modifier.size(14.dp), tint = Color(0xffffcc00))
                        Text(" " + catalog.metadata.substringAfter(" • ").removePrefix("★ "), fontSize = 13.sp, color = Color.White)
                    }
                }
                Text(catalog.featured.title, fontWeight = FontWeight.ExtraBold,
                    fontSize = heading, lineHeight = heading * 1.06f, letterSpacing = heading * -0.035f, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = Color.White,
                    textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start)
                if (!mobile) {
                    Text(catalog.description, maxLines = if (tv) 3 else 2, overflow = TextOverflow.Ellipsis,
                        color = Color.White.copy(alpha = 0.84f), fontSize = if (tv) 22.sp else 14.sp,
                        lineHeight = if (tv) 33.sp else 21.sp)
                }
                Button(
                    onClick = { navigation.details(catalog.featured) },
                    modifier = focusTarget(first, sidebar, previous, true)
                        .onFocusChanged { focused = it.isFocused }
                        .onGloballyPositioned {
                            if (initialFocus.value && first.requestFocus()) initialFocus.value = false
                        }
                        .widthIn(min = if (mobile) 148.dp else if (tv) 134.dp else 105.dp)
                        .height(if (mobile) 44.dp else if (tv) 48.dp else 40.dp),
                    border = if (focused && !mobile) focusBorder else null,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (mobile) Color.White else
                            accent.copy(alpha = if (focused) 0.38f else 0.24f).compositeOver(background),
                        contentColor = if (mobile) background else Color.White
                    ),
                    shape = RoundedCornerShape(if (mobile) 28.dp else 8.dp)
                ) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(label("details.play", "Play"), fontWeight = if (mobile) FontWeight.Bold else FontWeight.ExtraBold,
                        fontSize = if (tv) 16.sp else 15.sp)
                }
            }
        }
    }

    @Composable
    private fun Rail(row: HomeRow, sidebar: FocusRequester, previous: MutableState<FocusRequester>,
        padding: Dp, width: Dp, restoringCard: MutableState<Boolean>) {
        Text(row.name, modifier = Modifier.padding(start = padding, top = 4.dp, bottom = 4.dp),
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (tv) 22.sp else 16.sp)
        LazyRow(
            state = rails.getOrPut(row.name) { LazyListState() },
            contentPadding = PaddingValues(start = padding, end = padding, top = 6.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(if (mobile) 10.dp else 14.dp),
            modifier = Modifier.focusGroup()
        ) {
            items(row.items) { item ->
                val requester = remember { FocusRequester() }
                var focused by remember { mutableStateOf(false) }
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val highlighted = !mobile && (focused || hovered)
                val scale by animateFloatAsState(if (highlighted) 1.04f else 1f, tween(220))
                val shape = RoundedCornerShape(if (mobile) 12.dp else 8.dp)
                Surface(
                    onClick = { navigation.details(item) },
                    shape = shape,
                    border = if (highlighted) focusBorder else null,
                    color = Color(0xff222222),
                    modifier = focusTarget(requester, sidebar, previous, item === row.items.first())
                        .onGloballyPositioned {
                            if (restoringCard.value && item.id == restore?.id && item.type == restore.type) {
                                if (requester.requestFocus()) restoringCard.value = false
                            }
                        }
                        .onFocusChanged { focused = it.isFocused }
                        .hoverable(interaction)
                        .zIndex(if (highlighted) 1f else 0f)
                        .scale(scale)
                        .width(width).aspectRatio(2f / 3f)
                ) {
                    AsyncImage(item.image, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
    }

    private fun focusTarget(
        requester: FocusRequester, sidebar: FocusRequester,
        previous: MutableState<FocusRequester>, first: Boolean
    ) = Modifier.focusRequester(requester)
        .onFocusChanged { if (it.isFocused) previous.value = requester }
        .focusProperties { if (first && !mobile) left = sidebar }

}
