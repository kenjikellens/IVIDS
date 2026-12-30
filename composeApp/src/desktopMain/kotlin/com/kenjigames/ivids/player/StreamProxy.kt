package com.kenjigames.ivids.player

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** One loopback endpoint per playback. Only URLs discovered in the stream are exposed. */
internal class StreamProxy(private val source: StreamSource) : AutoCloseable {
    private val origin = source.url.toHttpUrl()
    private val client = OkHttpClient.Builder().followRedirects(false).build()
    private val executor = Executors.newFixedThreadPool(4)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val paths = mutableMapOf<String, HttpUrl>()
    private val urls = mutableMapOf<HttpUrl, String>()
    val url = register(origin)
    @Volatile var lastFailureStatus: Int? = null
        private set
    @Volatile var lastRetryAfter: String? = null
        private set

    init {
        server.executor = executor
        server.createContext("/") { exchange ->
            try {
                serve(exchange)
            } catch (_: Exception) {
                if (exchange.responseCode == -1) exchange.sendResponseHeaders(502, -1)
            } finally {
                exchange.close()
            }
        }
        server.start()
    }

    @Synchronized
    private fun register(target: HttpUrl): String {
        require(sameOrigin(target))
        return urls.getOrPut(target) {
            val suffix = target.encodedPath.substringAfterLast('/').substringAfterLast('.', "")
            val extension = if (suffix.matches(Regex("[a-zA-Z0-9]{1,8}"))) ".$suffix" else ""
            val path = "/${UUID.randomUUID()}$extension"
            paths[path] = target
            "http://127.0.0.1:${server.address.port}$path"
        }
    }

    private fun sameOrigin(target: HttpUrl) =
        target.scheme == origin.scheme && target.host == origin.host && target.port == origin.port

    private fun serve(exchange: HttpExchange) {
        val target = synchronized(this) { paths[exchange.requestURI.rawPath] }
        if (target == null || exchange.requestMethod !in listOf("HEAD", "GET")) {
            exchange.sendResponseHeaders(404, -1)
            return
        }
        fetch(target, exchange).use { response ->
            val headers = exchange.responseHeaders
            val manifest = response.request.url.encodedPath.endsWith(".m3u8", true)
            headers.set("Content-Type", if (manifest) "application/vnd.apple.mpegurl"
                else response.header("Content-Type") ?: "application/octet-stream")
            if (!manifest) {
                for (key in listOf("Content-Range", "Accept-Ranges", "Content-Length")) {
                    response.header(key)?.let { headers.set(key, it) }
                }
            }
            if (exchange.requestMethod == "HEAD" || !response.isSuccessful) {
                if (!response.isSuccessful) {
                    lastFailureStatus = response.code
                    lastRetryAfter = response.header("Retry-After")
                }
                headers.remove("Content-Length")
                exchange.sendResponseHeaders(response.code, -1)
                return
            }
            val body = requireNotNull(response.body)
            if (manifest) {
                val text = body.byteStream().readNBytes(2_000_001)
                require(text.size <= 2_000_000)
                val data = rewrite(text.decodeToString(), response.request.url).encodeToByteArray()
                exchange.sendResponseHeaders(response.code, data.size.toLong())
                exchange.responseBody.write(data)
            } else {
                exchange.sendResponseHeaders(response.code, body.contentLength().coerceAtLeast(0))
                body.byteStream().copyTo(exchange.responseBody)
            }
        }
    }

    private fun fetch(target: HttpUrl, exchange: HttpExchange): Response {
        var url = target
        repeat(6) {
            require(sameOrigin(url))
            val request = Request.Builder().url(url).method(exchange.requestMethod, null)
            source.headers.forEach { (name, value) -> request.header(name, value) }
            exchange.requestHeaders.getFirst("Range")?.let { request.header("Range", it) }
            val response = client.newCall(request.build()).execute()
            if (!response.isRedirect) return response
            response.use { url = requireNotNull(url.resolve(requireNotNull(it.header("Location")))) }
        }
        error("Too many redirects")
    }

    private fun rewrite(text: String, base: HttpUrl): String {
        fun link(path: String) = register(requireNotNull(base.resolve(path)))
        return text.lineSequence().joinToString("\n") { line ->
            when {
                line.isBlank() -> line
                line.startsWith("#") -> uriAttribute.replace(line) { "URI=\"${link(it.groupValues[1])}\"" }
                else -> link(line.trim())
            }
        }
    }

    private val releaseLock = Any()
    private var serverStopped = false
    private var callsCancelled = false
    private var executorStopped = false
    private var connectionsEvicted = false

    /** Each release is independent; a failed action can be retried without repeating successful ones. */
    override fun close() = synchronized(releaseLock) {
        if (!serverStopped) serverStopped = runCatching { server.stop(0) }.isSuccess
        if (!callsCancelled) callsCancelled = runCatching { client.dispatcher.cancelAll() }.isSuccess
        if (!executorStopped) executorStopped = runCatching {
            executor.shutdownNow()
            executor.awaitTermination(500, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        if (!connectionsEvicted) connectionsEvicted = runCatching { client.connectionPool.evictAll() }.isSuccess
        check(serverStopped && callsCancelled && executorStopped && connectionsEvicted && client.dispatcher.runningCallsCount() == 0) { "Stream proxy teardown failed" }
    }

    private companion object {
        val uriAttribute = Regex("URI=\"([^\"]+)\"")
    }
}
