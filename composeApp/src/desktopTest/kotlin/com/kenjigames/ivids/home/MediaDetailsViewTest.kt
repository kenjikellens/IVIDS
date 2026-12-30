package com.kenjigames.ivids.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import com.kenjigames.ivids.data.I18nCatalog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.skia.EncodedImageFormat

/** Verifies CatalogService details/episodes parsing and MediaDetailsView interactions and visual rendering. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class MediaDetailsViewTest {
    private val enJson: String by lazy {
        val file = listOf(
            File("app/src/main/assets/main/gui/lang/en.json"),
            File("../app/src/main/assets/main/gui/lang/en.json")
        ).firstOrNull { it.isFile }
        file?.readText().orEmpty()
    }

    private val proofDir: File by lazy {
        val base = File("composeApp").takeIf { it.isDirectory } ?: File(".")
        File(base, "build/reports/ui-proof").apply { mkdirs() }
    }

    /** Fake in-memory catalog transport serving synthetic TMDb details and season episodes payloads. */
    private class FakeDetailsSource : CatalogResponseSource {
        /** Returns synthetic TV details or season 1 episodes depending on the requested route. */
        override suspend fun response(request: CatalogRequest): JsonElement {
            if (request.path == "tv/42/season/1") {
                return buildJsonObject {
                    put("episodes", JsonArray(listOf(
                        buildJsonObject {
                            put("episode_number", 1)
                            put("name", "Pilot")
                            put("overview", "A strange signal reaches the orbital station.")
                            put("still_path", "/still1.jpg")
                            put("runtime", 52)
                        },
                        buildJsonObject {
                            put("episode_number", 2)
                            put("name", "Echoes")
                            put("overview", "The crew decodes the hidden transmission.")
                            put("still_path", "/still2.jpg")
                            put("runtime", 75)
                        }
                    )))
                }
            }
            return buildJsonObject {
                put("id", 42)
                put("name", "Horizon Signal")
                put("overview", "A deep-space engineering crew intercepts an anomalous transmission from beyond the Kuiper Belt and races to uncover its origin before contact fades forever.")
                put("first_air_date", "2024-09-18")
                put("vote_average", 8.66)
                put("poster_path", "/horizon_poster.jpg")
                put("backdrop_path", "/horizon_backdrop.jpg")
                put("genres", JsonArray(listOf(
                    buildJsonObject { put("id", 18); put("name", "Drama") },
                    buildJsonObject { put("id", 10765); put("name", "Sci-Fi & Fantasy") }
                )))
                put("seasons", JsonArray(listOf(
                    buildJsonObject { put("season_number", 1) },
                    buildJsonObject { put("season_number", 2) }
                )))
                put("content_ratings", buildJsonObject {
                    put("results", JsonArray(listOf(
                        buildJsonObject {
                            put("iso_3166_1", "US")
                            put("rating", "TV-MA")
                        }
                    )))
                })
                put("videos", buildJsonObject {
                    put("results", JsonArray(listOf(
                        buildJsonObject { put("id", "v1"); put("site", "YouTube"); put("type", "Clip"); put("name", "Bridge Clip"); put("key", "clipKey_01") },
                        buildJsonObject { put("id", "v2"); put("site", "Vimeo"); put("type", "Trailer"); put("name", "Ignored Vimeo"); put("key", "vimeoKey1") },
                        buildJsonObject { put("id", "v3"); put("site", "YouTube"); put("type", "Trailer"); put("name", "Official Trailer"); put("key", "trailerKey_01") },
                        buildJsonObject { put("id", "v4"); put("site", "YouTube"); put("type", "Teaser"); put("name", "First Teaser"); put("key", "teaserKey_01") }
                    )))
                })
                put("credits", buildJsonObject {
                    put("cast", JsonArray(listOf(
                        buildJsonObject { put("id", 101); put("name", "Elena Vance"); put("character", "Commander Reyes"); put("profile_path", "/elena.jpg") },
                        buildJsonObject { put("id", 102); put("name", "Marcus Cole"); put("character", "Dr. Aris"); put("profile_path", "/marcus.jpg") }
                    )))
                })
                put("recommendations", buildJsonObject {
                    put("results", JsonArray(listOf(
                        buildJsonObject { put("id", 99); put("name", "Orbital Drift"); put("poster_path", "/rec1.jpg") }
                    )))
                })
                put("external_ids", buildJsonObject {
                    put("imdb_id", "tt1234567")
                })
            }
        }

        /** Releases no-op resources for the fake details source. */
        override fun close() = Unit
    }

    /** Verifies CatalogService.details() and episodes() parse genres, ratings, videos, castMembers, and runtimes. */
    @Test
    fun catalogServiceParsesEnrichedDetailsAndEpisodes() = runBlocking {
        val service = CatalogService(FakeDetailsSource(), "https://image.tmdb.org/t/p", false, "", "#46d369")
        try {
            val details = service.details(HomeTitle("Horizon Signal", "", "42", "tv"))
            assertEquals("2024", details.year)
            assertEquals("8.7", details.rating)
            assertEquals("TV-MA", details.certification)
            assertEquals("/horizon_poster.jpg", details.poster)
            assertEquals("https://image.tmdb.org/t/p/w500/horizon_poster.jpg", service.image(details.poster, "w500"))
            assertEquals(listOf(MediaGenre(18, "Drama"), MediaGenre(10765, "Sci-Fi & Fantasy")), details.genres)
            assertEquals(listOf("Trailer", "Teaser", "Clip"), details.videos.map { it.type })
            assertEquals("trailerKey_01", details.trailer)
            assertEquals(listOf("Elena Vance", "Marcus Cole"), details.cast)
            assertEquals(
                listOf(
                    CastMember(101, "Elena Vance", "Commander Reyes", "https://image.tmdb.org/t/p/w185/elena.jpg"),
                    CastMember(102, "Marcus Cole", "Dr. Aris", "https://image.tmdb.org/t/p/w185/marcus.jpg")
                ),
                details.castMembers
            )

            val episodes = service.episodes(details.title, 1)
            assertEquals(2, episodes.size)
            assertEquals(52, episodes[0].runtimeMinutes)
            assertEquals(75, episodes[1].runtimeMinutes)
        } finally {
            service.close()
        }
    }

    /** Verifies clicking genre chips, toggling ...more/Less, and switching Seasons/Extra/About tabs. */
    @Test
    fun detailsViewGenreClickOverviewToggleAndTabSwitchingWork() = runComposeUiTest {
        val i18n = I18nCatalog(enJson)
        val sample = sampleDetails()
        val sampleEpisodes = sampleEpisodes()
        var clickedGenre: MediaGenre? = null
        var selectedSeason: Int? = null

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                MediaDetailsView(
                    layout = HomeLayout.Desktop,
                    accent = Color(0xff46d369),
                    label = i18n::text
                ).Content(
                    details = sample,
                    episodes = sampleEpisodes,
                    selectedSeason = 1,
                    watchedSeason = 1,
                    watchedEpisode = 1,
                    onSelectSeason = { selectedSeason = it },
                    onGenreClick = { clickedGenre = it }
                )
            }
        }

        onNodeWithText("Drama").performClick()
        waitForIdle()
        assertEquals(MediaGenre(18, "Drama"), clickedGenre)

        onNodeWithText("...more").performClick()
        waitForIdle()
        onNodeWithText("Less").assertIsDisplayed()
        onNodeWithText("Less").performClick()
        waitForIdle()
        onNodeWithText("...more").assertIsDisplayed()

        onNodeWithText("1. Pilot").performScrollTo().assertIsDisplayed()
        onNodeWithText("52m").performScrollTo().assertIsDisplayed()

        onNodeWithText("Season 2").performScrollTo().performClick()
        waitForIdle()
        assertEquals(2, selectedSeason)

        onNodeWithText("Extra").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Official Trailer").performScrollTo().assertIsDisplayed()

        onNodeWithText("About").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Synopsis").performScrollTo().assertIsDisplayed()
        onNodeWithText("Elena Vance").performScrollTo().assertIsDisplayed()
    }

    /** Renders desktop and mobile details views to PNG proof artifacts. */
    @Test
    fun renderDetailsDesktopAndPhoneVisualProofs() {
        val i18n = I18nCatalog(enJson)
        val sample = sampleDetails()
        val sampleEpisodes = sampleEpisodes()

        val desktopFile = File(proofDir, "details-desktop.png")
        renderPng(desktopFile, 1280, 720) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                MediaDetailsView(
                    layout = HomeLayout.Desktop,
                    accent = Color(0xff46d369),
                    label = i18n::text
                ).Content(
                    details = sample,
                    episodes = sampleEpisodes,
                    selectedSeason = 1,
                    watchedSeason = 1,
                    watchedEpisode = 1
                )
            }
        }

        val phoneFile = File(proofDir, "details-phone.png")
        renderPng(phoneFile, 412, 915) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                MediaDetailsView(
                    layout = HomeLayout.Phone,
                    accent = Color(0xff46d369),
                    label = i18n::text
                ).Content(
                    details = sample,
                    episodes = sampleEpisodes,
                    selectedSeason = 1,
                    watchedSeason = 1,
                    watchedEpisode = 1
                )
            }
        }

        assertTrue(desktopFile.length() > 1000)
        assertTrue(phoneFile.length() > 1000)
    }

    /** Builds a representative TV CatalogDetails fixture for UI interaction and screenshot tests. */
    private fun sampleDetails() = CatalogDetails(
        title = HomeTitle("Horizon Signal", "", "42", "tv"),
        description = "A deep-space engineering crew intercepts an anomalous transmission from beyond the Kuiper Belt and races to uncover its origin before contact fades forever.",
        metadata = "2024 • ★ 8.7",
        seasons = listOf(1, 2),
        poster = "",
        backdrop = "",
        cast = listOf("Elena Vance", "Marcus Cole"),
        recommendations = listOf(HomeTitle("Orbital Drift", "", "99", "tv")),
        trailer = "trailerKey_01",
        imdbId = "tt1234567",
        genres = listOf(MediaGenre(18, "Drama"), MediaGenre(10765, "Sci-Fi & Fantasy")),
        year = "2024",
        rating = "8.7",
        certification = "TV-MA",
        videos = listOf(
            MediaVideo("v3", "Official Trailer", "trailerKey_01", "Trailer"),
            MediaVideo("v4", "First Teaser", "teaserKey_01", "Teaser")
        ),
        castMembers = listOf(
            CastMember(101, "Elena Vance", "Commander Reyes", ""),
            CastMember(102, "Marcus Cole", "Dr. Aris", "")
        )
    )

    /** Builds sample TV episodes with runtime metadata for UI interaction and screenshot tests. */
    private fun sampleEpisodes() = listOf(
        CatalogEpisode(1, "Pilot", "A strange signal reaches the orbital station.", "", 52),
        CatalogEpisode(2, "Echoes", "The crew decodes the hidden transmission.", "", 75)
    )

    /** Renders a Compose hierarchy offscreen via Skia and writes the encoded PNG to [target]. */
    private fun renderPng(target: File, width: Int, height: Int, content: @androidx.compose.runtime.Composable () -> Unit) {
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                content()
            }
        }
        try {
            repeat(3) { scene.render(it * 16_000_000L) }
            val image = scene.render(100_000_000L)
            val bytes = image.encodeToData(EncodedImageFormat.PNG)?.bytes
                ?: error("Failed to encode PNG for ${target.name}")
            target.writeBytes(bytes)
        } finally {
            scene.close()
        }
    }
}
