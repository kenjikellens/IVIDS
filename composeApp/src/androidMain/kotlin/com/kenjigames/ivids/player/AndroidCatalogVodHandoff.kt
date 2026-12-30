package com.kenjigames.ivids.player

import android.webkit.WebView
import com.kenjigames.ivids.home.HomeTitle
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import kotlinx.serialization.json.*

/** A route identity and private-owner revision, not a credential or permission to discover streams. */
internal class AndroidCatalogVodRequest private constructor(val revision: Long, val media: VodMediaIdentity) {
    companion object {
        fun create(revision: Long?, title: HomeTitle?, season: Int?, episode: Int?, imdbId: String?): AndroidCatalogVodRequest? {
            val item = title ?: return null
            val id = item.id.toLongOrNull()?.takeIf { it in 1..9007199254740991L } ?: return null
            if (revision == null || revision < 1 || item.type !in listOf("movie", "tv")) return null
            val s = if (item.type == "tv") season ?: 1 else 1
            val e = if (item.type == "tv") episode ?: 1 else 1
            if (s < 0 || e < 1) return null
            return AndroidCatalogVodRequest(revision, VodMediaIdentity(id.toString(), item.type, imdbId.orEmpty(), s, e))
        }
    }
}

/** App-owned route authority. Only the trusted renderer can validate the original protected owner/revision.
 * This is a compatibility handoff, never a grant to fetch from an unverified media provider.
 */
internal fun interface AndroidCatalogVodAuthority {
    fun openCompatibility(request: AndroidCatalogVodRequest, libraryChanges: String?)
}

internal class AndroidCatalogVodHandoff(private val browser: WebView) : AndroidCatalogVodAuthority {
    override fun openCompatibility(request: AndroidCatalogVodRequest, libraryChanges: String?) {
        val url = browser.url ?: return
        if (!url.startsWith("https://appassets.androidplatform.net/assets/main/gui/index.html") ||
            url.substringAfter("index.html", "").let { it.isNotEmpty() && !it.startsWith("?") && !it.startsWith("#") }) return
        val media = buildJsonObject {
            put("id", request.media.tmdbId.toLong())
            put("type", request.media.mediaType)
            if (request.media.mediaType == "tv") {
                put("season", request.media.season)
                put("episode", request.media.episode)
            }
        }
        val transferred = libraryChanges?.let { JsonPrimitive(it) } ?: JsonNull
        browser.evaluateJavascript("window.Router?.openAndroidCatalogVod(${request.revision},$media,$transferred)", null)
    }
}
