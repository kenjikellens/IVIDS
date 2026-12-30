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

class LiveSource(val id: String, val url: String, val priority: Int,
                 val category: String, val country: String, val deferOnLowRam: Boolean = false,
                 val xtream: XtreamClient? = null)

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

fun interface PlaylistTransport {
    /** Downloads a single playlist or fails the individual request. */
    suspend fun fetch(url: String): String
}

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

class LiveRepository(private val transport: PlaylistTransport, private val reader: M3uReader = M3uReader()) {
    private val lastGood = mutableMapOf<Pair<String, String>, List<LiveChannel>>()
    /** Uses the configured live sports feed and keeps matching legacy favorites selectable. */
    suspend fun loadWithSports(sources: List<LiveSource>, legacyIds: Map<String, String>,
                               publish: suspend (List<LiveChannel>) -> Unit) {
        val sports = SportsCatalog(legacyIds)
        load(sports.prioritize(sources), sports, publish)
    }

    /** Publishes the first usable batch and the complete guide in stable source order. */
    suspend fun load(sources: List<LiveSource>, publish: suspend (List<LiveChannel>) -> Unit) {
        load(sources, null, publish)
    }

    /** Merges providers by priority and publishes on the caller's dispatcher. */
    private suspend fun load(sources: List<LiveSource>, sports: SportsCatalog?,
                             publish: suspend (List<LiveChannel>) -> Unit) {
        val ordered = sources.sortedBy { it.priority }.distinctBy { (it.xtream != null) to it.url }
        lastGood.keys.retainAll(ordered.map { it.id to it.url }.toSet())
        val refreshing = lastGood.isNotEmpty()
        val channels = linkedMapOf<String, LiveChannel>()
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
                for (list in available) for (channel in list) {
                    val previous = channels[channel.url]
                    if (previous == null) channels[channel.url] = channel
                    else channels[channel.url] = merge(previous, channel)
                }
            }
            if (!refreshing && !published && channels.isNotEmpty() && batch.last() !== ordered.last()) {
                publish(channels.values.toList())
                published = true
            }
        }
        check(channels.isNotEmpty())
        publish(channels.values.toList())
    }

    /** Keeps preferred playback data and incorporates sports and regional metadata from duplicates. */
    private fun merge(primary: LiveChannel, other: LiveChannel): LiveChannel {
        val sports = primary.isSports || other.isSports
        val id = if (primary.id.startsWith("live_") && other.id.startsWith("sport_")) other.id else primary.id
        val logo = primary.logo.ifBlank { other.logo }
        val tvgId = primary.tvgId.ifBlank { other.tvgId }
        val group = if (primary.group == "General") other.group else primary.group
        if (primary.countries.containsAll(other.countries) && sports == primary.isSports &&
            id == primary.id && logo == primary.logo && tvgId == primary.tvgId && group == primary.group) return primary
        return LiveChannel(id, primary.name, primary.url, logo, group, tvgId, primary.headers,
            primary.fallbackUrls, primary.countries + other.countries, sports, primary.programs)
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
