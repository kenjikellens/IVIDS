package com.kenjigames.ivids.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kenjigames.ivids.db.LibraryDatabase
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.JsonObject
import java.util.Properties
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class DesktopLibrary(private val directory: File = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "ivids")) {
    val sources = DesktopSources(directory)
    internal val storageDirectory: File get() = directory

    /** Opens the per-user SQLite database and consumes a completed Electron transfer. */
    fun open(): LibraryStore {
        check(directory.isDirectory || directory.mkdirs())
        val file = File(directory, "library.db")
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + file.absolutePath,
            Properties().apply { setProperty("foreign_keys", "true") }, schema = LibraryDatabase.Schema)
        driver.execute(
            null,
            "CREATE TABLE IF NOT EXISTS live_state (owner TEXT NOT NULL PRIMARY KEY REFERENCES profile(id) ON DELETE CASCADE, category_key TEXT NOT NULL DEFAULT 'all', search_query TEXT NOT NULL DEFAULT '', last_channel_id TEXT NOT NULL DEFAULT '')",
            0
        )
        val store = LibraryStore(driver, ::publish)
        try {
            val transfer = File(directory, "library-v1.json")
            if (transfer.isFile) {
                val content = transfer.readText()
                store.importLibrary(Json.parseToJsonElement(content).jsonObject)
            }
            return store
        } catch (failure: Exception) {
            store.close()
            throw failure
        }
    }

    /** Replaces the pending handoff atomically so Electron can never read a partial update. */
    private fun publish(changes: JsonObject) {
        val target = File(directory, "library-changes.json")
        val temporary = Files.createTempFile(directory.toPath(), "library-", ".tmp")
        try {
            Files.writeString(temporary, changes.toString())
            Files.move(temporary, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}
