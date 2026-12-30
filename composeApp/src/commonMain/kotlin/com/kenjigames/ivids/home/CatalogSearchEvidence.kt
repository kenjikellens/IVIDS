package com.kenjigames.ivids.home

internal data class CatalogSearchEvidence(val search: Boolean, val query: String, val page: Int,
    val loading: Boolean, val failed: Boolean, val more: Boolean, val rows: List<String>,
    val selected: String?, val detailsReady: Boolean, val firstIndex: Int, val firstOffset: Int)
