package com.kenjigames.ivids.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.kenjigames.ivids.db.LibraryDatabase
import com.kenjigames.ivids.livetv.LiveGuide
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

class AndroidLibrary(private val context: Context) {
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + worker)
    private val store = lazy { open() }

    /** Imports only the transfer returned by the trusted application page. */
    fun importSnapshot(result: String?) {
        if (result == null || result == "null") return
        scope.launch {
            try {
                val json = Json.parseToJsonElement(result).jsonPrimitive.content
                store.value.importLibrary(Json.parseToJsonElement(json).jsonObject)
            } catch (error: Exception) {
                android.util.Log.w("IVIDS", "Library import deferred: " + error.javaClass.simpleName)
            }
        }
    }

    /** Serializes profile reads and changes with transfers and favorites. */
    suspend fun catalog(block: (LibraryStore) -> CatalogProfile): CatalogProfile = scope.async { block(store.value) }.await()

    /** Executes a serialized read or write operation against the underlying SQLite store. */
    suspend fun <T> withStore(block: (LibraryStore) -> T): T = scope.async { block(store.value) }.await()

    /** Records a watched VOD item on the library worker off the UI thread. */
    fun recordWatch(owner: String, entry: HistoryEntry) {
        scope.launch {
            try {
                store.value.recordWatch(owner, entry)
            } catch (error: Exception) {
                android.util.Log.w("IVIDS", "Watch write failed: " + error.javaClass.simpleName)
            }
        }
    }

    /** Saves Live TV guide filter and last played channel state on the serialized library worker. */
    fun saveLiveState(owner: String, state: PersistedLiveState) {
        scope.launch {
            try {
                store.value.saveLiveState(owner, state)
            } catch (error: Exception) {
                android.util.Log.w("IVIDS", "Live state write failed: " + error.javaClass.simpleName)
            }
        }
    }

    /** Loads the last persisted Live TV guide state for [owner] on the library worker. */
    suspend fun loadLiveState(owner: String): PersistedLiveState? =
        scope.async { store.value.loadLiveState(owner) }.await()

    /** Returns an [InstallationSettingsPort] backed by this serialized SQLite worker. */
    fun installationPort(): InstallationSettingsPort = object : InstallationSettingsPort {
        override fun loadGlobal(): GlobalSettings = runBlocking { withStore { it.globalSettings() } }
        override fun saveGlobal(settings: GlobalSettings) {
            scope.launch {
                try {
                    store.value.updateGlobalSettings(settings)
                } catch (error: Exception) {
                    android.util.Log.w("IVIDS", "Global settings write failed: " + error.javaClass.simpleName)
                }
            }
        }
    }

    /** Returns pending edits after all earlier writes have completed. */
    suspend fun changes(): String = scope.async { store.value.exportChanges().toString() }.await()

    /** Records a catalog search on the same worker as profile imports. */
    fun recordSearch(query: String) {
        scope.launch {
            try {
                store.value.recordSearch(query)
            } catch (failure: Exception) {
                android.util.Log.w("IVIDS", "Search write failed: " + failure.javaClass.simpleName)
            }
        }
    }

    /** Serializes guide reads with pending imports and earlier favorite updates. */
    suspend fun bind(owner: String, guide: LiveGuide) {
        scope.async { store.value.bindGuide(owner, guide) }.await()
    }

    /** Processes taps in order off the UI thread and reports failures to the visible guide. */
    fun favorite(owner: String, id: String, enabled: Boolean, onFailure: () -> Unit) {
        scope.launch {
            try {
                store.value.favorite(owner, id, enabled)
            } catch (error: Exception) {
                android.util.Log.w("IVIDS", "Favorite write failed: " + error.javaClass.simpleName)
                withContext(Dispatchers.Main) { onFailure() }
            }
        }
    }

    /** Drains pending writes before closing the driver. */
    fun close() {
        job.invokeOnCompletion { if (store.isInitialized()) store.value.close() }
        job.complete()
    }

    /** Opens the app-private database with the same references as the desktop driver. */
    private fun open(): LibraryStore {
        val driver = AndroidSqliteDriver(LibraryDatabase.Schema, context.applicationContext, "library.db",
            callback = object : AndroidSqliteDriver.Callback(LibraryDatabase.Schema) {
                /** Rejects records referring to an unknown owner or playlist. */
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    super.onConfigure(db)
                    db.setForeignKeyConstraintsEnabled(true)
                }

                /** Ensures new tables exist on installations created before `live_state` was added. */
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS live_state (owner TEXT NOT NULL PRIMARY KEY REFERENCES profile(id) ON DELETE CASCADE, category_key TEXT NOT NULL DEFAULT 'all', search_query TEXT NOT NULL DEFAULT '', last_channel_id TEXT NOT NULL DEFAULT '')"
                    )
                }
            })
        return LibraryStore(driver)
    }
}
