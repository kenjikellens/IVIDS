package com.kenjigames.ivids.data

import app.cash.sqldelight.db.SqlDriver
import com.kenjigames.ivids.db.LibraryDatabase
import com.kenjigames.ivids.livetv.LiveGuide
import kotlinx.serialization.json.*

/** Owns one database connection. Run imports and file access on the platform IO dispatcher. */
class LibraryStore(private val driver: SqlDriver, private val publish: ((JsonObject) -> Unit)? = null) {
    private val database = LibraryDatabase(driver)
    private val sql = database.libraryQueries

    /** Reads the active owner, falling back to guest for a clean installation. */
    fun activeId(): String = sql.settings().executeAsOneOrNull()?.active_id ?: Profile.GUEST_ID

    /** Reads the persisted global installation settings, using defaults on a fresh store. */
    fun globalSettings(): GlobalSettings = sql.settings().executeAsOneOrNull()?.let {
        GlobalSettings(it.language, it.update_mode, it.ui_scale, it.delay_action.toInt())
    } ?: GlobalSettings()

    /** Updates global installation settings in place, initializing the guest installation row if needed. */
    fun updateGlobalSettings(settings: GlobalSettings) = database.transaction {
        val current = sql.settings().executeAsOneOrNull()
        val owner = current?.active_id ?: Profile.GUEST_ID
        sql.ensureProfile(owner, owner, null)
        sql.initialize(owner, settings.language, settings.updateMode, settings.uiScale, settings.delayAction.toLong())
        sql.updateInstallationSettings(owner, settings.language, settings.updateMode,
            settings.uiScale, settings.delayAction.toLong())
    }

    /** Persists the active Live TV category, search query, and last played channel for [owner]. */
    fun saveLiveState(owner: String, state: PersistedLiveState) = database.transaction {
        require(owner.isNotBlank())
        sql.ensureProfile(owner, owner, null)
        sql.saveLiveState(owner, state.categoryKey, state.searchQuery, state.lastChannelId)
    }

    /** Restores the last saved Live TV category, search query, and channel ID for [owner]. */
    fun loadLiveState(owner: String): PersistedLiveState? {
        if (owner.isBlank()) return null
        return sql.loadLiveState(owner) { categoryKey, searchQuery, lastChannelId ->
            PersistedLiveState(categoryKey, searchQuery, lastChannelId)
        }.executeAsOneOrNull()
    }

    /** Applies a complete transfer or rolls it back if any collection fails verification. */
    fun importLibrary(snapshot: JsonObject) {
        require(snapshot.getValue("version").jsonPrimitive.int == 1)
        val active = snapshot.required("activeId")
        val profiles = snapshot.getValue("profiles").jsonArray.map { it.jsonObject }
        val ids = profiles.map { it.required("id") }
        require(active in ids && Profile.GUEST_ID in ids && ids.distinct().size == ids.size)
        database.transaction {
            for (profile in profiles) {
                val id = profile.required("id")
                val name = profile.required("name")
                val color = profile.text("color")
                sql.ensureProfile(id, name, color)
                sql.updateProfileMetadata(name, color, id)
                importProfile(id, profile)
                seedFavorites(id, profile.getValue("favorites").jsonArray.map { it.jsonPrimitive.content }.toSet())
            }
            val settings = snapshot.getValue("global").jsonObject
            sql.initialize(active, settings.text("language") ?: "en", settings.text("updateMode") ?: "manual",
                settings.text("uiScale") ?: "1.0", settings.number("delayAction") ?: 100L)
            sql.updateInstallationSettings(active, settings.text("language"), settings.text("updateMode"),
                settings.text("uiScale"), settings.number("delayAction"))
            val searches = snapshot.getValue("searches").jsonArray.map { it.jsonPrimitive.content }
            if (accept("", "searches", searches == sql.searches().executeAsList())) {
                writeSearches(searches)
                if (sql.importCount("", "searches").executeAsOneOrNull() == null) {
                    sql.recordImport("", "searches", searches.size.toLong())
                }
            }
        }
    }

    /** A pending edit wins over a stale transfer until its contents are acknowledged. */
    private fun accept(owner: String, collection: String, identical: Boolean): Boolean {
        if (identical) {
            sql.acknowledge(owner, collection)
            return false
        }
        return sql.pending().executeAsList().none { it.owner == owner && it.collection == collection }
    }

