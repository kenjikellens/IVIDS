package com.kenjigames.ivids.home

import com.kenjigames.ivids.data.*
import kotlinx.coroutines.*
import kotlin.test.*

class CatalogPlaylistCoordinatorTest {
    private val first = PlaylistItem(Media("1", "movie", "First"), 1)
    private val second = PlaylistItem(Media("2", "movie", "Second"), 2)
    private val list = Playlist("list", "Original", 1, listOf(first))
    private fun profile(owner: String = "a", row: Playlist = list) = CatalogProfile(owner, listOf(row), emptyList(), emptyList())
    private fun details() = CatalogDetails(HomeTitle("New", "", "7", "movie"), "Overview", "", emptyList(),
        "/poster", "/backdrop", emptyList(), emptyList(), null)

    private class Store(var snapshot: CatalogProfile) : CatalogLibraryPort {
        override val now = { 42L }
        var readGate: CompletableDeferred<Unit>? = null
        var entered: CompletableDeferred<Unit>? = null
        override suspend fun profile(): CatalogProfile {
            val read = snapshot
            entered?.complete(Unit)
            readGate?.await()
            return read
        }
        override suspend fun mutate(owner: String, listId: String, change: (Playlist?) -> Playlist?): CatalogProfile {
            check(snapshot.id == owner)
            val latest = snapshot.playlists.firstOrNull { it.id == listId }
            val changed = change(latest)
            val records = snapshot.playlists.toMutableList()
            val index = records.indexOfFirst { it.id == listId }
            if (index >= 0) {
                if (changed == null) records.removeAt(index) else records[index] = changed
            } else if (changed != null) records.add(changed)
            snapshot = snapshot.copy(playlists = records)
            return snapshot
        }
    }

    @Test fun renameUsesLatestContentsAndPreservesSelectedList() = runBlocking {
        val store = Store(profile())
        val coordinator = CatalogPlaylistCoordinator(store)
        coordinator.select(list.id)
        coordinator.refresh()
        coordinator.edit("a", list)
        store.snapshot = profile(row = list.copy(items = listOf(first, second)))
        coordinator.confirmName(" Renamed ")
        assertEquals("Renamed", store.snapshot.playlists.single().name)
        assertEquals(listOf(first, second), store.snapshot.playlists.single().items)
        assertEquals(list.id, coordinator.selectedListId)
        assertNull(coordinator.dialog)
    }

    @Test fun changedOwnerNeverReceivesOldDialogWrite() = runBlocking {
        val store = Store(profile())
        val coordinator = CatalogPlaylistCoordinator(store)
        coordinator.refresh()
        coordinator.select(list.id)
        coordinator.delete("a", list)
        store.snapshot = profile(owner = "b")
        coordinator.confirmDelete()
        assertEquals(listOf(list), store.snapshot.playlists)
        assertEquals("b", coordinator.profile?.id)
        assertNull(coordinator.dialog)
        assertNull(coordinator.selectedListId)
        assertTrue(coordinator.writeError)
    }

    @Test fun createFromChooserRestoresChooserOnBackAndCapturesMedia() = runBlocking {
        val store = Store(profile())
        val coordinator = CatalogPlaylistCoordinator(store) { "new" }
        coordinator.refresh()
        coordinator.choose(details())
        coordinator.create()
        assertTrue(coordinator.dismiss())
        assertIs<PlaylistDialog.Choose>(coordinator.dialog)
        coordinator.create()
        coordinator.confirmName("Fresh")
        val saved = store.snapshot.playlists.last()
        assertEquals("new", saved.id)
        assertEquals("/backdrop", saved.items.single().media.backdropPath)
        assertEquals("/poster", saved.items.single().media.posterPath)
        assertEquals(42L, saved.items.single().addedAt)
        assertNull(coordinator.dialog)
    }

    @Test fun unknownOwnerCannotBindAnAddIntentToLaterProfile() = runBlocking {
        val store = Store(profile())
        val coordinator = CatalogPlaylistCoordinator(store)
        store.readGate = CompletableDeferred()
        store.entered = CompletableDeferred()
        val load = launch { coordinator.refresh() }
        store.entered!!.await()
        coordinator.choose(details())
        coordinator.create()
        assertNull(coordinator.dialog)
        store.snapshot = profile(owner = "b")
        store.readGate!!.complete(Unit)
        load.join()
        coordinator.refresh()
        assertEquals("b", coordinator.profile?.id)
        assertNull(coordinator.dialog)
        assertEquals(listOf(list), store.snapshot.playlists)
    }

    @Test fun busyMutationCannotBeReplacedByAnotherDialog() = runBlocking {
        val store = Store(profile())
        val coordinator = CatalogPlaylistCoordinator(store)
        coordinator.refresh()
        coordinator.edit("a", list)
        val original = coordinator.dialog
        store.readGate = CompletableDeferred()
        store.entered = CompletableDeferred()
        val refresh = launch { coordinator.refresh() }
        store.entered!!.await()
        val write = launch { coordinator.confirmName("Only this write") }
        yield()
        assertTrue(coordinator.busy)
        coordinator.choose(details())
        coordinator.create()
        coordinator.delete("a", list)
        coordinator.remove("a", list, first)
        coordinator.edit("a", list)
        assertEquals(original, coordinator.dialog)
        store.readGate!!.complete(Unit)
        refresh.join(); write.join()
        assertEquals("Only this write", coordinator.profile?.playlists?.single()?.name)
        assertNull(coordinator.dialog)
    }

    @Test fun refreshCannotOverwriteFollowingMutation() = runBlocking {
        val store = Store(profile())
        val coordinator = CatalogPlaylistCoordinator(store)
        coordinator.refresh()
        coordinator.edit("a", list)
        store.readGate = CompletableDeferred()
        store.entered = CompletableDeferred()
        val refresh = launch { coordinator.refresh() }
        store.entered!!.await()
        val write = launch { coordinator.confirmName("New Name") }
        yield()
        assertTrue(coordinator.busy)
        store.readGate!!.complete(Unit)
        refresh.join(); write.join()
        assertEquals("New Name", coordinator.profile?.playlists?.single()?.name)
    }

    @Test fun staleReorderDoesNotDiscardNewItems() = runBlocking {
        val store = Store(profile(row = list.copy(items = listOf(first, second))))
        val coordinator = CatalogPlaylistCoordinator(store)
        coordinator.refresh()
        val shown = store.snapshot.playlists.single()
        coordinator.select(shown.id)
        store.snapshot = profile(row = shown.copy(items = shown.items.reversed()))
        coordinator.move("a", shown, 0, 1)
        assertTrue(coordinator.writeError)
        assertEquals(listOf(second, first), store.snapshot.playlists.single().items)
    }

    @Test fun cancellationReleasesPendingWriteGate() = runBlocking {
        val store = Store(profile())
        val coordinator = CatalogPlaylistCoordinator(store)
        coordinator.refresh()
        coordinator.edit("a", list)
        store.readGate = CompletableDeferred()
        store.entered = CompletableDeferred()
        val refresh = launch { coordinator.refresh() }
        store.entered!!.await()
        val write = launch { coordinator.confirmName("Cancelled") }
        yield()
        write.cancelAndJoin()
        assertFalse(coordinator.busy)
        assertIs<PlaylistDialog.Rename>(coordinator.dialog)
        store.readGate!!.complete(Unit)
        refresh.join()
        coordinator.confirmName("Accepted")
        assertEquals("Accepted", coordinator.profile?.playlists?.single()?.name)
    }
}
