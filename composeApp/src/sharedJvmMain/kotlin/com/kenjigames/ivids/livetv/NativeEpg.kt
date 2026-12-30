package com.kenjigames.ivids.livetv

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Downloads public guide feeds on the HTTP worker and closes the socket on cancellation. */
internal interface GuideScheduleTransport {
    suspend fun fetch(url: String): GuideSchedule
    fun close()
}

internal class GuideDownload : GuideScheduleTransport {
    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

    /** Keeps parsing inside the lifetime of the response body. */
    override suspend fun fetch(url: String): GuideSchedule = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            /** Passes the error back to the active guide request. */
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            /** Parses only successful responses and releases all network resources. */
            override fun onResponse(call: Call, response: Response) {
                try {
                    val schedule = response.use {
                        check(it.isSuccessful)
                        val body = checkNotNull(it.body)
                        XmlTvGuide().read(body.byteStream(), System.currentTimeMillis()) { continuation.isActive }
                    }
                    continuation.resume(schedule)
                } catch (failure: Exception) {
                    continuation.resumeWithException(failure)
                }
            }
        })
    }

    /** Cancels pending downloads and releases idle connections when the guide closes. */
    override fun close() {
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
    }
}

/** Owns the schedules for one open Android or Windows guide. */
internal class NativeEpg(private val download: GuideScheduleTransport = GuideDownload()) {
    private val cache = LinkedHashMap<String, Pair<Long, GuideSchedule>>(2, 0.75f, true)
    private val failures = mutableMapOf<String, Long>()
    private val countryCodes = mapOf("nl" to "NL1", "be" to "BE2", "fr" to "FR1", "de" to "DE1",
        "it" to "IT1", "es" to "ES1", "pt" to "PT1", "tr" to "TR1")
    private val daily = "https://raw.githubusercontent.com/acidjesuz/EPGTalk/master"

    /** Resolves the regional XMLTV feeds already used by the bundled EPG manager. */
    private fun feeds(id: String): List<String> {
        val region = id.substringBefore('@').substringAfterLast('.', "")
        val name = when (region) {
            "us", "ca" -> "US_guide"
            "uk" -> "UK_guide"
            "mx", "cl", "ar", "co", "pe", "br" -> "Latino_guide"
            else -> "guide"
        }
        val code = countryCodes[region]
        val primary = code?.let { "https://epgshare01.online/epgshare01/epg_ripper_$it.xml.gz" }
        return listOfNotNull(primary, "$daily/$name.xml.gz")
    }

    /** Tries the next feed if the preferred one failed or lacks the requested channel. */
    suspend fun programs(tvgId: String): EpgLookupResult {
        val id = tvgId.trim().lowercase()
        if (id.isEmpty()) return EpgLookupResult.Unavailable
        var resolvedEmpty = false
        for (url in feeds(id)) {
            val now = System.currentTimeMillis()
            val cached = cache[url]?.takeIf { it.first > now }?.second
            if ((failures[url] ?: 0L) > now) continue
            val schedule = cached ?: try {
                download.fetch(url).also {
                    cache[url] = (System.currentTimeMillis() + 7_200_000L) to it
                    if (cache.size > 2) cache.remove(cache.keys.first())
                    failures.remove(url)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failures[url] = now + 1_800_000L
                continue
            }
            val result = schedule.lookup(id, System.currentTimeMillis())
            if (result is EpgLookupResult.Resolved) {
                if (result.programs.isNotEmpty()) return result
                resolvedEmpty = true
            }
        }
        return if (resolvedEmpty) EpgLookupResult.Resolved(emptyList()) else EpgLookupResult.Unavailable
    }

    /** Clears in-memory data and closes the guide's HTTP owner. */
    fun close() {
        download.close()
        cache.clear()
        failures.clear()
    }
}