    /** Synchronizes the two collections independently so a stale history cannot undo playlist edits. */
    private fun importProfile(owner: String, profile: JsonObject) {
        val lists = profile.getValue("playlists").jsonArray.map { it.jsonObject }
        val history = profile.getValue("history").jsonArray
        val existing = readLists(owner)
        val oldHistory = existing.firstOrNull { it.isSystem }
        if (accept(owner, "history", oldHistory != null && oldHistory.items == history.map { parseItem(it, true) })) {
            sql.clearItems(owner, Playlist.HISTORY_ID)
            if (oldHistory == null) sql.addPlaylist(owner, Playlist.HISTORY_ID, "", 0, -1)
            writeItems(owner, Playlist.HISTORY_ID, history.map { parseItem(it, true) })
        }
        val incoming = lists.map { list ->
            val id = list.required("id")
            require(id != Playlist.HISTORY_ID)
            Playlist(id, list.required("name"), list.number("createdAt") ?: 0,
                list.getValue("items").jsonArray.map { parseItem(it, false) })
        }
        if (accept(owner, "playlists", existing.filterNot { it.isSystem } == incoming)) {
            writePlaylists(owner, incoming)
        }
        if (sql.importCount(owner, "library").executeAsOneOrNull() == null) {
            sql.recordImport(owner, "library", lists.size.toLong() + 1)
        }
    }

    /** Decodes legacy string and numeric identifiers into the same domain representation. */
    private fun parseItem(value: JsonElement, history: Boolean): PlaylistItem {
        val item = value.jsonObject
        val title = item.text("title") ?: item.text("name").orEmpty()
        val media = Media(item.required("id"), item.required("media_type"), title, item.text("name") ?: title,
            item.text("poster_path"), item.text("backdrop_path"), item.text("overview"))
        return PlaylistItem(media, item.number(if (history) "timestamp" else "addedAt") ?: 0,
            item.number("season")?.toInt(), item.number("episode")?.toInt())
    }

    /** Replaces a single ordered collection within the caller's transaction. */
    private fun writeItems(owner: String, id: String, items: List<PlaylistItem>) {
        items.forEachIndexed { index, item ->
            val media = item.media
            require(media.id.isNotBlank() && media.mediaType.isNotBlank())
            sql.addEntry(owner, id, media.mediaType, media.id, media.title, media.name,
                media.posterPath, media.backdropPath, media.overview, item.season?.toLong(),
                item.episode?.toLong(), item.addedAt, index.toLong())
        }
    }

    /** Rebuilds user lists in order while leaving the history row intact. */
    private fun writePlaylists(owner: String, lists: List<Playlist>) {
        sql.clearUserItems(owner)
        sql.clearPlaylists(owner)
        lists.forEachIndexed { index, list ->
            sql.addPlaylist(owner, list.id, list.name, list.createdAt, index.toLong())
            writeItems(owner, list.id, list.items)
        }
    }

    /** Loads the current ordered collections for just one owner. */
    private fun readLists(owner: String): List<Playlist> = sql.playlists(owner).executeAsList().map { list ->
        Playlist(list.id, list.name, list.created_at, readItems(owner, list.id))
    }

    /** Loads the media entries belonging to one collection only. */
    private fun readItems(owner: String, id: String): List<PlaylistItem> =
        sql.entries(owner, id).executeAsList().map { row ->
            PlaylistItem(Media(row.media_id, row.media_type, row.title, row.name, row.poster,
                row.backdrop, row.overview), row.saved_at, row.season?.toInt(), row.episode?.toInt())
        }

    /** Requires a known owner and reserves the system playlist for watch history. */
    private fun requireOwner(owner: String) {
        require(owner.isNotBlank() && sql.knownProfile(owner).executeAsOneOrNull() != null)
    }

    /** Ensures a default guest profile and installation row exist for standalone databases. */
    private fun ensureStandaloneGuest(owner: String) {
        if (owner != Profile.GUEST_ID) return
        if (sql.knownProfile(owner).executeAsOneOrNull() == null) {
            sql.ensureProfile(Profile.GUEST_ID, Profile.GUEST_ID, null)
        }
        if (sql.settings().executeAsOneOrNull() == null) {
            sql.initialize(Profile.GUEST_ID, "en", "manual", "1.0", 100L)
        }
    }

    /** Creates or replaces a list without losing its position. */
    fun savePlaylist(owner: String, playlist: Playlist) = database.transaction {
        ensureStandaloneGuest(owner)
        requireOwner(owner)
        require(playlist.id.isNotBlank() && !playlist.isSystem && playlist.name.isNotBlank())
        require(playlist.items.size <= 200)
        if (sql.playlistById(owner, playlist.id).executeAsOneOrNull() != null) {
            sql.updatePlaylistMetadata(playlist.name, playlist.createdAt, owner, playlist.id)
            sql.clearItems(owner, playlist.id)
        } else {
            val extent = sql.playlistWriteExtent(owner) { count, max -> count to max }.executeAsOne()
            require(extent.first < 50)
            sql.addPlaylist(owner, playlist.id, playlist.name, playlist.createdAt, extent.second + 1)
        }
        writeItems(owner, playlist.id, playlist.items)
        sql.markPending(owner, "playlists")
    }

