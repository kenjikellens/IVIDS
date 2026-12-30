package com.kenjigames.ivids.livetv

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Describes one remote or account-scoped IPTV playlist source. */
class LiveSource(val id: String, val url: String, val priority: Int,
                 val category: String, val country: String, val deferOnLowRam: Boolean = false,
                 val xtream: XtreamClient? = null)

/** Reads the bundled `REGIONAL_CATALOG` JavaScript declaration without evaluating JS. */
class LiveCatalog {
    /** Reads the bundled declaration as data without executing JavaScript. */
    fun read(module: String): List<LiveSource> {
        val array = module.substringAfter("export const REGIONAL_CATALOG = ").trim().removeSuffix(";")
        return Json.parseToJsonElement(array).jsonArray.map { row ->
            val item = row.jsonObject
            LiveSource(item.getValue("id").jsonPrimitive.content, item.getValue("url").jsonPrimitive.content,
                item.getValue("priority").jsonPrimitive.int, item.getValue("category").jsonPrimitive.content,
                item.getValue("country").jsonPrimitive.content, item["deferOnLowRam"]?.jsonPrimitive?.boolean ?: false)
        }
    }
}

/** Fetches raw playlist or API payloads for [LiveRepository]. */
fun interface PlaylistTransport {
    /** Downloads a single playlist or fails the individual request. */
    suspend fun fetch(url: String): String
}

/** Ktor/OkHttp-backed [PlaylistTransport] enforcing strict HTTP scheme and 16 MB payload limits. */
class HttpPlaylistTransport(allowRedirects: Boolean = true) : PlaylistTransport {
    private val limit = 16L * 1024 * 1024
    private val client = HttpClient(OkHttp) {
        followRedirects = allowRedirects
        engine {
            config {
                followRedirects(allowRedirects)
                followSslRedirects(allowRedirects)
            }
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 5000
            requestTimeoutMillis = 12000
        }
    }

    /** Stops reading oversized responses even if the server omits Content-Length. */
    override suspend fun fetch(url: String): String {
        require(url.startsWith("https://", true) || url.startsWith("http://", true))
        return client.prepareGet(url).execute { response ->
            require(response.status.isSuccess() && (response.contentLength() ?: 0) <= limit)
            val bytes = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
            require(bytes.size <= limit)
            bytes.decodeToString()
        }
    }

    /** Releases network resources when the guide load ends. */
    fun close() = client.close()
}

