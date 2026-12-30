package com.kenjigames.ivids.data

/** Canonical SQLite migration statements ensuring legacy databases contain the `live_state` table matching `Library.sq`. */
internal object LiveStateSchemaHelper {
    const val TABLE_NAME = "live_state"
    const val PROFILE_ID_COLUMN = "profile_id"
    const val CREATE_TABLE_SQL =
        "CREATE TABLE IF NOT EXISTS live_state (profile_id TEXT NOT NULL PRIMARY KEY REFERENCES profile(id), category_key TEXT NOT NULL, search_query TEXT NOT NULL, last_channel_id TEXT NOT NULL)"
    const val DROP_TABLE_SQL = "DROP TABLE IF EXISTS live_state"
}
