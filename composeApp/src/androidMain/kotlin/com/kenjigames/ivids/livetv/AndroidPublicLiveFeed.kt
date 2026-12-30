package com.kenjigames.ivids.livetv

import android.app.ActivityManager
import android.content.Context
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Supplies the Android Live TV guide with curated regional, sports, and optional personal sources. */
internal class AndroidPublicLiveFeed(private val context: Context) {
    private val publicTransport = HttpPlaylistTransport(allowRedirects = false)
    private val personalTransport = HttpPlaylistTransport(allowRedirects = true)
    private val routingTransport = PlaylistTransport { url ->
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
        if (host in CatalogHosts) publicTransport.fetch(url) else personalTransport.fetch(url)
    }
    private val publication = CuratedGuidePublication()
    private var sources: List<LiveSource>? = null
    private var sportsIds: Map<String, String> = emptyMap()
    private var curatedSports: List<LiveChannel> = emptyList()
    private var brokenFilter: BrokenChannelFilter = BrokenChannelFilter.EMPTY
    private var repository: LiveRepository? = null

    /** Keeps explicitly configured provider and low-memory policies on the existing adapter. */
    fun supportsDevice(): Boolean =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == false

    /** Loads app-owned curated HTTPS endpoints and sports channels without following unreviewed redirects. */
    suspend fun load(publish: suspend (List<LiveChannel>) -> Unit) {
        load(emptyList(), publish)
    }

    /** Loads curated regional/sports sources merged with [personalSources] (custom M3U and Xtream). */
    suspend fun load(personalSources: List<LiveSource>, publish: suspend (List<LiveChannel>) -> Unit) {
        ensureLoadedMetadata()
        val curated = checkNotNull(sources)
        val activeCatalog = if (supportsDevice()) curated else curated.filterNot { it.deferOnLowRam }
        val validPersonal = personalSources.filter(::isValidPersonalSource)
        val combined = validPersonal + activeCatalog
        val repo = repository ?: LiveRepository(routingTransport, brokenFilter = brokenFilter).also { repository = it }
        repo.loadWithSports(combined, sportsIds, curatedSports) { rows ->
            publication.publishIfChanged(rows, publish)
        }
    }

    /** Releases all route-owned network requests. */
    fun close() {
        publicTransport.close()
        personalTransport.close()
    }

    /** Reads and caches bundled catalog, sports channel, legacy ID, and broken-channel assets on IO. */
    private suspend fun ensureLoadedMetadata() {
        if (sources != null) return
        withContext(Dispatchers.IO) {
            val catalog = LiveCatalog().read(asset("catalogs/regional-sources.js"))
            require(catalog.isNotEmpty() && catalog.all(::isSupported))
            val sportsModule = asset("providers/sports-provider.js")
            sportsIds = SportsLegacyIds().read(sportsModule)
            curatedSports = SportsProviderCatalog.parse(sportsModule)
            brokenFilter = runCatching { BrokenChannelFilter.fromJson(asset("broken-channels.json")) }
                .getOrDefault(BrokenChannelFilter.EMPTY)
            sources = catalog
        }
    }

    /** Reads one app-packaged source definition without executing it. */
    private fun asset(path: String): String =
        context.assets.open("main/logic/livetv/$path").bufferedReader().use { it.readText() }

    /** Allows only public catalog hosts already used by the app's bundled source definitions. */
    private fun isSupported(source: LiveSource): Boolean = runCatching {
        val uri = URI(source.url)
        uri.scheme == "https" && uri.host in CatalogHosts && uri.userInfo == null && uri.port == -1 &&
            source.xtream == null
    }.getOrDefault(false)

    /** Validates that a user-configured personal M3U or Xtream source uses an HTTP/HTTPS URL with a host. */
    private fun isValidPersonalSource(source: LiveSource): Boolean = runCatching {
        val uri = URI(source.url)
        (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    private companion object {
        val CatalogHosts = setOf("raw.githubusercontent.com", "iptv-org.github.io")
    }
}
