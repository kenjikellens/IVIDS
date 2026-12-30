package com.kenjigames.ivids.home

import kotlinx.serialization.json.JsonElement

/** Typed request boundary; credentials belong exclusively to the HTTP implementation. */
internal data class CatalogRequest(val path: String, val page: Int?, val query: String?, val filters: Map<String, String>)

internal interface CatalogResponseSource {
    suspend fun response(request: CatalogRequest): JsonElement
    fun close()
}
