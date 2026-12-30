package com.kenjigames.ivids.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

/** Resolves a relative TMDB image path or passes through an already resolved HTTP(S) URL. */
private fun defaultTmdbImageUrl(path: String, size: String): String = when {
    path.startsWith("https://") || path.startsWith("http://") -> path
    path.startsWith('/') -> "https://image.tmdb.org/t/p/$size$path"
    else -> ""
}

/** Formats episode runtime minutes into compact hour/minute labels (e.g. "45m" or "1h 15m"). */
private fun formatEpisodeRuntime(minutes: Int?): String {
    if (minutes == null || minutes <= 0) return ""
    if (minutes < 60) return "${minutes}m"
    val hours = minutes / 60
    val rem = minutes % 60
    return if (rem > 0) "${hours}h ${rem}m" else "${hours}h"
}

/** Tab sections available inside the details view matching the web GUI details page. */
private enum class DetailsTab { Seasons, Extra, About }

/** Renders full movie and series details with mobile portrait and desktop/TV responsive layouts. */
class MediaDetailsView(
    private val layout: HomeLayout,
    private val accent: Color = Color(0xff46d369),
    private val label: (String, String) -> String = { _, fallback -> fallback },
    private val imageUrl: (path: String, size: String) -> String = ::defaultTmdbImageUrl
) {
    private val mobile = layout == HomeLayout.Phone
    private val tv = layout == HomeLayout.Television
    private val background = if (mobile) Color(0xff090909) else Color(0xff101010)
    private val focusBorder = BorderStroke(2.dp, Color.White)

    /** Displays backdrop artwork, hero metadata, action buttons, tabbed panes, and recommendations. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun Content(
        details: CatalogDetails,
        episodes: List<CatalogEpisode> = emptyList(),
        selectedSeason: Int? = null,
        episodesLoading: Boolean = false,
        watchedSeason: Int? = null,
        watchedEpisode: Int? = null,
        playlistEnabled: Boolean = true,
        scrollState: LazyListState = rememberLazyListState(),
        onBack: () -> Unit = {},
        onPlay: (season: Int?, episode: Int?) -> Unit = { _, _ -> },
        onPlayTrailer: (ytKey: String) -> Unit = {},
        onAddToPlaylist: () -> Unit = {},
        onSelectSeason: (Int) -> Unit = {},
        onSelectTitle: (HomeTitle) -> Unit = {},
        onGenreClick: (MediaGenre) -> Unit = {}
    ) {
        val sortedSeasons = remember(details.seasons) { details.seasons.distinct().sorted() }
        val hasSeasons = details.title.type == "tv" && sortedSeasons.isNotEmpty()
        val extraVideos = remember(details.videos, details.trailer) {
            if (details.videos.isNotEmpty()) details.videos
            else details.trailer?.takeIf { it.isNotBlank() }?.let {
                listOf(MediaVideo(it, label("details.watchTrailer", "Watch Trailer"), it, "Trailer"))
            }.orEmpty()
        }
        val defaultTab = when {
            hasSeasons -> DetailsTab.Seasons
            extraVideos.isNotEmpty() -> DetailsTab.Extra
            else -> DetailsTab.About
        }
        var activeTab by remember(details.title.id, details.title.type, hasSeasons) { mutableStateOf(defaultTab) }
        val defaultSeason = sortedSeasons.firstOrNull { it == 1 } ?: sortedSeasons.firstOrNull()
        var activeSeason by remember(details.title.id, sortedSeasons) { mutableStateOf(selectedSeason ?: defaultSeason) }
        LaunchedEffect(selectedSeason) {
            if (selectedSeason != null) activeSeason = selectedSeason
        }
        LaunchedEffect(details.title.id, defaultSeason) {
            if (selectedSeason == null && defaultSeason != null) {
                onSelectSeason(defaultSeason)
            }
        }
        val visibleTabs = remember(hasSeasons) {
            listOfNotNull(DetailsTab.Seasons.takeIf { hasSeasons }, DetailsTab.Extra, DetailsTab.About)
        }
        val playFocus = remember(details.title.id) { FocusRequester() }

        BoxWithConstraints(Modifier.fillMaxSize().background(background)) {
            val viewportWidth = maxWidth
            val horizontalPadding = when {
                mobile -> 16.dp
                tv -> (viewportWidth * 0.04f).coerceIn(28.dp, 64.dp)
                else -> (viewportWidth * 0.04f).coerceIn(24.dp, 56.dp)
            }

            LazyColumn(
                state = scrollState,
                modifier = Modifier.fillMaxSize().background(background),
                contentPadding = PaddingValues(bottom = if (mobile) 36.dp else 48.dp)
            ) {
                item(key = "hero") {
                    HeroSection(
                        details = details,
                        extraVideos = extraVideos,
                        activeSeason = activeSeason,
                        watchedSeason = watchedSeason,
                        watchedEpisode = watchedEpisode,
                        playlistEnabled = playlistEnabled,
                        horizontalPadding = horizontalPadding,
                        viewportWidth = viewportWidth,
                        playFocus = playFocus,
                        onBack = onBack,
                        onPlay = onPlay,
                        onPlayTrailer = onPlayTrailer,
                        onAddToPlaylist = onAddToPlaylist,
                        onGenreClick = onGenreClick
                    )
                }

                item(key = "tabs") {
                    TabStrip(
                        tabs = visibleTabs,
                        activeTab = activeTab,
                        horizontalPadding = horizontalPadding,
                        onSelectTab = { activeTab = it }
                    )
                }

                when (activeTab) {
                    DetailsTab.Seasons -> {
                        item(key = "panel-seasons") {
                            SeasonsPanel(
                                seasons = sortedSeasons,
                                activeSeason = activeSeason,
                                episodes = episodes,
                                episodesLoading = episodesLoading,
                                watchedSeason = watchedSeason,
                                watchedEpisode = watchedEpisode,
                                horizontalPadding = horizontalPadding,
                                onSelectSeason = { season ->
                                    activeSeason = season
                                    onSelectSeason(season)
                                },
                                onPlayEpisode = { episodeNumber ->
                                    onPlay(activeSeason ?: 1, episodeNumber)
                                }
                            )
                        }
                    }

                    DetailsTab.Extra -> {
                        item(key = "panel-extra") {
                            ExtrasPanel(
                                videos = extraVideos,
                                horizontalPadding = horizontalPadding,
                                onPlayTrailer = onPlayTrailer
                            )
                        }
                    }

                    DetailsTab.About -> {
                        item(key = "panel-about") {
                            AboutPanel(
                                details = details,
                                horizontalPadding = horizontalPadding
                            )
                        }
                    }
                }

                if (details.recommendations.isNotEmpty()) {
                    item(key = "recommendations") {
                        RecommendationsRail(
                            recommendations = details.recommendations,
                            horizontalPadding = horizontalPadding,
                            viewportWidth = viewportWidth,
                            onSelectTitle = onSelectTitle
                        )
                    }
                }
            }
        }
    }

    /** Renders the cinematic backdrop, floating back control, poster, title, metadata, synopsis, and action buttons. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun HeroSection(
        details: CatalogDetails,
        extraVideos: List<MediaVideo>,
        activeSeason: Int?,
        watchedSeason: Int?,
        watchedEpisode: Int?,
        playlistEnabled: Boolean,
        horizontalPadding: Dp,
        viewportWidth: Dp,
        playFocus: FocusRequester,
        onBack: () -> Unit,
        onPlay: (Int?, Int?) -> Unit,
        onPlayTrailer: (String) -> Unit,
        onAddToPlaylist: () -> Unit,
        onGenreClick: (MediaGenre) -> Unit
    ) {
        val backdropUrl = remember(details.title.image, details.backdrop) {
            details.title.image.ifBlank { imageUrl(details.backdrop, if (mobile) "w780" else "w1280") }
        }
        val posterUrl = remember(details.poster) {
            imageUrl(details.poster, if (mobile) "w342" else "w500")
        }
        val cleanOverview = remember(details.description) { details.description.trim() }
        var overviewExpanded by remember(details.title.id, details.title.type) { mutableStateOf(false) }
        val isExpandable = cleanOverview.length > 110

        val primaryVideo = remember(extraVideos) {
            extraVideos.firstOrNull { it.type.equals("Trailer", true) }
                ?: extraVideos.firstOrNull {
                    it.type.equals("Teaser", true) || it.type.equals("Clip", true)
                }
        }
        val trailerKey = primaryVideo?.key ?: details.trailer?.takeIf { it.isNotBlank() }

        Box(Modifier.fillMaxWidth()) {
            // Cinematic backdrop artwork with mobile or desktop/TV scrims.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(if (mobile) 300.dp else if (tv) 480.dp else 420.dp)
            ) {
                if (backdropUrl.isNotBlank()) {
                    AsyncImage(
                        model = backdropUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        alignment = BiasAlignment(0f, -0.35f),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(Color(0xff1c1c1c), background))
                        )
                    )
                }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to background.copy(alpha = if (mobile) 0.22f else 0.15f),
                            0.62f to background.copy(alpha = if (mobile) 0.78f else 0.68f),
                            1f to background
                        )
                    )
                )
                if (!mobile) {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.horizontalGradient(
                                0.08f to background,
                                0.32f to background.copy(alpha = 0.84f),
                                0.56f to background.copy(alpha = 0.42f),
                                0.88f to Color.Transparent
                            )
                        )
                    )
                }
            }

            // Floating circular Back button at top-start.
            BackCircleButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = horizontalPadding, top = if (mobile) 12.dp else 20.dp)
            )

            // Foreground hero content column (Mobile portrait centered stack vs Desktop/TV split row).
            if (mobile) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPadding)
                        .padding(top = if (posterUrl.isNotBlank()) 24.dp else 64.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (posterUrl.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xff181818),
                            shadowElevation = 12.dp,
                            modifier = Modifier.width(148.dp).aspectRatio(2f / 3f)
                        ) {
                            AsyncImage(
                                model = posterUrl,
                                contentDescription = details.title.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }

                    Text(
                        text = details.title.title.ifBlank { label("details.unknownTitle", "Unknown Title") },
                        color = Color.White,
                        fontSize = 26.sp,
                        lineHeight = 29.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (details.genres.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            details.genres.forEach { genre ->
                                GenreChip(genre = genre, onClick = { onGenreClick(genre) })
                            }
                        }
                    }

                    MetaStrip(details = details, centered = true)

                    ActionButtonsRow(
                        details = details,
                        hasResume = watchedSeason != null && watchedEpisode != null,
                        watchedSeason = watchedSeason,
                        watchedEpisode = watchedEpisode,
                        activeSeason = activeSeason,
                        trailerKey = trailerKey,
                        trailerName = primaryVideo?.name.orEmpty(),
                        playlistEnabled = playlistEnabled,
                        playFocus = playFocus,
                        onPlay = onPlay,
                        onPlayTrailer = onPlayTrailer,
                        onAddToPlaylist = onAddToPlaylist
                    )

                    if (cleanOverview.isNotEmpty()) {
                        Text(
                            text = cleanOverview,
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            textAlign = TextAlign.Center,
                            maxLines = if (overviewExpanded || !isExpandable) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 460.dp)
                        )
                        if (isExpandable) {
                            OverviewToggleButton(
                                expanded = overviewExpanded,
                                onToggle = { overviewExpanded = !overviewExpanded }
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPadding)
                        .padding(top = 76.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(36.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val titleFontSize = if (tv) (viewportWidth.value * 0.033f).coerceIn(32f, 52f).sp else 36.sp
                        Text(
                            text = details.title.title.ifBlank { label("details.unknownTitle", "Unknown Title") },
                            color = Color.White,
                            fontSize = titleFontSize,
                            lineHeight = titleFontSize * 1.06f,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (details.genres.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                details.genres.forEach { genre ->
                                    GenreChip(genre = genre, onClick = { onGenreClick(genre) })
                                }
                            }
                        }

                        MetaStrip(details = details, centered = false)

                        if (cleanOverview.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = cleanOverview,
                                    color = Color.White.copy(alpha = 0.86f),
                                    fontSize = if (tv) 18.sp else 15.sp,
                                    lineHeight = if (tv) 27.sp else 23.sp,
                                    maxLines = if (overviewExpanded || !isExpandable) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 640.dp)
                                )
                                if (isExpandable) {
                                    OverviewToggleButton(
                                        expanded = overviewExpanded,
                                        onToggle = { overviewExpanded = !overviewExpanded }
                                    )
                                }
                            }
                        }

                        ActionButtonsRow(
                            details = details,
                            hasResume = watchedSeason != null && watchedEpisode != null,
                            watchedSeason = watchedSeason,
                            watchedEpisode = watchedEpisode,
                            activeSeason = activeSeason,
                            trailerKey = trailerKey,
                            trailerName = primaryVideo?.name.orEmpty(),
                            playlistEnabled = playlistEnabled,
                            playFocus = playFocus,
                            onPlay = onPlay,
                            onPlayTrailer = onPlayTrailer,
                            onAddToPlaylist = onAddToPlaylist
                        )
                    }

                    if (posterUrl.isNotBlank()) {
                        val posterWidth = if (tv) (viewportWidth * 0.21f).coerceIn(200.dp, 300.dp) else 220.dp
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xff1a1a1a),
                            border = BorderStroke(2.dp, Color.White.copy(alpha = 0.16f)),
                            shadowElevation = 16.dp,
                            modifier = Modifier.width(posterWidth).aspectRatio(2f / 3f)
                        ) {
                            AsyncImage(
                                model = posterUrl,
                                contentDescription = details.title.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }
                }
            }
        }
    }

    /** Renders the floating circular Back button matching `.details-back-btn`. */
    @Composable
    private fun BackCircleButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
        var focused by remember { mutableStateOf(false) }
        val backLabel = label("details.back", "Back")
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = Color(0xff121212).copy(alpha = 0.88f),
            border = if (focused && !mobile) focusBorder else BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
            modifier = modifier
                .size(44.dp)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = backLabel }
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }

    /** Renders a focusable genre chip button invoking [onClick] to search by genre. */
    @Composable
    private fun GenreChip(genre: MediaGenre, onClick: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        if (mobile) {
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(999.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .onFocusChanged { focused = it.isFocused }
            ) {
                Box(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = genre.name,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else {
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(999.dp),
                color = when {
                    focused -> Color.White.copy(alpha = 0.18f)
                    hovered -> Color.White.copy(alpha = 0.14f)
                    else -> Color.White.copy(alpha = 0.08f)
                },
                border = if (focused) focusBorder else BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                interactionSource = interaction,
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .hoverable(interaction)
                    .onFocusChanged { focused = it.isFocused }
            ) {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = genre.name,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    /** Renders the year pill, star vote score, and content rating badge (`R` / `TV-MA` highlighted). */
    @Composable
    private fun MetaStrip(details: CatalogDetails, centered: Boolean) {
        val yearText = remember(details.year, details.metadata) {
            details.year.ifBlank {
                details.metadata.substringBefore(" • ").trim().takeIf { it.length == 4 && it.all(Char::isDigit) }.orEmpty()
            }
        }
        val ratingText = remember(details.rating, details.metadata) {
            details.rating.ifBlank {
                if (" • " in details.metadata) details.metadata.substringAfter(" • ").removePrefix("★ ").trim() else ""
            }
        }
        val certText = details.certification.trim()
        val isAdultCert = certText in setOf("R", "TV-MA", "NC-17")
        if (yearText.isBlank() && ratingText.isBlank() && certText.isBlank()) return

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (mobile) 8.dp else 10.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start)
        ) {
            if (mobile) {
                val items = buildList {
                    if (yearText.isNotBlank()) add(yearText to Color.White.copy(alpha = 0.74f))
                    if (ratingText.isNotBlank()) add("★ $ratingText" to Color(0xffffcc00))
                    if (certText.isNotBlank()) add(certText to if (isAdultCert) Color(0xffff9986) else Color.White.copy(alpha = 0.74f))
                }
                items.forEachIndexed { idx, (text, color) ->
                    if (idx > 0) Text("·", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
                    Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                if (yearText.isNotBlank()) {
                    Surface(
                        color = accent,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = yearText,
                            color = Color(0xff090909),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                if (ratingText.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Outlined.Star, contentDescription = null, tint = Color(0xffffcc00), modifier = Modifier.size(16.dp))
                        Text(ratingText, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (certText.isNotBlank()) {
                    Surface(
                        color = if (isAdultCert) Color(0xffff4500) else Color.White.copy(alpha = 0.10f),
                        border = if (isAdultCert) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = certText.uppercase(),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }

    /** Renders the clickable `...more` / `Less` toggle below truncated synopses. */
    @Composable
    private fun OverviewToggleButton(expanded: Boolean, onToggle: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val text = if (expanded) label("details.less", "Less") else label("details.more", "...more")
        Surface(
            onClick = onToggle,
            shape = RoundedCornerShape(6.dp),
            color = Color.Transparent,
            border = if (focused && !mobile) focusBorder else null,
            modifier = Modifier
                .heightIn(min = 32.dp)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = text,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    /** Renders primary Play/Resume, Watch Trailer, and Add to Playlist controls for mobile and desktop/TV. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun ActionButtonsRow(
        details: CatalogDetails,
        hasResume: Boolean,
        watchedSeason: Int?,
        watchedEpisode: Int?,
        activeSeason: Int?,
        trailerKey: String?,
        trailerName: String,
        playlistEnabled: Boolean,
        playFocus: FocusRequester,
        onPlay: (Int?, Int?) -> Unit,
        onPlayTrailer: (String) -> Unit,
        onAddToPlaylist: () -> Unit
    ) {
        val playText = if (hasResume) {
            "${label("details.resume", "Resume")} · S${watchedSeason} E${watchedEpisode}"
        } else {
            label("details.play", "Play")
        }
        val playClick = {
            when {
                hasResume -> onPlay(watchedSeason, watchedEpisode)
                details.title.type == "tv" -> onPlay(activeSeason ?: 1, 1)
                else -> onPlay(null, null)
            }
        }
        val trailerBaseLabel = label("details.watchTrailer", "Watch Trailer")
        val trailerFullLabel = if (trailerName.isNotBlank()) "$trailerBaseLabel ($trailerName)" else trailerBaseLabel
        val playlistLabel = label("details.addToPlaylist", "Add to Playlist")

        if (mobile) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = playClick,
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xff090909)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .focusRequester(playFocus)
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(playText, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (trailerKey != null) {
                        Surface(
                            onClick = { onPlayTrailer(trailerKey) },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                            modifier = Modifier.size(44.dp).semantics { contentDescription = trailerBaseLabel }
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Movie, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                        }
                    }

                    Surface(
                        onClick = onAddToPlaylist,
                        enabled = playlistEnabled,
                        shape = CircleShape,
                        color = Color.White.copy(alpha = if (playlistEnabled) 0.12f else 0.05f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                        modifier = Modifier.size(44.dp).semantics { contentDescription = playlistLabel }
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Outlined.PlaylistPlay,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = if (playlistEnabled) 1f else 0.4f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.focusGroup()
            ) {
                var playFocused by remember { mutableStateOf(false) }
                Button(
                    onClick = playClick,
                    shape = RoundedCornerShape(8.dp),
                    border = if (playFocused) focusBorder else null,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent.copy(alpha = if (playFocused) 0.42f else 0.28f).compositeOver(background),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier
                        .height(if (tv) 48.dp else 42.dp)
                        .focusRequester(playFocus)
                        .onFocusChanged { playFocused = it.isFocused }
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(playText, fontWeight = FontWeight.ExtraBold, fontSize = if (tv) 16.sp else 15.sp)
                }

                if (trailerKey != null) {
                    var trailerFocused by remember { mutableStateOf(false) }
                    OutlinedButton(
                        onClick = { onPlayTrailer(trailerKey) },
                        shape = RoundedCornerShape(8.dp),
                        border = if (trailerFocused) focusBorder else BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.White.copy(alpha = if (trailerFocused) 0.16f else 0.08f),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        modifier = Modifier
                            .height(if (tv) 48.dp else 42.dp)
                            .onFocusChanged { trailerFocused = it.isFocused }
                    ) {
                        Icon(Icons.Outlined.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(trailerFullLabel, fontWeight = FontWeight.Bold, fontSize = if (tv) 15.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                var playlistFocused by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = onAddToPlaylist,
                    enabled = playlistEnabled,
                    shape = RoundedCornerShape(8.dp),
                    border = if (playlistFocused) focusBorder else BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color.White.copy(alpha = if (playlistFocused) 0.16f else 0.08f),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    modifier = Modifier
                        .height(if (tv) 48.dp else 42.dp)
                        .onFocusChanged { playlistFocused = it.isFocused }
                ) {
                    Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(playlistLabel, fontWeight = FontWeight.Bold, fontSize = if (tv) 15.sp else 14.sp)
                }
            }
        }
    }

    /** Renders the horizontal Seasons / Extra / About tab strip with viewport-specific active indicators. */
    @Composable
    private fun TabStrip(
        tabs: List<DetailsTab>,
        activeTab: DetailsTab,
        horizontalPadding: Dp,
        onSelectTab: (DetailsTab) -> Unit
    ) {
        val tabLabel: (DetailsTab) -> String = { tab ->
            when (tab) {
                DetailsTab.Seasons -> label("details.seasons", "Seasons")
                DetailsTab.Extra -> label("details.extra", "Extra")
                DetailsTab.About -> label("details.about", "About")
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 12.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (mobile) 22.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().focusGroup()
            ) {
                tabs.forEach { tab ->
                    val isSelected = tab == activeTab
                    val text = tabLabel(tab)
                    var focused by remember { mutableStateOf(false) }
                    if (mobile) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .clickable(role = Role.Tab) { onSelectTab(tab) }
                                .semantics { selected = isSelected }
                                .padding(horizontal = 4.dp)
                        ) {
                            Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = text,
                                    color = if (isSelected) Color.White else Color.White.copy(alpha = 0.6f),
                                    fontSize = 15.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                                )
                            }
                            Box(
                                Modifier
                                    .width(40.dp)
                                    .height(2.dp)
                                    .background(if (isSelected) Color.White else Color.Transparent)
                            )
                        }
                    } else {
                        Surface(
                            onClick = { onSelectTab(tab) },
                            shape = RoundedCornerShape(8.dp),
                            color = when {
                                isSelected -> accent.copy(alpha = 0.28f).compositeOver(background)
                                focused -> Color.White.copy(alpha = 0.14f)
                                else -> Color.White.copy(alpha = 0.06f)
                            },
                            border = if (focused) focusBorder else BorderStroke(1.dp, if (isSelected) accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.14f)),
                            modifier = Modifier
                                .height(40.dp)
                                .onFocusChanged { focused = it.isFocused }
                                .semantics {
                                    role = Role.Tab
                                    selected = isSelected
                                }
                        ) {
                            Box(Modifier.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = text,
                                    color = Color.White,
                                    fontSize = if (tv) 15.sp else 14.sp,
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(
                color = Color.White.copy(alpha = if (mobile) 0.12f else 0.10f),
                thickness = if (mobile) 1.dp else 1.5.dp,
                modifier = Modifier.padding(top = if (mobile) 0.dp else 10.dp)
            )
        }
    }

    /** Renders the Seasons selector (mobile pill dropdown or desktop/TV sidebar) alongside episode cards. */
    @Composable
    private fun SeasonsPanel(
        seasons: List<Int>,
        activeSeason: Int?,
        episodes: List<CatalogEpisode>,
        episodesLoading: Boolean,
        watchedSeason: Int?,
        watchedEpisode: Int?,
        horizontalPadding: Dp,
        onSelectSeason: (Int) -> Unit,
        onPlayEpisode: (Int) -> Unit
    ) {
        val seasonName: (Int) -> String = { number -> "${label("details.season", "Season")} $number" }
        val episodeRows: @Composable () -> Unit = {
            when {
                episodesLoading -> {
                    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = accent)
                    }
                }

                episodes.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                        Text(label("details.noEpisodes", "No episodes available."), color = Color(0xffa3a3a3), fontSize = 14.sp)
                    }
                }

                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(if (mobile) 0.dp else 12.dp)) {
                        episodes.forEach { episode ->
                            val isWatched = watchedSeason != null && watchedEpisode != null &&
                                activeSeason == watchedSeason && episode.number == watchedEpisode
                            EpisodeCard(
                                episode = episode,
                                watched = isWatched,
                                onClick = { onPlayEpisode(episode.number) }
                            )
                        }
                    }
                }
            }
        }

        if (mobile) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    Surface(
                        onClick = { menuOpen = true },
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = activeSeason?.let(seasonName) ?: label("details.seasons", "Seasons"),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(18.dp))
                        }
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false }
                    ) {
                        seasons.forEach { seasonNumber ->
                            DropdownMenuItem(
                                text = { Text(seasonName(seasonNumber)) },
                                onClick = {
                                    menuOpen = false
                                    onSelectSeason(seasonNumber)
                                }
                            )
                        }
                    }
                }
                episodeRows()
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.Top
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = 0.03f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                    modifier = Modifier.width(if (tv) 250.dp else 220.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp).focusGroup(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        seasons.forEach { seasonNumber ->
                            val selectedSeason = seasonNumber == activeSeason
                            var focused by remember { mutableStateOf(false) }
                            Surface(
                                onClick = { onSelectSeason(seasonNumber) },
                                shape = RoundedCornerShape(8.dp),
                                color = when {
                                    selectedSeason -> accent.copy(alpha = 0.28f).compositeOver(background)
                                    focused -> Color.White.copy(alpha = 0.14f)
                                    else -> Color.White.copy(alpha = 0.06f)
                                },
                                border = if (focused) focusBorder else BorderStroke(
                                    1.dp,
                                    if (selectedSeason) accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 42.dp)
                                    .onFocusChanged { focused = it.isFocused }
                            ) {
                                Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                                    Text(
                                        text = seasonName(seasonNumber),
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = if (selectedSeason) FontWeight.ExtraBold else FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    episodeRows()
                }
            }
        }
    }

    /** Renders a single focusable episode row card with 16:9 still, runtime, and watched highlight. */
    @Composable
    private fun EpisodeCard(episode: CatalogEpisode, watched: Boolean, onClick: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val duration = remember(episode.runtimeMinutes) { formatEpisodeRuntime(episode.runtimeMinutes) }
        val epTitle = "${episode.number}. ${episode.title.ifBlank { label("details.untitled", "Untitled") }}"
        if (mobile) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onClick)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EpisodeThumb(episode.image, Modifier.width(136.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(epTitle, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (duration.isNotBlank()) {
                            Text(duration, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (episode.description.isNotBlank()) {
                            Text(episode.description, color = Color.White.copy(alpha = 0.68f), fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                HorizontalDivider(
                    color = if (watched) accent else Color.White.copy(alpha = 0.10f),
                    thickness = if (watched) 2.dp else 1.dp
                )
            }
        } else {
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(10.dp),
                color = if (focused) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.04f),
                border = when {
                    focused -> focusBorder
                    watched -> BorderStroke(1.5.dp, accent)
                    else -> BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EpisodeThumb(episode.image, Modifier.width(if (tv) 200.dp else 176.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(epTitle, color = Color.White, fontSize = if (tv) 17.sp else 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (duration.isNotBlank()) {
                            Text(duration, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (episode.description.isNotBlank()) {
                            Text(episode.description, color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    /** Renders a 16:9 episode still thumbnail with a neutral dark play placeholder if missing. */
    @Composable
    private fun EpisodeThumb(image: String, modifier: Modifier) {
        Box(
            modifier = modifier
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xff1c1c1c)),
            contentAlignment = Alignment.Center
        ) {
            if (image.isNotBlank()) {
                AsyncImage(model = image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White.copy(alpha = 0.35f), modifier = Modifier.size(28.dp))
            }
        }
    }

    /** Renders YouTube trailer, teaser, and clip cards or an empty state message when none exist. */
    @Composable
    private fun ExtrasPanel(
        videos: List<MediaVideo>,
        horizontalPadding: Dp,
        onPlayTrailer: (String) -> Unit
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (mobile) 0.dp else 12.dp)
        ) {
            if (videos.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = label("details.noExtras", "No extras or trailers available."),
                        color = Color(0xffa3a3a3),
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                videos.forEach { video ->
                    ExtraVideoCard(video = video, onClick = { onPlayTrailer(video.key) })
                }
            }
        }
    }

    /** Renders one focusable YouTube extra video card with 16:9 thumbnail and centered play overlay. */
    @Composable
    private fun ExtraVideoCard(video: MediaVideo, onClick: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val thumbUrl = "https://img.youtube.com/vi/${video.key}/mqdefault.jpg"
        val thumbBox: @Composable (Modifier) -> Unit = { mod ->
            Box(
                modifier = mod
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xff1c1c1c)),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(model = thumbUrl, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.65f),
                    border = BorderStroke(2.dp, Color.White.copy(alpha = 0.85f)),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        if (mobile) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onClick)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    thumbBox(Modifier.width(136.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (video.type.isNotBlank()) {
                            Text(video.type.uppercase(), color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            text = video.name.ifBlank { label("details.untitled", "Untitled") },
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.10f), thickness = 1.dp)
            }
        } else {
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(10.dp),
                color = if (focused) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.04f),
                border = if (focused) focusBorder else BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    thumbBox(Modifier.width(if (tv) 200.dp else 176.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (video.type.isNotBlank()) {
                            Text(video.type.uppercase(), color = accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Text(
                            text = video.name.ifBlank { label("details.untitled", "Untitled") },
                            color = Color.White,
                            fontSize = if (tv) 17.sp else 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    /** Renders the About panel with full synopsis and responsive Cast & Crew portrait cards. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun AboutPanel(details: CatalogDetails, horizontalPadding: Dp) {
        val castList = remember(details.castMembers, details.cast) {
            if (details.castMembers.isNotEmpty()) details.castMembers.take(12)
            else details.cast.take(12).mapIndexed { idx, name -> CastMember(idx, name, "", "") }
        }
        val synopsisBlock: @Composable (Modifier) -> Unit = { mod ->
            Column(mod, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = label("details.synopsis", "Synopsis"),
                    color = Color.White,
                    fontSize = if (tv) 20.sp else 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = details.description.ifBlank { label("details.noDescription", "No description available.") },
                    color = Color.White.copy(alpha = 0.84f),
                    fontSize = if (tv) 16.sp else 14.sp,
                    lineHeight = if (tv) 24.sp else 21.sp
                )
            }
        }
        val castBlock: @Composable (Modifier) -> Unit = { mod ->
            Column(mod, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = label("details.castAndCrew", "Cast & Crew"),
                    color = Color.White,
                    fontSize = if (tv) 20.sp else 18.sp,
                    fontWeight = FontWeight.Bold
                )
                if (castList.isEmpty()) {
                    Text(label("details.noCast", "No cast information available."), color = Color(0xffa3a3a3), fontSize = 14.sp)
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        castList.forEach { member ->
                            CastCard(member = member)
                        }
                    }
                }
            }
        }

        if (mobile) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                synopsisBlock(Modifier.fillMaxWidth())
                castBlock(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.Top
            ) {
                synopsisBlock(Modifier.weight(1f))
                castBlock(Modifier.weight(1.3f))
            }
        }
    }

    /** Renders a compact cast member card with 2:3 portrait image, actor name, and character role. */
    @Composable
    private fun CastCard(member: CastMember) {
        var focused by remember { mutableStateOf(false) }
        val cardWidth = if (mobile) 104.dp else if (tv) 132.dp else 116.dp
        Surface(
            onClick = {},
            shape = RoundedCornerShape(8.dp),
            color = if (mobile) Color.Transparent else Color.White.copy(alpha = 0.04f),
            border = if (focused && !mobile) focusBorder else null,
            modifier = Modifier
                .width(cardWidth)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Column(
                modifier = Modifier.padding(if (mobile) 0.dp else 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xff1c1c1c)),
                    contentAlignment = Alignment.Center
                ) {
                    if (member.profileImage.isNotBlank()) {
                        AsyncImage(
                            model = member.profileImage,
                            contentDescription = member.name,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(Icons.Outlined.Person, contentDescription = null, tint = Color.White.copy(alpha = 0.35f), modifier = Modifier.size(32.dp))
                    }
                }
                Text(
                    text = member.name,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (mobile) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.fillMaxWidth()
                )
                if (member.character.isNotBlank()) {
                    Text(
                        text = member.character,
                        color = Color(0xffa3a3a3),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (mobile) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    /** Renders the horizontal You Might Also Like recommendations poster rail. */
    @Composable
    private fun RecommendationsRail(
        recommendations: List<HomeTitle>,
        horizontalPadding: Dp,
        viewportWidth: Dp,
        onSelectTitle: (HomeTitle) -> Unit
    ) {
        val posterWidth = when {
            mobile -> (viewportWidth * 0.26f).coerceIn(92.dp, 124.dp)
            tv -> (viewportWidth * 0.11f).coerceIn(112.dp, 190.dp)
            else -> 128.dp
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = label("details.recommendations", "You Might Also Like"),
                color = Color.White,
                fontSize = if (tv) 20.sp else 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = horizontalPadding)
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = horizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(if (mobile) 10.dp else 14.dp),
                modifier = Modifier.focusGroup()
            ) {
                items(recommendations, key = { "${it.type}:${it.id}" }) { item ->
                    var focused by remember { mutableStateOf(false) }
                    Surface(
                        onClick = { onSelectTitle(item) },
                        shape = RoundedCornerShape(if (mobile) 10.dp else 8.dp),
                        color = Color(0xff222222),
                        border = if (focused && !mobile) focusBorder else null,
                        modifier = Modifier
                            .width(posterWidth)
                            .aspectRatio(2f / 3f)
                            .onFocusChanged { focused = it.isFocused }
                    ) {
                        if (item.image.isNotBlank()) {
                            AsyncImage(
                                model = item.image,
                                contentDescription = item.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = item.title,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