/** Loads, optimizes, filters, deduplicates, and mirror-links channels across Live TV sources. */
class LiveRepository(
    private val transport: PlaylistTransport,
    private val reader: M3uReader = M3uReader(),
    private val brokenFilter: BrokenChannelFilter = BrokenChannelFilter.EMPTY
) {
    private val lastGood = mutableMapOf<Pair<String, String>, List<LiveChannel>>()

    /** Uses the configured live sports feed and keeps matching legacy favorites selectable. */
    suspend fun loadWithSports(sources: List<LiveSource>, legacyIds: Map<String, String>,
                               publish: suspend (List<LiveChannel>) -> Unit) {
        val sports = SportsCatalog(legacyIds)
        load(sports.prioritize(sources), sports, emptyList(), publish)
    }

    /** Loads regional sources together with parsed [curatedSports] channels and legacy sports favorite IDs. */
    suspend fun loadWithSports(
        sources: List<LiveSource>,
        legacyIds: Map<String, String>,
        curatedSports: List<LiveChannel>,
        publish: suspend (List<LiveChannel>) -> Unit
    ) {
        val sports = SportsCatalog(legacyIds)
        load(sports.prioritize(sources), sports, curatedSports, publish)
    }

    /** Publishes the first usable batch and the complete guide in stable source order. */
    suspend fun load(sources: List<LiveSource>, publish: suspend (List<LiveChannel>) -> Unit) {
        load(sources, null, emptyList(), publish)
    }

    /** Cross-links up to four alternate mirror URLs across channels sharing a `tvgId` or `name + country`. */
    fun linkMirrors(channels: List<LiveChannel>): List<LiveChannel> {
        if (channels.size <= 1) return channels
        val groups = linkedMapOf<String, MutableList<LiveChannel>>()
        for (channel in channels) {
            val key = if (channel.tvgId.isNotBlank()) {
                "tvg:${channel.tvgId.lowercase()}"
            } else {
                "name:${channel.countries.firstOrNull() ?: "global"}:${channel.name.lowercase()}"
            }
            groups.getOrPut(key) { mutableListOf() }.add(channel)
        }
        val updatedFallbacks = IdentityHashMapCompat<LiveChannel, List<String>>()
        for (group in groups.values) {
            if (group.size <= 1) continue
            val allUrls = group.mapNotNull { it.url.takeIf(String::isNotBlank) }
            for (channel in group) {
                val merged = channel.fallbackUrls.toMutableList()
                for (candidate in allUrls) {
                    if (candidate != channel.url && candidate !in merged && merged.size < 4) {
                        merged.add(candidate)
                    }
                }
                if (merged.size != channel.fallbackUrls.size) {
                    updatedFallbacks[channel] = merged
                }
            }
        }
        if (updatedFallbacks.isEmpty()) return channels
        return channels.map { channel ->
            val merged = updatedFallbacks[channel] ?: return@map channel
            LiveChannel(
                channel.id, channel.name, channel.url, channel.logo, channel.group, channel.tvgId,
                channel.headers, merged, channel.countries, channel.isSports, channel.programs, channel.groupTags
            )
        }
    }

    /** Merges providers by priority, applies stream optimization/filtering, and publishes on the caller's dispatcher. */
    private suspend fun load(
        sources: List<LiveSource>,
        sports: SportsCatalog?,
        curatedSports: List<LiveChannel>,
        publish: suspend (List<LiveChannel>) -> Unit
    ) {
        val ordered = sources.sortedBy { it.priority }.distinctBy { (it.xtream != null) to it.url }
        lastGood.keys.retainAll(ordered.map { it.id to it.url }.toSet())
        val refreshing = lastGood.isNotEmpty()
        val channels = linkedMapOf<String, LiveChannel>()
        withContext(Dispatchers.Default) {
            ingestChannels(curatedSports, channels)
        }
        var published = false
        for (batch in ordered.chunked(4)) {
            val rows = coroutineScope {
                batch.map { source -> async(Dispatchers.Default) { read(source, sports) } }.awaitAll()
            }
            val available = rows.mapIndexed { index, list ->
                val source = batch[index]
                val key = source.id to source.url
                if (source.xtream != null) list
                else {
                    if (list.isNotEmpty()) lastGood[key] = list
                    lastGood[key].orEmpty()
                }
            }
            withContext(Dispatchers.Default) {
                for (list in available) ingestChannels(list, channels)
            }
            if (!refreshing && !published && channels.isNotEmpty() && batch.last() !== ordered.last()) {
                publish(linkMirrors(channels.values.toList()))
                published = true
            }
        }
        check(channels.isNotEmpty())
        publish(linkMirrors(channels.values.toList()))
    }

    /** Applies stream optimization, broken-channel filtering, and URL-normalized deduplication into [target]. */
    private fun ingestChannels(list: List<LiveChannel>, target: MutableMap<String, LiveChannel>) {
        for (raw in list) {
            val optimized = optimizeChannel(raw) ?: continue
            val normalizedKey = LiveStreamOptimizer.normalizeUrl(optimized.url).ifEmpty { optimized.url }
            val previous = target[normalizedKey]
            target[normalizedKey] = if (previous == null) optimized else merge(previous, optimized)
        }
    }

    /** Rewrites dead upstream hosts, injects anti-hotlinking headers, and rejects broken channels. */
    private fun optimizeChannel(channel: LiveChannel): LiveChannel? {
        val rawUrl = channel.url.trim()
        if (rawUrl.isEmpty()) return null
        val optimizedUrl = LiveStreamOptimizer.optimizeUrl(rawUrl).ifBlank { rawUrl }
        if (brokenFilter.isBroken(rawUrl) || brokenFilter.isBroken(optimizedUrl)) return null
        val required = LiveStreamOptimizer.requiredHeaders(optimizedUrl)
        val mergedHeaders = if (required.isEmpty()) channel.headers else required + channel.headers
        val fallbacks = if (optimizedUrl != rawUrl && rawUrl !in channel.fallbackUrls) {
            channel.fallbackUrls + rawUrl
        } else {
            channel.fallbackUrls
        }
        if (optimizedUrl == channel.url && mergedHeaders == channel.headers && fallbacks === channel.fallbackUrls) {
            return channel
        }
        return LiveChannel(
            channel.id, channel.name, optimizedUrl, channel.logo, channel.group, channel.tvgId,
            mergedHeaders, fallbacks, channel.countries, channel.isSports, channel.programs, channel.groupTags
        )
    }

    /** Keeps preferred playback data and incorporates sports and regional metadata from duplicates. */
    private fun merge(primary: LiveChannel, other: LiveChannel): LiveChannel {
        val sports = primary.isSports || other.isSports
        val id = if (primary.id.startsWith("live_") && other.id.startsWith("sport_")) other.id else primary.id
        val logo = primary.logo.ifBlank { other.logo }
        val tvgId = primary.tvgId.ifBlank { other.tvgId }
        val group = if (primary.group == "General") other.group else primary.group
        val mergedTags = if (other.groupTags.isEmpty() || primary.groupTags.containsAll(other.groupTags)) {
            primary.groupTags
        } else {
            (primary.groupTags + other.groupTags).distinct()
        }
        if (primary.countries.containsAll(other.countries) && sports == primary.isSports &&
            id == primary.id && logo == primary.logo && tvgId == primary.tvgId &&
            group == primary.group && mergedTags === primary.groupTags) return primary
        return LiveChannel(id, primary.name, primary.url, logo, group, tvgId, primary.headers,
            primary.fallbackUrls, primary.countries + other.countries, sports, primary.programs, mergedTags)
    }

    /** Isolates a failed provider while propagating screen and profile cancellation. */
    private suspend fun read(source: LiveSource, sports: SportsCatalog?): List<LiveChannel> = try {
        val channels = source.xtream?.channels(transport)
            ?: reader.read(transport.fetch(source.url).lineSequence(), source)
        if (sports == null || source.id != "sports_global") channels
        else channels.map { sports.classify(source, it) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }
}

/** Lightweight multiplatform identity-keyed map backed by object identity comparison. */
private class IdentityHashMapCompat<K : Any, V> {
    private val entries = mutableListOf<Pair<K, V>>()

    /** Stores [value] for the exact instance [key]. */
    operator fun set(key: K, value: V) {
        val idx = entries.indexOfFirst { it.first === key }
        if (idx >= 0) entries[idx] = key to value else entries.add(key to value)
    }

    /** Returns the stored value for the exact instance [key], or `null` if absent. */
    operator fun get(key: K): V? = entries.firstOrNull { it.first === key }?.second

    /** Reports whether no entries have been recorded. */
    fun isEmpty(): Boolean = entries.isEmpty()
}
