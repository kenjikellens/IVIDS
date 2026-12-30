package com.kenjigames.ivids.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kenjigames.ivids.data.I18nCatalog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.skia.EncodedImageFormat

/** Verifies SearchToolbarView, SearchDialog modal hierarchy, CatalogSearchResults, and generates UI proofs. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class SearchUiTest {
    private val enJson: String by lazy {
        listOf(
            File("app/src/main/assets/main/gui/lang/en.json"),
            File("../app/src/main/assets/main/gui/lang/en.json")
        ).firstOrNull { it.isFile }?.readText().orEmpty()
    }

    private val i18n: I18nCatalog by lazy { I18nCatalog(enJson) }

    private val proofDir: File by lazy {
        val base = if (File("composeApp").isDirectory) File("composeApp/build/reports/ui-proof")
        else File("build/reports/ui-proof")
        base.apply { mkdirs() }
    }

    /** Translates UI keys through [i18n] with English fallbacks. */
    private fun label(key: String, fallback: String): String = i18n.text(key, fallback)

    /** Verifies recent search chip selection, Clear Recents, inline Clear (`×`), and active filter badge counts. */
    @Test
    fun toolbarRecentChipsClearAndBadgeCountWork() = runComposeUiTest {
        var query by mutableStateOf("Matrix")
        var selectedRecent = ""
        var clearedRecents = 0
        var searchSubmitted = 0
        var filtersOpened = 0
        val activeFilters = SearchFilters(
            types = setOf("movie"),
            genres = setOf(28, 878),
            year = "1999",
            sort = "vote_average.desc"
        )
        assertEquals(5, activeFilters.activeCount())

        val toolbar = SearchToolbarView(HomeLayout.Desktop, Color(0xff46d369), ::label)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                toolbar.Content(
                    query = query,
                    activeFilterCount = activeFilters.activeCount(),
                    recentSearches = listOf("Inception", "Interstellar"),
                    onQueryChange = { query = it },
                    onSearch = { searchSubmitted++ },
                    onOpenFilters = { filtersOpened++ },
                    onSelectRecent = {
                        selectedRecent = it
                        query = it
                    },
                    onClearRecents = { clearedRecents++ }
                )
            }
        }

        onNodeWithText("5").assertIsDisplayed()
        onNodeWithText("×").assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals("", query)
        onNodeWithText("×").assertDoesNotExist()

        onNodeWithText("Inception").performClick()
        waitForIdle()
        assertEquals("Inception", selectedRecent)
        assertEquals("Inception", query)

        onNodeWithText(label("search.clearRecents", "Clear")).performClick()
        waitForIdle()
        assertEquals(1, clearedRecents)

        onNodeWithText(label("search.button", "Search")).performClick()
        onNodeWithText(label("search.filters", "Filters")).performClick()
        waitForIdle()
        assertEquals(1, searchSubmitted)
        assertEquals(1, filtersOpened)
    }

    /** Verifies Genre, Sort, and searchable Country sub-modals, Escape back navigation, and Apply output. */
    @Test
    fun filterModalHierarchySubModalsAndApplyWork() = runComposeUiTest {
        val service = CatalogService(FakeSearchOptionsSource(), "", false, "", "#46d369")
        var applied: SearchFilters? = null
        var closed = 0
        val dialog = SearchDialog(service, ::label, HomeLayout.Desktop, Color(0xff46d369))

        try {
            setContent {
                MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                    dialog.Content(
                        initial = SearchFilters(),
                        apply = { applied = it },
                        close = { closed++ }
                    )
                }
            }

            waitForIdle()
            onNodeWithText(label("search.filters", "Filters")).assertIsDisplayed()

            // Open Genre modal, select two genres, click Done, verify count badge "2" appears.
            onNodeWithText(label("search.selectGenres", "Select Genres")).performClick()
            waitForIdle()
            onNodeWithText("Action").performClick()
            onNodeWithText("Sci-Fi").performClick()
            onNodeWithText(label("search.done", "Done")).performClick()
            waitForIdle()
            onNodeWithText("2").assertIsDisplayed()

            // Open Sort modal, verify Escape returns cleanly, then open again and confirm Top Rated.
            onNodeWithText(label("search.popularity", "Popularity")).performClick()
            waitForIdle()
            onNodeWithText(label("search.topRated", "Top Rated")).assertIsDisplayed()
            onNodeWithText(label("search.confirm", "Confirm")).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            onNodeWithText(label("search.selectGenres", "Select Genres")).assertIsDisplayed()

            onNodeWithText(label("search.popularity", "Popularity")).performClick()
            waitForIdle()
            onNodeWithText(label("search.topRated", "Top Rated")).performClick()
            onNodeWithText(label("search.confirm", "Confirm")).performClick()
            waitForIdle()
            onNodeWithText(label("search.topRated", "Top Rated")).assertIsDisplayed()

            // Open Country modal, search "Japan", and pick it.
            onNodeWithText(label("search.allCountries", "All Countries")).performClick()
            waitForIdle()
            onNodeWithContentDescription(label("search.searchCountries", "Search countries...")).performTextInput("Japan")
            waitForIdle()
            onAllNodesWithText("Japan").onLast().performClick()
            waitForIdle()
            onNodeWithText("Japan").assertIsDisplayed()

            // Select Age Rating and Apply.
            onNodeWithText("PG-13").performClick()
            onNodeWithText(label("search.apply", "Apply")).performClick()
            waitForIdle()

            val result = applied
            assertTrue(result != null)
            assertEquals(setOf(28, 878), result.genres)
            assertEquals("vote_average.desc", result.sort)
            assertEquals("JP", result.country)
            assertEquals("PG-13", result.certification)
            assertEquals(0, closed)

            // Verify Escape on main filter modal closes it.
            onNodeWithText(label("search.apply", "Apply")).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertEquals(1, closed)
        } finally {
            service.close()
        }
    }

    /** Verifies centered empty state rendering when search results are exhausted. */
    @Test
    fun emptyResultsGridRendersCenteredEmptyState() = runComposeUiTest {
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                CatalogSearchResults.Content(
                    results = emptyList(),
                    more = false,
                    loading = false,
                    showEmpty = true,
                    layout = HomeLayout.Desktop,
                    grid = rememberLazyGridState(),
                    restore = null,
                    focusFirst = false,
                    label = ::label,
                    onTitle = {},
                    onMore = {},
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        onNodeWithText(label("search.noResults", "No results found")).assertIsDisplayed()
    }

    /** Renders and saves visual proof screenshots for Desktop Search and Phone Filters modal. */
    @Test
    fun generateSearchDesktopAndPhoneFiltersProofs() {
        val sampleResults = listOf(
            HomeTitle("Interstellar", "", "157336", "movie"),
            HomeTitle("Inception", "", "27205", "movie"),
            HomeTitle("Blade Runner 2049", "", "335984", "movie"),
            HomeTitle("Severance", "", "95396", "tv"),
            HomeTitle("Dark", "", "70523", "tv"),
            HomeTitle("The Matrix", "", "603", "movie")
        )
        val activeFilters = SearchFilters(
            types = setOf("movie"),
            genres = setOf(28, 878),
            year = "2024",
            country = "JP",
            certification = "PG-13",
            sort = "vote_average.desc"
        )
        val toolbar = SearchToolbarView(HomeLayout.Desktop, Color(0xff46d369), ::label)

        renderPng(File(proofDir, "search-desktop.png"), 1280, 720, 1f) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xff101010))
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    toolbar.Content(
                        query = "Interstellar",
                        activeFilterCount = activeFilters.activeCount(),
                        recentSearches = listOf("Inception", "The Matrix", "Severance"),
                        onQueryChange = {},
                        onSearch = {},
                        onOpenFilters = {},
                        onSelectRecent = {},
                        onClearRecents = {}
                    )
                    CatalogSearchResults.Content(
                        results = sampleResults,
                        more = true,
                        loading = false,
                        showEmpty = true,
                        layout = HomeLayout.Desktop,
                        grid = rememberLazyGridState(),
                        restore = null,
                        focusFirst = false,
                        label = ::label,
                        onTitle = {},
                        onMore = {},
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        val service = CatalogService(FakeSearchOptionsSource(), "", false, "", "#46d369")
        try {
            val phoneDialog = SearchDialog(service, ::label, HomeLayout.Phone, Color(0xff46d369))
            renderPng(File(proofDir, "search-filters-phone.png"), 412, 915, 1f) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                    Column(Modifier.fillMaxSize().background(Color(0xff090909))) {
                        phoneDialog.Content(initial = activeFilters, apply = {}, close = {})
                    }
                }
            }
        } finally {
            service.close()
        }

        assertTrue(File(proofDir, "search-desktop.png").length() > 1000)
        assertTrue(File(proofDir, "search-filters-phone.png").length() > 1000)
    }

    /** Renders a Compose hierarchy into an offscreen Skia scene and saves a PNG image. */
    private fun renderPng(target: File, width: Int, height: Int, scale: Float, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(width = width, height = height, density = Density(scale)) {
            CompositionLocalProvider(LocalDensity provides Density(scale)) {
                content()
            }
        }
        try {
            repeat(4) { scene.render(it * 16_000_000L) }
            val image = scene.render(100_000_000L)
            val bytes = image.encodeToData(EncodedImageFormat.PNG)?.bytes
                ?: error("Failed to encode PNG for ${target.name}")
            target.writeBytes(bytes)
        } finally {
            scene.close()
        }
    }

    /** In-memory stub serving TMDb genre, country, and certification responses without network I/O. */
    private class FakeSearchOptionsSource : CatalogResponseSource {
        override suspend fun response(request: CatalogRequest): JsonElement = when (request.path) {
            "genre/movie/list", "genre/tv/list" -> buildJsonObject {
                put("genres", buildJsonArray {
                    add(buildJsonObject { put("id", 28); put("name", "Action") })
                    add(buildJsonObject { put("id", 18); put("name", "Drama") })
                    add(buildJsonObject { put("id", 878); put("name", "Sci-Fi") })
                    add(buildJsonObject { put("id", 53); put("name", "Thriller") })
                })
            }
            "configuration/countries" -> buildJsonArray {
                add(buildJsonObject { put("iso_3166_1", "US"); put("english_name", "United States"); put("native_name", "United States") })
                add(buildJsonObject { put("iso_3166_1", "JP"); put("english_name", "Japan"); put("native_name", "Japan") })
                add(buildJsonObject { put("iso_3166_1", "NL"); put("english_name", "Netherlands"); put("native_name", "Netherlands") })
            }
            "certification/movie/list" -> buildJsonObject {
                put("certifications", buildJsonObject {
                    put("US", buildJsonArray {
                        add(buildJsonObject { put("certification", "G") })
                        add(buildJsonObject { put("certification", "PG") })
                        add(buildJsonObject { put("certification", "PG-13") })
                        add(buildJsonObject { put("certification", "R") })
                    })
                })
            }
            else -> buildJsonObject {}
        }

        override fun close() = Unit
    }
}