    /** Removes a user list and its items together. */
    fun deletePlaylist(owner: String, id: String) = database.transaction {
        requireOwner(owner)
        require(id.isNotBlank() && id != Playlist.HISTORY_ID)
        if (sql.playlistById(owner, id).executeAsOneOrNull() == null) return@transaction
        sql.clearItems(owner, id)
        sql.deletePlaylistById(owner, id)
        sql.markPending(owner, "playlists")
    }

    /** Reads and mutates one active owner's collection in a single database transaction. */
    internal fun mutateActivePlaylist(owner: String, listId: String,
                                     change: (Playlist?) -> Playlist?): CatalogProfile = database.transactionWithResult {
        check(activeId() == owner)
        val snapshot = activeProfile()
        val latest = if (listId == Playlist.HISTORY_ID) snapshot.historyPlaylist("")
            else snapshot.playlists.firstOrNull { it.id == listId }
        val changed = change(latest)
        require(changed == null || changed.id == listId)
        if (changed != latest) {
            if (changed == null) deletePlaylist(owner, listId)
            else if (changed.isSystem) replaceHistory(owner, changed.items.map {
                HistoryEntry(it.media, it.addedAt, it.season, it.episode)
            })
            else savePlaylist(owner, changed)
        }
        activeProfile()
    }

    /** Writes a reordered or cleared history without changing other playlists. */
    fun replaceHistory(owner: String, entries: List<HistoryEntry>) = database.transaction {
        ensureStandaloneGuest(owner)
        requireOwner(owner)
        require(entries.size <= 20)
        val history = Playlist.HISTORY_ID
        if (sql.playlistById(owner, history).executeAsOneOrNull() == null) sql.addPlaylist(owner, history, "", 0, -1)
        sql.clearItems(owner, history)
        writeItems(owner, history, entries.map { PlaylistItem(it.media, it.timestamp, it.season, it.episode) })
        sql.markPending(owner, "history")
    }

    /** Moves the latest viewing to the front, distinguishing movies from series. */
    fun recordWatch(owner: String, entry: HistoryEntry) = database.transaction {
        val existing = readItems(owner, Playlist.HISTORY_ID)
        val remaining = existing.filterNot { it.media.sameTitleAs(entry.media) }.map {
            HistoryEntry(it.media, it.addedAt, it.season, it.episode)
        }
        replaceHistory(owner, (listOf(entry) + remaining).take(20))
    }

    /** Replaces the installation-wide search list, including an explicit clear. */
    fun replaceSearches(queries: List<String>) = database.transaction {
        require(queries.size <= 5 && queries.all { it.trim().length >= 2 })
        writeSearches(queries)
        sql.markPending("", "searches")
    }

    /** Keeps at most five distinct recent searches. */
    fun recordSearch(query: String) = database.transaction {
        val term = query.trim()
        if (term.length < 2) return@transaction
        val old = sql.searches().executeAsList().filterNot { it.equals(term, ignoreCase = true) }
        replaceSearches((listOf(term) + old).take(5))
    }

    /** Writes ordered search records in the current transaction. */
    private fun writeSearches(queries: List<String>) {
        sql.clearSearches()
        queries.forEachIndexed { index, query -> sql.addSearch(index.toLong(), query) }
    }

