package com.kenjigames.ivids.home

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CatalogServiceTest {
    /** Loads the actual resources shipped with the desktop distribution. */
    private fun resource(path: String) = checkNotNull(javaClass.getResourceAsStream(path)).bufferedReader().use { it.readText() }

    /** Checks that the production configuration is readable and invalid routes stay local. */
    @Test fun bundledConfig(): Unit = runBlocking {
        val service = CatalogService(resource("/api.js"), "nl", constantsModule = resource("/constants.js"),
            labels = resource("/lang/nl.json"))
        try {
            assertTrue(service.search("  ").isEmpty())
            assertFailsWith<IllegalArgumentException> { service.browse("person") }
            assertFailsWith<IllegalArgumentException> { service.browse("tv", 0) }
            assertFailsWith<IllegalArgumentException> { service.details(HomeTitle("", "", "../", "movie")) }
            assertFailsWith<IllegalArgumentException> { service.episodes(HomeTitle("", "", "1", "movie"), 1) }
        } finally {
            service.close()
        }
    }
}
