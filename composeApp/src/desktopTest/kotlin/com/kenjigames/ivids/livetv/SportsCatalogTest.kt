package com.kenjigames.ivids.livetv

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class SportsCatalogTest {
    /** Verifies the two resources packaged by the desktop application. */
    @Test fun bundledSources() {
        val source = checkNotNull(javaClass.getResourceAsStream("/regional-sources.js"))
        val catalog = source.bufferedReader().use { LiveCatalog().read(it.readText()) }
        val sports = catalog.single { it.id == "sports_global" }
        assertTrue(sports.url.startsWith("https://"))
        val ids = DesktopSportIds().read()
        assertTrue(ids.isNotEmpty())
        assertTrue(ids.values.all { it.startsWith("sport_") })
    }

    /** Preserves the preferred headers while merging sports metadata from a second provider. */
    @Test fun sportsAndDuplicates() = runBlocking {
        val sports = LiveSource("sports_global", "https://example.test/sports", 20, "Sports", "global")
        val primary = LiveSource("personal", "https://example.test/first", 1, "Custom", "belgium")
        val shared = "https://example.test/one"
        val network = PlaylistTransport { url ->
            when (url) {
                primary.url -> "#EXTINF:-1 http-user-agent=\"Test\",One\n$shared"
                sports.url -> "#EXTINF:-1 tvg-id=\"one.fr\",One\n$shared\n" +
                    "#EXTINF:-1 group-title=\"Other\",Two\nhttps://example.test/two"
                else -> fail("Unexpected provider")
            }
        }
        LiveRepository(network).loadWithSports(listOf(sports, primary), mapOf(shared to "sport_one")) { rows ->
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.isSports })
            assertEquals("sport_one", rows.first().id)
            assertEquals("one.fr", rows.first().tvgId)
            assertEquals(setOf("belgium", "france"), rows.first().countries)
            assertEquals("Test", rows.first().headers["User-Agent"])
            val guide = LiveGuide(rows, setOf("sport_one"))
            guide.selectCategory("sports")
            assertEquals(rows, guide.filteredChannels)
            guide.selectCategory("favorites")
            assertEquals(listOf(rows.first()), guide.filteredChannels)
        }
    }

    /** Keeps regional channels available during a sports outage. */
    @Test fun unavailableSports() = runBlocking {
        val sports = LiveSource("sports_global", "https://example.test/sports", 20, "Sports", "global")
        val regional = LiveSource("regional", "https://example.test/region", 10, "News", "belgium")
        val repository = LiveRepository(PlaylistTransport { url ->
            if (url == sports.url) error("Unavailable")
            "#EXTINF:-1,One\nhttps://example.test/one"
        })
        repository.loadWithSports(listOf(sports, regional), emptyMap()) { rows ->
            assertEquals("One", rows.single().name)
        }
    }

    /** Parses all curated sports entries directly from the bundled `sports-provider.js` module. */
    @Test fun parsesFullSportsProviderCatalog() {
        val module = checkNotNull(javaClass.getResourceAsStream("/sports-provider.js")).bufferedReader().use { it.readText() }
        val channels = SportsProviderCatalog.parse(module)
        assertTrue(channels.size >= 100, "Expected >= 100 curated sports channels, got ${channels.size}")
        assertTrue(channels.all { it.isSports && it.id.startsWith("sport_") && it.url.isNotBlank() })
        val lequipe = channels.single { it.id == "sport_lequipe_fr" }
        assertEquals("L'Équipe Live (FR)", lequipe.name)
        assertEquals(setOf("france"), lequipe.countries)
        assertEquals("LEquipe.fr@SD", lequipe.tvgId)
        val womens = channels.single { it.id == "sport_womens_sports" }
        assertEquals("Women's Sports Network", womens.name)
        assertEquals(setOf("united states"), womens.countries)
        val tennis = channels.single { it.id == "sport_tennis_channel" }
        assertEquals(setOf("netherlands"), tennis.countries)
        assertTrue("tennis" in tennis.groupTags)
    }
}
