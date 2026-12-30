package com.kenjigames.ivids.livetv

import android.app.ActivityManager
import android.content.Context
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Supplies the Android guide with only the app's bundled curated playlist endpoints. */
internal class AndroidPublicLiveFeed(private val context: Context) {
    private val transport = HttpPlaylistTransport(allowRedirects = false)
    private val repository = LiveRepository(transport)
    private val publication = CuratedGuidePublication()
    private var sources: List<LiveSource>? = null
    private var sports: Map<String, String> = emptyMap()

    /** Keeps explicitly configured provider and low-memory policies on the existing adapter. */
    fun supportsDevice(): Boolean =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == false

    /** Loads app-owned HTTPS endpoints progressively without following unreviewed redirects. */
    suspend fun load(publish: suspend (List<LiveChannel>) -> Unit) {
        val curated = sources ?: withContext(Dispatchers.IO) {
            val catalog = LiveCatalog().read(asset("catalogs/regional-sources.js"))
            require(catalog.isNotEmpty() && catalog.all(::isSupported))
            val ids = SportsLegacyIds().read(asset("providers/sports-provider.js"))
            catalog to ids
        }.let { (catalog, ids) ->
            sports = ids
            catalog.also { sources = it }
        }
        repository.loadWithSports(curated, sports) { rows -> publication.publishIfChanged(rows, publish) }
    }

    /** Releases all route-owned network requests. */
    fun close() = transport.close()

    /** Reads one app-packaged source definition without executing it. */
    private fun asset(path: String): String =
        context.assets.open("main/logic/livetv/$path").bufferedReader().use { it.readText() }

    /** Allows only public catalog hosts already used by the app's bundled source definitions. */
    private fun isSupported(source: LiveSource): Boolean = runCatching {
        val uri = URI(source.url)
        uri.scheme == "https" && uri.host in CatalogHosts && uri.userInfo == null && uri.port == -1 &&
            source.xtream == null
    }.getOrDefault(false)

    private companion object {
        val CatalogHosts = setOf("raw.githubusercontent.com", "iptv-org.github.io")
    }
}
