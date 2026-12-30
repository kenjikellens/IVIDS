package com.kenjigames.ivids.livetv

/** Indexes legacy sports identities without evaluating the bundled JavaScript. */
class SportsLegacyIds {
    private val entry = Regex("""\bid:\s*'([^']+)'[^{}]*?\burl:\s*'([^']+)'""")

    /** Preserves favorites when the exact original stream is present. */
    fun read(module: String): Map<String, String> = entry.findAll(module)
        .associate { it.groupValues[2] to it.groupValues[1] }
}

/** Applies the existing sports provider's priority and identity to current playlist entries. */
class SportsCatalog(private val legacyIds: Map<String, String>) {
    /** Prioritizes the configured sports playlist without adding a second network request. */
    fun prioritize(sources: List<LiveSource>): List<LiveSource> = sources.map { source ->
        if (source.id != "sports_global") source
        else LiveSource(source.id, source.url, 8, source.category, source.country, source.deferOnLowRam)
    }

    /** Marks all sports entries, including channels whose names contain no genre information. */
    fun classify(source: LiveSource, channel: LiveChannel): LiveChannel {
        if (source.id != "sports_global") return channel
        val id = legacyIds[channel.url] ?: channel.id
        if (channel.isSports && id == channel.id) return channel
        return LiveChannel(id, channel.name, channel.url, channel.logo, channel.group, channel.tvgId,
            channel.headers, channel.fallbackUrls, channel.countries, true, channel.programs)
    }
}
