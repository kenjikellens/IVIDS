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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The selected discovery constraints for one search. */
data class SearchFilters(
    val types: Set<String> = setOf("movie", "tv"),
    val genres: Set<Int> = emptySet(),
    val year: String = "",
    val country: String = "",
    val certification: String = "",
    val sort: String = "popularity.desc"
) {
    /** Selects the date field appropriate for the media type. */
    fun parameters(type: String): Map<String, String> = buildMap {
        put("sort_by", if (sort == "newest") {
            if (type == "movie") "primary_release_date.desc" else "first_air_date.desc"
        } else sort)
        if (genres.isNotEmpty()) put("with_genres", genres.joinToString(","))
        if (year.isNotEmpty()) put(if (type == "movie") "primary_release_year" else "first_air_date_year", year)
        if (country.isNotEmpty()) put("with_origin_country", country)
        if (certification.isNotEmpty()) {
            put("certification_country", "US")
            put("certification", certification)
        }
    }

    /** Applies constraints supported by mixed title-search rows. */
    fun accepts(row: JsonObject): Boolean {
        val type = row["media_type"]?.jsonPrimitive?.content
        if (type !in types) return false
        val ids = (row["genre_ids"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.intOrNull }
        if (!ids.containsAll(genres)) return false
        val date = (row["release_date"] ?: row["first_air_date"])?.jsonPrimitive?.content.orEmpty()
        if (year.isNotEmpty() && !date.startsWith(year)) return false
        val origins = (row["origin_country"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
        return country.isEmpty() || country in origins
    }

    /** Counts active non-default filter constraints for the toolbar filter badge. */
    fun activeCount(): Int {
        var count = 0
        if (types.size == 1) count++
        count += genres.size
        if (year.isNotBlank()) count++
        if (country.isNotBlank()) count++
        if (certification.isNotBlank()) count++
        if (sort != "popularity.desc") count++
        return count
    }
}

/** Loads the service's current genre and country names for the active language. */
data class SearchOptions(val genres: Map<Int, String>, val countries: Map<String, String>, val ratings: List<String>)

/** Coordinates the dark modal hierarchy for search filters, genres, sort order, and country selection. */
class SearchDialog(
    private val service: CatalogService,
    private val label: (String, String) -> String,
    private val layout: HomeLayout = HomeLayout.Desktop,
    private val accent: Color = Color(0xff46d369)
) {
    private val isPhone: Boolean get() = layout == HomeLayout.Phone
    private val isTv: Boolean get() = layout == HomeLayout.Television

    private enum class SubModal { Genre, Sort, Country }

    private enum class ButtonTone { Primary, Secondary, Danger }

    /** Keeps unconfirmed edits local to the modal hierarchy until Apply is selected. */
    @Composable
    fun Content(initial: SearchFilters, apply: (SearchFilters) -> Unit, close: () -> Unit) {
        var draft by remember(initial) { mutableStateOf(initial) }
        var options by remember { mutableStateOf<SearchOptions?>(null) }
        var failed by remember { mutableStateOf(false) }
        var activeSubModal by remember { mutableStateOf<SubModal?>(null) }
        var countryQuery by remember { mutableStateOf("") }

        LaunchedEffect(Unit) {
            try { options = service.searchOptions() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
        }

        val dismissActive: () -> Unit = {
            if (activeSubModal != null) activeSubModal = null else close()
        }

        Dialog(
            onDismissRequest = dismissActive,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            (event.key == Key.Escape || event.key == Key.Back)
                        ) {
                            dismissActive()
                            true
                        } else false
                    },
                contentAlignment = Alignment.Center
            ) {
                when (activeSubModal) {
                    null -> FilterMainModal(
                        draft = draft,
                        options = options,
                        failed = failed,
                        onDraftChange = { draft = it },
                        onOpenGenres = { activeSubModal = SubModal.Genre },
                        onOpenSort = { activeSubModal = SubModal.Sort },
                        onOpenCountry = {
                            countryQuery = ""
                            activeSubModal = SubModal.Country
                        },
                        onClearAll = { draft = SearchFilters() },
                        onCancel = close,
                        onApply = { apply(draft) }
                    ).Content()

                    SubModal.Genre -> GenreSelectModal(
                        selectedGenres = draft.genres,
                        options = options,
                        failed = failed,
                        onToggleGenre = { id ->
                            draft = draft.copy(
                                genres = if (id in draft.genres) draft.genres - id else draft.genres + id
                            )
                        },
                        onDone = { activeSubModal = null }
                    ).Content()

                    SubModal.Sort -> SortSelectModal(
                        currentSort = draft.sort,
                        onCancel = { activeSubModal = null },
                        onConfirm = { chosen ->
                            draft = draft.copy(sort = chosen)
                            activeSubModal = null
                        }
                    ).Content()

                    SubModal.Country -> CountryPickerModal(
                        selectedCountry = draft.country,
                        query = countryQuery,
                        options = options,
                        failed = failed,
                        onQueryChange = { countryQuery = it },
                        onSelectCountry = { code ->
                            draft = draft.copy(country = code)
                            activeSubModal = null
                        },
                        onDismiss = { activeSubModal = null }
                    ).Content()
                }
            }
        }
    }

    /** Renders the primary Filter modal matching `search.html`'s `#filter-modal` layout. */
    private inner class FilterMainModal(
        private val draft: SearchFilters,
        private val options: SearchOptions?,
        private val failed: Boolean,
        private val onDraftChange: (SearchFilters) -> Unit,
        private val onOpenGenres: () -> Unit,
        private val onOpenSort: () -> Unit,
        private val onOpenCountry: () -> Unit,
        private val onClearAll: () -> Unit,
        private val onCancel: () -> Unit,
        private val onApply: () -> Unit
    ) {
        /** Composes the main filter controls, triggers, rating grid, and action footer. */
        @Composable
        fun Content() {
            val sortLabel = sortOptionLabel(draft.sort)
            val countryLabel = if (draft.country.isBlank()) {
                label("search.allCountries", "All Countries")
            } else {
                options?.countries?.get(draft.country) ?: draft.country
            }

            ModalCard(
                title = label("search.filters", "Filters"),
                maxWidth = if (isPhone) 540.dp else 880.dp,
                footer = {
                    if (isPhone) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ModalButton(
                                text = label("search.clearFilters", "Clear Filters"),
                                tone = ButtonTone.Danger,
                                onClick = onClearAll,
                                modifier = Modifier.weight(1.25f)
                            )
                            ModalButton(
                                text = label("search.cancel", "Cancel"),
                                tone = ButtonTone.Secondary,
                                onClick = onCancel,
                                modifier = Modifier.weight(1f)
                            )
                            ModalButton(
                                text = label("search.apply", "Apply"),
                                tone = ButtonTone.Primary,
                                enabled = draft.year.isEmpty() || draft.year.length == 4,
                                onClick = onApply,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ModalButton(
                                text = label("search.clearFilters", "Clear Filters"),
                                tone = ButtonTone.Danger,
                                onClick = onClearAll
                            )
                            ModalButton(
                                text = label("search.cancel", "Cancel"),
                                tone = ButtonTone.Secondary,
                                onClick = onCancel
                            )
                            ModalButton(
                                text = label("search.apply", "Apply"),
                                tone = ButtonTone.Primary,
                                enabled = draft.year.isEmpty() || draft.year.length == 4,
                                onClick = onApply
                            )
                        }
                    }
                }
            ) {
                if (isPhone) {
                    ContentTypeSection()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        YearSection(Modifier.weight(1f))
                        SortSection(sortLabel, Modifier.weight(1f))
                    }
                    CountrySection(countryLabel, Modifier.fillMaxWidth())
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        ContentTypeSection(Modifier.weight(1f))
                        YearSection(Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        SortSection(sortLabel, Modifier.weight(1f))
                        CountrySection(countryLabel, Modifier.weight(1f))
                    }
                }

                GenresTriggerSection()
                AgeRatingSection()
            }
        }

        /** Renders the two-column Movies / Series toggle chips ensuring one type always stays selected. */
        @Composable
        private fun ContentTypeSection(modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeading(label("search.type", "Content Type"))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for (type in listOf("movie", "tv")) {
                        val selected = type in draft.types
                        val text = if (type == "movie") label("search.movies", "Movies") else label("search.series", "Series")
                        FilterChipTile(
                            text = text,
                            selected = selected,
                            showCheckmark = true,
                            onClick = {
                                val next = if (selected) draft.types - type else draft.types + type
                                if (next.isNotEmpty()) onDraftChange(draft.copy(types = next))
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        /** Renders the 4-digit numeric Year input field. */
        @Composable
        private fun YearSection(modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeading(label("search.year", "Year"))
                DarkInputField(
                    value = draft.year,
                    placeholder = label("search.year", "Year"),
                    keyboardType = KeyboardType.Number,
                    onValueChange = { value ->
                        if (value.length <= 4 && value.all(Char::isDigit)) {
                            onDraftChange(draft.copy(year = value))
                        }
                    }
                )
            }
        }

        /** Renders the Sort By trigger opening the Sort modal. */
        @Composable
        private fun SortSection(sortLabel: String, modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeading(label("search.sortBy", "Sort By"))
                SelectTrigger(text = sortLabel, onClick = onOpenSort)
            }
        }

        /** Renders the Production Country trigger opening the Country picker modal. */
        @Composable
        private fun CountrySection(countryLabel: String, modifier: Modifier = Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeading(label("search.country", "Production Country"))
                SelectTrigger(text = countryLabel, onClick = onOpenCountry)
            }
        }

        /** Renders the Genres header with optional count badge and the Select Genres modal trigger. */
        @Composable
        private fun GenresTriggerSection() {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeading(label("search.genres", "Genres"))
                    if (draft.genres.isNotEmpty()) {
                        Surface(shape = RoundedCornerShape(999.dp), color = accent) {
                            Text(
                                text = draft.genres.size.toString(),
                                color = Color(0xff050505),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                SelectTrigger(
                    text = label("search.selectGenres", "Select Genres"),
                    onClick = onOpenGenres
                )
            }
        }

        /** Renders the Age Rating chip grid or loading/error status when options are pending. */
        @Composable
        private fun AgeRatingSection() {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeading(label("search.rating", "Age Rating"))
                when {
                    options != null -> {
                        val columns = if (isPhone) 3 else 6
                        ChipGrid(
                            items = options.ratings,
                            columns = columns,
                            gap = if (isPhone) 8.dp else 10.dp
                        ) { rating, tileModifier ->
                            val selected = draft.certification == rating
                            FilterChipTile(
                                text = rating,
                                selected = selected,
                                showCheckmark = true,
                                onClick = {
                                    onDraftChange(draft.copy(certification = if (selected) "" else rating))
                                },
                                modifier = tileModifier
                            )
                        }
                    }
                    failed -> OptionsErrorText()
                    else -> OptionsLoadingIndicator()
                }
            }
        }
    }

    /** Renders the dedicated Genre multi-select modal matching `search.html`'s `#genre-modal`. */
    private inner class GenreSelectModal(
        private val selectedGenres: Set<Int>,
        private val options: SearchOptions?,
        private val failed: Boolean,
        private val onToggleGenre: (Int) -> Unit,
        private val onDone: () -> Unit
    ) {
        /** Composes the multi-select genre chip grid and full-width Done footer button. */
        @Composable
        fun Content() {
            ModalCard(
                title = label("search.selectGenres", "Select Genres"),
                maxWidth = if (isPhone) 540.dp else 620.dp,
                footer = {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        ModalButton(
                            text = label("search.done", "Done"),
                            tone = ButtonTone.Primary,
                            onClick = onDone,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            ) {
                when {
                    options != null -> {
                        val entries = remember(options) {
                            options.genres.entries.sortedBy { it.value }
                        }
                        val columns = if (isPhone) 2 else 3
                        ChipGrid(
                            items = entries,
                            columns = columns,
                            gap = if (isPhone) 8.dp else 10.dp
                        ) { (id, name), tileModifier ->
                            FilterChipTile(
                                text = name,
                                selected = id in selectedGenres,
                                showCheckmark = true,
                                onClick = { onToggleGenre(id) },
                                modifier = tileModifier
                            )
                        }
                    }
                    failed -> OptionsErrorText()
                    else -> OptionsLoadingIndicator()
                }
            }
        }
    }

    /** Renders the Sort selector modal matching `search.html`'s `#sort-modal`. */
    private inner class SortSelectModal(
        private val currentSort: String,
        private val onCancel: () -> Unit,
        private val onConfirm: (String) -> Unit
    ) {
        /** Composes the sort option list with Cancel and Confirm footer actions. */
        @Composable
        fun Content() {
            var pendingSort by remember(currentSort) { mutableStateOf(currentSort) }
            val sortKeys = listOf("popularity.desc", "vote_average.desc", "newest", "vote_count.desc")

            ModalCard(
                title = label("search.sortBy", "Sort By"),
                maxWidth = if (isPhone) 500.dp else 480.dp,
                footer = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ModalButton(
                            text = label("search.cancel", "Cancel"),
                            tone = ButtonTone.Secondary,
                            onClick = onCancel,
                            modifier = Modifier.weight(1f)
                        )
                        ModalButton(
                            text = label("search.confirm", "Confirm"),
                            tone = ButtonTone.Primary,
                            onClick = { onConfirm(pendingSort) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(if (isPhone) 0.dp else 10.dp)
                ) {
                    sortKeys.forEachIndexed { index, key ->
                        OptionRowChip(
                            text = sortOptionLabel(key),
                            selected = pendingSort == key,
                            showTopDivider = isPhone && index == 0,
                            onClick = { pendingSort = key }
                        )
                    }
                }
            }
        }
    }

    /** Renders the searchable Production Country modal matching `search.html`'s `#country-modal`. */
    private inner class CountryPickerModal(
        private val selectedCountry: String,
        private val query: String,
        private val options: SearchOptions?,
        private val failed: Boolean,
        private val onQueryChange: (String) -> Unit,
        private val onSelectCountry: (String) -> Unit,
        private val onDismiss: () -> Unit
    ) {
        /** Composes the Back header, live country search input, filtered country chip grid, and Cancel button. */
        @Composable
        fun Content() {
            ModalCard(
                title = label("search.country", "Production Country"),
                maxWidth = if (isPhone) 540.dp else 880.dp,
                onBack = onDismiss,
                topContent = {
                    DarkInputField(
                        value = query,
                        placeholder = label("search.searchCountries", "Search countries..."),
                        leadingSearchIcon = true,
                        onValueChange = onQueryChange
                    )
                },
                footer = {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        ModalButton(
                            text = label("search.cancel", "Cancel"),
                            tone = ButtonTone.Secondary,
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            ) {
                when {
                    options != null -> {
                        val allCountriesLabel = label("search.allCountries", "All Countries")
                        val filtered = remember(options, query, allCountriesLabel) {
                            buildList {
                                if (query.isBlank() || allCountriesLabel.contains(query, ignoreCase = true)) {
                                    add("" to allCountriesLabel)
                                }
                                options.countries.entries
                                    .sortedBy { it.value }
                                    .filter { (code, name) ->
                                        query.isBlank() ||
                                            name.contains(query, ignoreCase = true) ||
                                            code.contains(query, ignoreCase = true)
                                    }
                                    .forEach { add(it.key to it.value) }
                            }
                        }
                        val columns = if (isPhone) 2 else 3
                        ChipGrid(
                            items = filtered,
                            columns = columns,
                            gap = if (isPhone) 8.dp else 10.dp
                        ) { (code, name), tileModifier ->
                            FilterChipTile(
                                text = name,
                                selected = selectedCountry == code,
                                showCheckmark = false,
                                onClick = { onSelectCountry(code) },
                                modifier = tileModifier
                            )
                        }
                    }
                    failed -> OptionsErrorText()
                    else -> OptionsLoadingIndicator()
                }
            }
        }
    }

    /** Renders the shared `#161616` modal surface with `White 0.14` border, optional back header, scroll body, and footer. */
    @Composable
    private fun ModalCard(
        title: String,
        maxWidth: Dp,
        onBack: (() -> Unit)? = null,
        topContent: (@Composable () -> Unit)? = null,
        footer: @Composable () -> Unit,
        body: @Composable ColumnScope.() -> Unit
    ) {
        Surface(
            shape = RoundedCornerShape(if (isPhone) 18.dp else 16.dp),
            color = Color(0xff161616),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier
                .padding(horizontal = if (isPhone) 12.dp else 28.dp, vertical = if (isPhone) 16.dp else 24.dp)
                .widthIn(max = maxWidth)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isPhone) 16.dp else 26.dp, vertical = if (isPhone) 18.dp else 22.dp),
                verticalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 16.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (onBack != null) {
                        ModalBackButton(
                            onClick = onBack,
                            modifier = Modifier.align(Alignment.CenterStart)
                        )
                    }
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = if (isTv) 24.sp else if (isPhone) 20.sp else 22.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (onBack != null) 46.dp else 12.dp)
                            .align(Alignment.Center)
                    )
                }

                if (topContent != null) {
                    topContent()
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = if (isPhone) 460.dp else 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    content = body
                )

                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                footer()
            }
        }
    }

    /** Renders the circular ghost back button for nested search sub-modals. */
    @Composable
    private fun ModalBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
        val backDesc = label("details.back", "Back")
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
            label = "ModalBackBg"
        )
        val borderColor = if (focused && !isPhone) Color.White else Color.Transparent

        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = bgColor,
            border = BorderStroke(2.dp, borderColor),
            interactionSource = hoverInteraction,
            modifier = modifier
                .size(38.dp)
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
                .semantics {
                    role = Role.Button
                    contentDescription = backDesc
                }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, backDesc, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }

    /** Renders an uppercase muted section heading matching `.modal--filter .form-group h3`. */
    @Composable
    private fun SectionHeading(text: String) {
        Text(
            text = text.uppercase(),
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp
        )
    }

    /** Renders a dark select trigger button with trailing chevron opening a nested modal. */
    @Composable
    private fun SelectTrigger(text: String, onClick: () -> Unit) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = if ((focused || hovered) && !isPhone) Color.White.copy(alpha = 0.12f)
            else Color.White.copy(alpha = 0.07f),
            animationSpec = tween(150),
            label = "SelectTriggerBg"
        )
        val borderColor by animateColorAsState(
            targetValue = when {
                focused && !isPhone -> Color.White
                hovered && !isPhone -> Color.White.copy(alpha = 0.20f)
                else -> Color.White.copy(alpha = 0.12f)
            },
            animationSpec = tween(150),
            label = "SelectTriggerBorder"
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
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = text,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    /** Renders a dark rounded input field for Year or Country search filtering. */
    @Composable
    private fun DarkInputField(
        value: String,
        placeholder: String,
        onValueChange: (String) -> Unit,
        leadingSearchIcon: Boolean = false,
        keyboardType: KeyboardType = KeyboardType.Text
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                focused -> Color.White.copy(alpha = 0.08f)
                hovered && !isPhone -> Color.White.copy(alpha = 0.12f)
                else -> Color.White.copy(alpha = 0.07f)
            },
            animationSpec = tween(150),
            label = "FilterInputBg"
        )
        val borderColor by animateColorAsState(
            targetValue = when {
                focused -> Color.White
                hovered && !isPhone -> Color.White.copy(alpha = 0.20f)
                else -> Color.White.copy(alpha = 0.12f)
            },
            animationSpec = tween(150),
            label = "FilterInputBorder"
        )

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = containerColor,
            border = BorderStroke(2.dp, borderColor),
            interactionSource = hoverInteraction,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .hoverable(hoverInteraction)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (leadingSearchIcon) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = Color(0xffa3a3a3),
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        cursorBrush = SolidColor(accent),
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused }
                            .semantics { contentDescription = placeholder }
                    )
                }
            }
        }
    }

    /** Renders a selectable chip tile with primary accent highlight, optional checkmark, and white D-pad focus border. */
    @Composable
    private fun FilterChipTile(
        text: String,
        selected: Boolean,
        showCheckmark: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                selected -> accent
                focused && !isPhone -> Color.White.copy(alpha = 0.16f)
                hovered && !isPhone -> Color.White.copy(alpha = 0.13f)
                else -> Color.White.copy(alpha = 0.06f)
            },
            animationSpec = tween(150),
            label = "FilterChipBg"
        )
        val borderColor by animateColorAsState(
            targetValue = when {
                focused && !isPhone -> Color.White
                selected -> Color.Transparent
                hovered && !isPhone -> Color.White.copy(alpha = 0.32f)
                else -> Color.White.copy(alpha = 0.08f)
            },
            animationSpec = tween(150),
            label = "FilterChipBorder"
        )
        val contentColor = if (selected) Color(0xff050505) else Color.White

        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            color = containerColor,
            border = BorderStroke(2.dp, borderColor),
            interactionSource = hoverInteraction,
            modifier = modifier
                .heightIn(min = 44.dp)
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selected && showCheckmark) {
                    Icon(Icons.Filled.Check, null, tint = contentColor, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = text,
                    color = contentColor,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    /** Renders a full-width sort option row matching `.chip--option` on Desktop/TV and divider rows on Phone. */
    @Composable
    private fun OptionRowChip(
        text: String,
        selected: Boolean,
        showTopDivider: Boolean,
        onClick: () -> Unit
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                isPhone -> Color.Transparent
                selected -> accent
                focused -> Color.White.copy(alpha = 0.16f)
                hovered -> Color.White.copy(alpha = 0.13f)
                else -> Color.White.copy(alpha = 0.06f)
            },
            animationSpec = tween(150),
            label = "SortOptionBg"
        )
        val borderColor by animateColorAsState(
            targetValue = when {
                isPhone -> Color.Transparent
                focused -> Color.White
                selected -> Color.Transparent
                hovered -> Color.White.copy(alpha = 0.32f)
                else -> Color.White.copy(alpha = 0.08f)
            },
            animationSpec = tween(150),
            label = "SortOptionBorder"
        )
        val textColor = when {
            isPhone && selected -> accent
            selected -> Color(0xff050505)
            else -> Color.White
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            if (showTopDivider) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.09f))
            }
            Surface(
                onClick = onClick,
                shape = if (isPhone) RoundedCornerShape(0.dp) else RoundedCornerShape(10.dp),
                color = containerColor,
                border = if (isPhone) null else BorderStroke(2.dp, borderColor),
                interactionSource = hoverInteraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (isPhone) 52.dp else 48.dp)
                    .hoverable(hoverInteraction)
                    .onFocusChanged { focused = it.isFocused }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = text,
                        color = textColor,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isPhone) accent else Color(0xff050505))
                        )
                    }
                }
            }
            if (isPhone) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.09f))
            }
        }
    }

    /** Renders a modal footer action button with Primary, Secondary, or Danger skin and focus outline. */
    @Composable
    private fun ModalButton(
        text: String,
        tone: ButtonTone,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }

        val containerColor by animateColorAsState(
            targetValue = when {
                !enabled -> Color.White.copy(alpha = 0.06f)
                tone == ButtonTone.Primary && isPhone -> Color.White
                tone == ButtonTone.Primary -> accent.copy(alpha = if (focused || hovered) 0.38f else 0.24f)
                tone == ButtonTone.Danger -> Color(0xffd62828).copy(alpha = if (focused || hovered) 1f else 0.88f)
                focused -> Color.White.copy(alpha = 0.20f)
                hovered -> Color.White.copy(alpha = 0.16f)
                else -> Color.White.copy(alpha = 0.09f)
            },
            animationSpec = tween(150),
            label = "ModalButtonBg"
        )
        val borderColor by animateColorAsState(
            targetValue = if (focused && !isPhone) Color.White else Color.Transparent,
            animationSpec = tween(150),
            label = "ModalButtonBorder"
        )
        val textColor = when {
            !enabled -> Color(0xffa3a3a3)
            tone == ButtonTone.Primary && isPhone -> Color(0xff090909)
            else -> Color.White
        }

        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            color = containerColor,
            border = BorderStroke(2.dp, borderColor),
            interactionSource = hoverInteraction,
            modifier = modifier
                .heightIn(min = 44.dp)
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(
                modifier = Modifier.padding(horizontal = if (isPhone) 8.dp else 18.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = text,
                    color = textColor,
                    fontSize = if (isPhone) 14.sp else 15.sp,
                    fontWeight = if (tone == ButtonTone.Primary) FontWeight.ExtraBold else FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    /** Lays out [items] in fixed [columns] rows with equal column weights matching CSS Grid chip grids. */
    @Composable
    private fun <T> ChipGrid(
        items: List<T>,
        columns: Int,
        gap: Dp,
        itemContent: @Composable (T, Modifier) -> Unit
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            items.chunked(columns).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    rowItems.forEach { entry ->
                        itemContent(entry, Modifier.weight(1f))
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }

    /** Renders a centered loading spinner while filter options load from [CatalogService]. */
    @Composable
    private fun OptionsLoadingIndicator() {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = accent, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
        }
    }

    /** Renders a muted error banner when filter options fail to load. */
    @Composable
    private fun OptionsErrorText() {
        Text(
            text = label("error.message", "Could not load filters"),
            color = Color(0xffa3a3a3),
            fontSize = 14.sp,
            modifier = Modifier.padding(vertical = 8.dp)
        )
    }

    /** Maps a persisted sort key to its localized display label. */
    private fun sortOptionLabel(sortKey: String): String = when (sortKey) {
        "vote_average.desc" -> label("search.topRated", "Top Rated")
        "newest" -> label("search.newest", "Newest")
        "vote_count.desc" -> label("search.mostVoted", "Most Voted")
        else -> label("search.popularity", "Popularity")
    }
}
