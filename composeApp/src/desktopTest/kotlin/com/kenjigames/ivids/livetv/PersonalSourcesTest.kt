package com.kenjigames.ivids.livetv

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

class PersonalSourcesTest {
    private val transfer = Json.parseToJsonElement("""
        {"owner":"a","transferId":"current","urls":["file:///ignored","https://list.test/first"],
         "xtream":{"server":"https://tv.test/","user":"a+b","password":"x&y/z"}}
    """).jsonObject

    /** Checks the profile and export identifiers independently. */
    @Test fun isolation() {
        assertFailsWith<IllegalArgumentException> { PersonalSources().read(transfer, "b", "current") }
        assertFailsWith<IllegalArgumentException> { PersonalSources().read(transfer, "a", "old") }
        val sources = PersonalSources().read(transfer, "a", "current")
        assertEquals(2, sources.size)
        assertFalse(sources.toString().contains("list.test"))
    }

    /** Exercises both providers through the shared repository with reserved URL characters. */
    @Test fun streams() = runBlocking {
        val sources = PersonalSources().read(transfer, "a", "current")
        val auth = "https://tv.test/player_api.php?username=a%2Bb&password=x%26y%2Fz"
        val network = PlaylistTransport { url ->
            when (url) {
                "https://list.test/first" -> "#EXTINF:-1,First\nhttps://media.test/first"
                auth -> """{"user_info":{"auth":1}}"""
                "$auth&action=get_live_streams" -> """[null,{"stream_id":0},
                    {"stream_id":42,"name":"News","category_name":"Local","epg_channel_id":"news.be"}]"""
                else -> fail("Unexpected endpoint")
            }
        }
        LiveRepository(network).load(sources) { channels ->
            assertEquals(listOf("First", "News"), channels.map { it.name })
            val second = channels.last()
            assertEquals("xtream_42", second.id)
            assertEquals("news.be", second.tvgId)
            assertEquals("https://tv.test/live/a%2Bb/x%26y%2Fz/42.m3u8", second.url)
            assertEquals(listOf(second.url.removeSuffix("m3u8") + "ts"), second.fallbackUrls)
        }
    }

    /** Rejects a denied login without fetching any stream metadata. */
    @Test fun denied() = runBlocking {
        val source = PersonalSources().read(transfer, "a", "current").last()
        var calls = 0
        val rows = source.xtream!!.channels { calls++; """{"user_info":{"auth":0}}""" }
        assertTrue(rows.isEmpty())
        assertEquals(1, calls)
    }
}
