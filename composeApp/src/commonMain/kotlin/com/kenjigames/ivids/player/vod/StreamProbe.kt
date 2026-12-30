package com.kenjigames.ivids.player.vod

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException

/** Describes the outcome of probing a stream URL before handing it to a native media decoder. */
internal data class StreamProbeResult(
    val ok: Boolean,
    val isHls: Boolean = false,
    val status: Int? = null,
    val retryAfter: String? = null
)

/** Probes stream URLs for paywalls, HTML error pages, rate limits, and HLS manifests. */
internal class StreamProbe(
    private val client: HttpClient = defaultClient(),
    private val ownsClient: Boolean = true
) {
    /** Probes [rawUrl] using a lightweight HEAD/range check for known extensions and a bounded GET when extensionless. */
    suspend fun probe(rawUrl: String, headers: Map<String, String> = emptyMap()): StreamProbeResult {
        val cleanUrl = rawUrl.trim()
        val parsed = runCatching { Url(cleanUrl) }.getOrNull() ?: return StreamProbeResult(ok = false)
        val scheme = parsed.protocol.name.lowercase()
        if ((scheme != "http" && scheme != "https") || parsed.user != null || parsed.password != null) {
            return StreamProbeResult(ok = false)
        }
        val path = parsed.encodedPath
        val knownHls = hlsExtension.containsMatchIn(path)
        val knownVideo = videoExtension.containsMatchIn(path)

        return try {
            if (knownHls || knownVideo) {
                probeKnownExtension(cleanUrl, headers, knownHls)
            } else {
                probeBoundedGet(cleanUrl, headers, rangeHeader = null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            StreamProbeResult(ok = false)
        }
    }

    /** Performs a lightweight HEAD request (falling back to a 512-byte range GET when disallowed) for extensioned URLs. */
    private suspend fun probeKnownExtension(
        url: String,
        headers: Map<String, String>,
        knownHls: Boolean
    ): StreamProbeResult {
        val head = client.head(url) {
            for ((name, value) in headers) header(name, value)
        }
        val status = head.status.value
        if (status in headFallbackStatuses) {
            return probeBoundedGet(url, headers, rangeHeader = "bytes=0-511", knownHls = knownHls)
        }
        val finalUrl = head.headers["X-Final-Url"] ?: head.call.request.url.toString()
        val retryAfter = head.headers[HttpHeaders.RetryAfter]
        val contentType = head.headers[HttpHeaders.ContentType]
        if (!head.status.isSuccess()) {
            return StreamProbeResult(ok = false, status = status, retryAfter = retryAfter)
        }
        evaluateHeaders(status, finalUrl, contentType, retryAfter)?.let { return it }
        return StreamProbeResult(ok = true, isHls = knownHls, status = status)
    }

    /** Issues a bounded HTTP GET (reading at most 512 body bytes) and evaluates headers and payload prefix. */
    private suspend fun probeBoundedGet(
        url: String,
        headers: Map<String, String>,
        rangeHeader: String?,
        knownHls: Boolean = false
    ): StreamProbeResult {
        val response = client.get(url) {
            for ((name, value) in headers) header(name, value)
            if (rangeHeader != null && !headers.keys.any { it.equals(HttpHeaders.Range, ignoreCase = true) }) {
                header(HttpHeaders.Range, rangeHeader)
            }
        }
        val finalUrl = response.headers["X-Final-Url"] ?: response.call.request.url.toString()
        val status = response.status.value
        val retryAfter = response.headers[HttpHeaders.RetryAfter]
        if (!response.status.isSuccess()) {
            return evaluateResponse(status, finalUrl, response.headers[HttpHeaders.ContentType], retryAfter, "")
        }
        val contentType = response.headers[HttpHeaders.ContentType].orEmpty()
        val headerEval = evaluateHeaders(status, finalUrl, contentType, retryAfter)
        if (headerEval != null) return headerEval

        val prefix = readPrefix(response)
        val evaluated = evaluateResponse(status, finalUrl, contentType, retryAfter, prefix)
        return if (knownHls && evaluated.ok && !evaluated.isHls) evaluated.copy(isHls = true) else evaluated
    }

    /** Reads up to 512 UTF-8 bytes from [response] to detect HLS playlists and HTML error pages. */
    private suspend fun readPrefix(response: HttpResponse): String {
        val buffer = ByteArray(512)
        val channel = response.bodyAsChannel()
        val read = channel.readAvailable(buffer, 0, buffer.size).coerceAtLeast(0)
        return buffer.decodeToString(0, read)
    }

    /** Evaluates HTTP metadata and optional body prefix into a [StreamProbeResult]. */
    internal fun evaluateResponse(
        status: Int,
        finalUrl: String,
        contentType: String?,
        retryAfter: String?,
        bodyPrefix: String
    ): StreamProbeResult {
        if (status !in 200..299) {
            return StreamProbeResult(ok = false, status = status, retryAfter = retryAfter)
        }
        evaluateHeaders(status, finalUrl, contentType, retryAfter)?.let { return it }
        val trimmed = bodyPrefix.trimStart()
        val isHls = trimmed.startsWith("#EXTM3U")
        if (!isHls && htmlPrefix.containsMatchIn(trimmed)) {
            return StreamProbeResult(ok = false)
        }
        return StreamProbeResult(ok = true, isHls = isHls, status = status)
    }

    /** Evaluates response headers and final redirect target before reading body bytes. */
    private fun evaluateHeaders(
        status: Int,
        finalUrl: String,
        contentType: String?,
        retryAfter: String?
    ): StreamProbeResult? {
        if (status !in 200..299) {
            return StreamProbeResult(ok = false, status = status, retryAfter = retryAfter)
        }
        if (paywallTarget.containsMatchIn(finalUrl)) {
            return StreamProbeResult(ok = false, status = 402)
        }
        val ct = contentType.orEmpty().lowercase()
        val headerIsHls = ct.contains("mpegurl") || ct.contains("m3u") || hlsTarget.containsMatchIn(finalUrl)
        if (ct.startsWith("text/html") && !headerIsHls) {
            return StreamProbeResult(ok = false)
        }
        return if (headerIsHls) StreamProbeResult(ok = true, isHls = true, status = status) else null
    }

    /** Releases the underlying Ktor client when owned by this probe instance. */
    fun close() {
        if (ownsClient) client.close()
    }

    /** Shared URL classifiers and default client factory for [StreamProbe]. */
    companion object {
        private val headFallbackStatuses = setOf(400, 403, 405, 501)
        private val hlsExtension = Regex("""\.m3u8$""", RegexOption.IGNORE_CASE)
        private val hlsTarget = Regex("""\.m3u8(?:[?#]|$)""", RegexOption.IGNORE_CASE)
        private val videoExtension = Regex("""\.(mp4|m4v|mkv|webm|avi|mov)$""", RegexOption.IGNORE_CASE)
        private val paywallTarget = Regex("""hostingersite\.com|/premium\.mp4""", RegexOption.IGNORE_CASE)
        private val htmlPrefix = Regex("""^<(?:!doctype\s+html|html)\b""", RegexOption.IGNORE_CASE)

        /** Creates the default Ktor OkHttp client configured with a 7-second probe timeout. */
        private fun defaultClient(): HttpClient = HttpClient(OkHttp) {
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000
                requestTimeoutMillis = 7_000
            }
        }
    }
}
