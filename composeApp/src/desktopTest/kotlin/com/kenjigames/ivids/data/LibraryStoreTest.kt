package com.kenjigames.ivids.data

import com.kenjigames.ivids.livetv.LiveGuide
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.serialization.json.*

class LibraryStoreTest {
    private val folder = createTempDirectory("ivids-library").toFile()
    private val factory = DesktopLibrary(folder)
    private val snapshot = """
        {"version":1,"activeId":"a","global":{"language":"nl","delayAction":250},
         "searches":["one","two"],"profiles":[
          {"id":"anon","name":"Guest","history":[],"playlists":[],"favorites":[]},
          {"id":"a","name":"Alice","favorites":["n"],"history":[
            {"id":5,"media_type":"tv","season":0,"episode":2,"timestamp":123}],
           "playlists":[{"id":"x","name":"List","items":[
            {"id":5,"media_type":"tv","name":"Show"},{"id":"5","media_type":"movie","title":"Film"}]}]},
          {"id":"b","name":"Bob","history":[],"playlists":[],"favorites":["n"]}]}
    """.trimIndent()

    /** Deletes only the temporary database created for this test. */
    @AfterTest fun clean() { folder.deleteRecursively() }

    /** Opens and closes a fresh driver each time to exercise actual restart semantics. */
    private fun useStore(block: (LibraryStore) -> Unit) {
        val store = factory.open()
        try { block(store) } finally { store.close() }
    }

    /** Reads the domain objects without supplying any secrets. */
    private fun LibraryStore.readLibrary() = library { ProfileSettings(emptyList(), DebridConfig("", "")) }

    /** Reopening after an Electron profile change keeps each owner's independent edits. */
    @Test fun switchOwner() {
        val file = folder.resolve("library-v1.json")
        file.writeText(snapshot)
        useStore { it.favorite("a", "only-a", true) }
        file.writeText(snapshot.replace("\"activeId\":\"a\"", "\"activeId\":\"b\""))
        useStore {
            assertEquals("b", it.activeId())
            val guide = LiveGuide(emptyList())
            it.bindGuide(it.activeId(), guide)
            assertFalse("only-a" in guide.favorites)
        }
        file.writeText(snapshot)
        useStore {
            val guide = LiveGuide(emptyList())
            it.bindGuide(it.activeId(), guide)
            assertTrue("only-a" in guide.favorites)
        }
    }

    /** Preserves an old URL-based favorite across sport ID promotion and removal. */
    @Test fun sportFavoriteMigration() {
        folder.resolve("library-v1.json").writeText(snapshot)
        val channel = com.kenjigames.ivids.livetv.LiveChannel("sport_news", "News", "https://media.test/news")
        val old = "live_" + kotlin.math.abs(channel.url.hashCode().toLong()).toString(36)
        useStore {
            it.favorite("a", old, true)
            val guide = LiveGuide(listOf(channel))
            it.bindGuide("a", guide)
            assertEquals(setOf("n", channel.id), guide.favorites)
            it.favorite("a", channel.id, false)
        }
        useStore {
            val guide = LiveGuide(listOf(channel))
            it.bindGuide("a", guide)
            assertEquals(setOf("n"), guide.favorites)
        }
    }

    /** Proves the import is repeatable and favorite removals persist across a process restart. */
    @Test fun restart() {
        folder.resolve("library-v1.json").writeText(snapshot)
        useStore {
            assertEquals("a", it.activeId())
            it.favorite("a", "n", false)
            it.favorite("a", "z", true)
            it.bindGuide("a", LiveGuide(emptyList()), "actual.m3u")
        }
        useStore {
            val library = it.readLibrary()
            assertEquals(3, library.profiles.size)
            assertEquals("nl", library.globalSettings.language)
            assertEquals(listOf("one", "two"), library.recentSearches)
            assertEquals(0, library.activeProfile.history.single().season)
            assertEquals(2, library.activeProfile.history.single().episode)
            assertEquals(listOf("tv", "movie"), library.activeProfile.playlists.single().items.map { item -> item.media.mediaType })
            val guide = LiveGuide(emptyList(), setOf("n"))
            it.bindGuide("a", guide)
            assertEquals(setOf("z"), guide.favorites)
            it.bindGuide("b", guide)
            assertEquals(setOf("n"), guide.favorites)
            assertEquals("actual.m3u", it.lastFile("a"))
            assertNull(it.lastFile("b"))
        }
    }

