package com.kenjigames.ivids.livetv

/** Reads the old channel identities without executing the bundled JavaScript. */
class DesktopSportIds {
    /** Indexes only exact stream matches for compatibility with existing favorites. */
    fun read(): Map<String, String> {
        val resource = javaClass.getResourceAsStream("/sports-provider.js") ?: return emptyMap()
        val module = resource.bufferedReader().use { it.readText() }
        return SportsLegacyIds().read(module)
    }
}
