package com.kenjigames.ivids.home

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

internal fun catalogConfig(module: String, name: String): String =
    requireNotNull(Regex("""\b$name\s*[:=]\s*['"]([^'"]+)['"]""").find(module)).groupValues[1]

/** Production HTTP transport, with the original request parameters, timeout and ownership. */
internal class CatalogHttpResponseSource(apiModule: String, language: String, private val includeAdult: Boolean,
                                         constantsModule: String) : CatalogResponseSource {
    private val key = catalogConfig(apiModule, "API_KEY")
    private val base = if (constantsModule.isBlank()) "https://api.themoviedb.org/3" else catalogConfig(constantsModule, "BASE_URL")
    private val locale = if (language == "zh") "zh-CN" else language
    private val client = HttpClient(OkHttp) {
        followRedirects = false
        install(HttpTimeout) { connectTimeoutMillis = 5000; requestTimeoutMillis = 15000 }
    }
    override suspend fun response(request: CatalogRequest): JsonElement {
        val response = client.get("$base/${request.path}") {
            parameter("api_key", key)
            parameter("language", locale)
            request.page?.let { parameter("page", it); parameter("include_adult", includeAdult) }
            request.query?.let { parameter("query", it) }
            for ((key, value) in request.filters) parameter(key, value)
        }
        check(response.status.isSuccess()) { "Catalog HTTP ${response.status.value}" }
        return Json.parseToJsonElement(response.bodyAsText())
    }
    override fun close() = client.close()
}