    /** Produces just the edited collections for the web client. */
    fun exportChanges(): JsonObject = database.transactionWithResult {
        val pending = sql.pending().executeAsList()
        buildJsonObject {
            put("version", 1)
            if (pending.any { it.collection == "searches" }) {
                putJsonArray("searches") { sql.searches().executeAsList().forEach { add(it) } }
            }
            putJsonArray("profiles") {
                for ((owner, rows) in pending.filter { it.owner.isNotEmpty() }.groupBy { it.owner }) {
                    val lists = readLists(owner)
                    addJsonObject {
                        put("id", owner)
                        if (rows.any { it.collection == "history" }) {
                            put("history", encodeItems(lists.first { it.isSystem }, true))
                        }
                        if (rows.any { it.collection == "playlists" }) {
                            putJsonArray("playlists") {
                                for (list in lists.filterNot { it.isSystem }) addJsonObject {
                                    put("id", list.id)
                                    put("name", list.name)
                                    put("createdAt", list.createdAt)
                                    put("items", encodeItems(list, false))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Encodes only the media fields accepted by the existing application. */
    private fun encodeItems(list: Playlist, history: Boolean): JsonArray = buildJsonArray {
        for (item in list.items) addJsonObject {
            val media = item.media
            put("id", media.id)
            put("media_type", media.mediaType)
            put("title", media.title)
            put("name", media.name)
            put("poster_path", media.posterPath)
            put("backdrop_path", media.backdropPath)
            put("overview", media.overview)
            put("season", item.season)
            put("episode", item.episode)
            put(if (history) "timestamp" else "addedAt", item.addedAt)
        }
    }

    /** Ensures [id] exists in `profile`, updates its metadata, and activates it in `installation`. */
    fun switchActiveProfile(id: String, name: String, color: String? = null) = database.transaction {
        require(id.isNotBlank())
        val safeName = name.ifBlank { if (id == Profile.GUEST_ID) "Guest" else id }
        ensureStandaloneGuest(id)
        sql.ensureProfile(id, safeName, color)
        sql.updateProfileMetadata(safeName, color, id)
        sql.initialize(id, "en", "manual", "1.0", 100L)
        sql.updateInstallationSettings(id, null, null, null, null)
    }

    /** Reads only the active owner's collections for the catalog. */
    fun activeProfile(): CatalogProfile = database.transactionWithResult {
        val owner = activeId()
        ensureStandaloneGuest(owner)
        requireOwner(owner)
        val lists = readLists(owner)
        val history = lists.firstOrNull { it.isSystem }?.items.orEmpty().map {
            HistoryEntry(it.media, it.addedAt, it.season, it.episode)
        }
        CatalogProfile(owner, lists.filterNot { it.isSystem }, history, sql.searches().executeAsList())
    }

    /** Rebuilds the library using platform-managed profile settings, without copying credentials. */
    fun library(settingsFor: (String) -> ProfileSettings): IvidsLibrary = database.transactionWithResult {
        val settings = sql.settings().executeAsOne()
        val profiles = sql.profiles().executeAsList().map { profile ->
            val lists = readLists(profile.id)
            val history = lists.firstOrNull { it.isSystem }?.items.orEmpty().map {
                HistoryEntry(it.media, it.addedAt, it.season, it.episode)
            }
            Profile(profile.id, profile.name, profile.color, settingsFor(profile.id),
                lists.filterNot { it.isSystem }, history)
        }
        IvidsLibrary(settings.active_id, GlobalSettings(settings.language, settings.update_mode,
            settings.ui_scale, settings.delay_action.toInt()), profiles, sql.searches().executeAsList())
    }

    /** Imports a legacy set once so removed favorites stay removed after reopening the guide. */
    private fun seedFavorites(owner: String, ids: Set<String>) {
        if (sql.importCount(owner, "favorites").executeAsOneOrNull() != null) return
        ids.forEach { sql.addFavorite(owner, it) }
        check(sql.favorites(owner).executeAsList().toSet() == ids)
        sql.recordImport(owner, "favorites", ids.size.toLong())
    }

    /** Opens the guide with the saved favorites and remembers a successfully parsed Windows list. */
    fun bindGuide(owner: String, guide: LiveGuide, file: String? = null) {
        require(owner.isNotBlank())
        val ids = database.transactionWithResult {
            sql.ensureProfile(owner, owner, null)
            seedFavorites(owner, guide.favorites)
            if (file != null) sql.saveFile(owner, file)
            val ids = sql.favorites(owner).executeAsList().toMutableSet()
            for (channel in guide.channels) {
                if (!channel.id.startsWith("sport_")) continue
                val previous = "live_" + kotlin.math.abs(channel.url.hashCode().toLong()).toString(36)
                if (ids.remove(previous)) {
                    sql.removeFavorite(owner, previous)
                    sql.addFavorite(owner, channel.id)
                    ids.add(channel.id)
                }
            }
            ids
        }
        guide.restoreFavorites(ids)
    }

    /** Saves the desired state, making repeated calls idempotent. */
    fun favorite(owner: String, id: String, enabled: Boolean) {
        if (enabled) sql.addFavorite(owner, id) else sql.removeFavorite(owner, id)
    }

    /** Looks up only the current owner's last local guide. */
    fun lastFile(owner: String): String? = sql.lastFile(owner).executeAsOneOrNull()

    /** Publishes pending changes before closing the driver, including after a retry. */
    fun close() {
        try {
            publish?.invoke(exportChanges())
        } finally {
            driver.close()
        }
    }

    /** Reads a nullable JSON scalar, including numeric legacy identifiers. */
    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.contentOrNull

    /** Rejects incomplete records before their import can be marked complete. */
    private fun JsonObject.required(key: String) = requireNotNull(text(key)?.takeIf { it.isNotBlank() })

    /** Converts stored timestamps and episode numbers from either strings or numbers. */
    private fun JsonObject.number(key: String) = text(key)?.toLong()
}
