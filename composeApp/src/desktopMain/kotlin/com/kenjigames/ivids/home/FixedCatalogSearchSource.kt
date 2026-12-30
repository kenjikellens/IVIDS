package com.kenjigames.ivids.home

import kotlinx.serialization.json.*

/** No HTTP client, credentials, dynamic URLs, or external bytes exist in this isolated transport. */
internal class FixedCatalogSearchSource : CatalogResponseSource {
    private val counters = linkedMapOf("movie1" to 0,"tv1" to 0,"movie2" to 0,"tv2" to 0,"details" to 0)
    private var closed = false
    @Synchronized fun counts(): Map<String, Int> = counters.toMap()
    @Synchronized private fun record(key: String) {
        check(!closed && counters.getValue(key) == 0) { "Unexpected repeat or closed fixture" }
        counters[key] = 1
    }
    private fun row(id: Int, name: String, type: String, popularity: Int, adult: Boolean = false) = buildJsonObject {
        put("id",id); put(if(type=="tv") "name" else "title",name); put("popularity",popularity); put("adult",adult)
    }
    override suspend fun response(request: CatalogRequest): JsonElement {
        require(request.query == null)
        if (request.path == "tv/1") {
            require(request.page == null && request.filters == mapOf("append_to_response" to "videos,credits,recommendations"))
            record("details")
            return buildJsonObject {
                put("id",1);put("name","Fixture Series Winner");put("overview","Fixed synthetic catalog detail")
            }
        }
        val type = request.path.removePrefix("discover/")
        require(request.path == "discover/$type" && type in listOf("movie","tv") && request.page in listOf(1,2) && request.filters == mapOf("sort_by" to "popularity.desc"))
        val page = requireNotNull(request.page)
        record("$type$page")
        val rows = if(page==1) listOf(row(98,"Excluded source row",type,100,true)) else if(type=="movie")
            listOf(row(1,"Fixture Film Shared",type,50),row(2,"Fixture Film Tie",type,10)) else
            listOf(row(1,"Fixture Series Winner",type,90),row(3,"Fixture Series Tie",type,10))
        return buildJsonObject { put("total_pages",2);put("results",JsonArray(rows)) }
    }
    @Synchronized override fun close() { closed=true }
}