    /** A duplicate item in a later list must undo all rows written in that transfer. */
    @Test fun rollbackThenRetry() {
        useStore { store ->
            assertFails { store.importLibrary(Json.parseToJsonElement(snapshot.replace("movie", "tv")).jsonObject) }
            assertEquals("anon", store.activeId())
        }
        useStore { store ->
            store.importLibrary(Json.parseToJsonElement(snapshot).jsonObject)
            assertEquals(3, store.readLibrary().profiles.size)
        }
    }

    /** Refreshes profile names and supplied settings without resetting fields omitted from later transfers. */
    @Test fun updatesExistingProfileAndInstallation() {
        val source = folder.resolve("library-v1.json")
        source.writeText(snapshot)
        useStore {
            assertEquals("Alice", it.readLibrary().activeProfile.name)
            assertEquals("nl", it.readLibrary().globalSettings.language)
            assertEquals(250, it.readLibrary().globalSettings.delayAction)
        }
        source.writeText(snapshot.replace("\"language\":\"nl\",\"delayAction\":250", "\"language\":\"en\"")
            .replace("\"name\":\"Alice\"", "\"name\":\"Renamed\""))
        useStore {
            val read = it.readLibrary()
            assertEquals("Renamed", read.activeProfile.name)
            assertEquals("en", read.globalSettings.language)
            assertEquals(250, read.globalSettings.delayAction)
        }
    }

    /** Edits and deletes only one list, retains owner order and rejects invalid mutations atomically. */
    @Test fun scopedPlaylistEditsSurviveRestartAndStaleHandoff() {
        folder.resolve("library-v1.json").writeText(snapshot)
        val item = PlaylistItem(Media("9", "movie", "Title"), 42)
        useStore {
            it.savePlaylist("a", Playlist("y", "Second", 12, listOf(item)))
            it.savePlaylist("a", Playlist("z", "Third", 13))
            it.savePlaylist("b", Playlist("y", "Other profile", 12))
            assertFails { it.savePlaylist("a", Playlist("y", "Invalid", 12, listOf(item, item))) }
            assertEquals(listOf("List", "Second", "Third"), it.readLibrary().activeProfile.playlists.map { p -> p.name })
            it.deletePlaylist("a", "x")
            it.savePlaylist("a", Playlist("a-new", "Appended", 14))
            it.recordWatch("a", HistoryEntry(Media("5", "tv", "Series"), 100, season = 0, episode = 3))
        }
        useStore {
            val read = it.readLibrary()
            assertEquals(listOf("Second", "Third", "Appended"), read.activeProfile.playlists.map { p -> p.name })
            assertEquals(listOf(item), read.activeProfile.playlists.first().items)
            assertEquals(3, read.activeProfile.history.single().episode)
            assertEquals("Other profile", read.profiles.single { profile -> profile.id == "b" }.playlists.single().name)
        }
    }

    @Test fun activePlaylistMutationUsesRealTransactionAndRollsBack() {
        folder.resolve("library-v1.json").writeText(snapshot)
        useStore { store ->
            val original = store.activeProfile().playlists.single()
            val extra = PlaylistItem(Media("9", "movie", "Extra"), 42)
            store.savePlaylist("a", original.add(extra))
            val updated = store.mutateActivePlaylist("a", "x") { it!!.copy(name = "Renamed") }
            assertEquals(original.items + extra, updated.playlists.single().items)
            var entered = false
            assertFails { store.mutateActivePlaylist("b", "x") { entered = true; it } }
            assertFalse(entered)
            assertFails { store.mutateActivePlaylist("a", "x") { it!!.copy(items = listOf(extra, extra)) } }
            assertEquals(updated, store.activeProfile())
            val historyRemoved = store.mutateActivePlaylist("a", Playlist.HISTORY_ID) { it!!.copy(items = emptyList()) }
            assertTrue(historyRemoved.history.isEmpty())
            assertEquals(updated.playlists, historyRemoved.playlists)
        }
    }
}
