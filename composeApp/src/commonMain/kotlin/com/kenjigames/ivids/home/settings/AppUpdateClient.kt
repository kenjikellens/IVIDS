package com.kenjigames.ivids.home.settings

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** Metadata for one downloadable binary attached to a GitHub release. */
data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

/** Parsed GitHub release descriptor with version tag, changelog body, and binary assets. */
data class AppRelease(
    val tagName: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val publishedAt: String,
    val prerelease: Boolean,
    val assets: List<ReleaseAsset>
)

/** Outcome of checking GitHub Releases against the installed application version. */
sealed interface UpdateCheckResult {
    /** A newer release (and optional platform binary) was found for installation. */
    data class UpdateAvailable(val release: AppRelease, val asset: ReleaseAsset?) : UpdateCheckResult

    /** The installed version is equal to or newer than the latest remote release. */
    data class UpToDate(val latestRelease: AppRelease?) : UpdateCheckResult

    /** Developer-mode catalog containing recent official and pre-release builds. */
    data class DeveloperList(val releases: List<AppRelease>) : UpdateCheckResult

    /** The remote check failed due to a network or HTTP error. */
    data class Error(val message: String) : UpdateCheckResult
}

/** Queries GitHub Releases via Ktor OkHttp and performs semantic version comparison for IVIDS updates. */
class AppUpdateClient private constructor(
    private val client: HttpClient?,
    private val ownsClient: Boolean,
    private val releasesEndpoint: String,
    private val fetcher: suspend (String) -> String
) {
    /** Creates an [AppUpdateClient] backed by Ktor [HttpClient] with OkHttp transport. */
    constructor(
        client: HttpClient = createDefaultClient(),
        ownsClient: Boolean = true,
        releasesEndpoint: String = RELEASES_ENDPOINT
    ) : this(
        client = client,
        ownsClient = ownsClient,
        releasesEndpoint = releasesEndpoint,
        fetcher = { url ->
            val response = client.get(url) {
                header("Accept", "application/vnd.github+json")
                header("User-Agent", "IVIDS-KMP-Updater")
            }
            check(response.status.isSuccess()) { "GitHub API HTTP ${response.status.value}" }
            response.bodyAsText()
        }
    )

    /** Internal constructor allowing deterministic offline transport injection in unit tests. */
    internal constructor(
        releasesEndpoint: String = RELEASES_ENDPOINT,
        fetcher: suspend (String) -> String
    ) : this(
        client = null,
        ownsClient = false,
        releasesEndpoint = releasesEndpoint,
        fetcher = fetcher
    )

    /** Fetches the latest published release from GitHub Releases. */
    suspend fun fetchLatestRelease(): Result<AppRelease> = runCatching {
        val raw = fetcher("$releasesEndpoint/latest")
        val element = Json.parseToJsonElement(raw) as? JsonObject
            ?: error("Unexpected latest release JSON payload")
        parseRelease(element) ?: error("Missing release tag_name")
    }

    /** Fetches recent official and pre-release builds from GitHub Releases for developer mode. */
    suspend fun fetchReleases(limit: Int = 20): Result<List<AppRelease>> = runCatching {
        val raw = fetcher("$releasesEndpoint?per_page=${limit.coerceIn(1, 50)}")
        val array = Json.parseToJsonElement(raw) as? JsonArray
            ?: error("Unexpected releases JSON array")
        array.mapNotNull { (it as? JsonObject)?.let(::parseRelease) }
    }

    /** Checks for updates according to [updateMode], returning developer builds when mode is `advanced`. */
    suspend fun checkForUpdates(
        installedVersion: String,
        updateMode: String,
        platformLabel: String,
        isTv: Boolean = false
    ): UpdateCheckResult {
        if (updateMode.equals("advanced", ignoreCase = true)) {
            return fetchReleases().fold(
                onSuccess = { UpdateCheckResult.DeveloperList(it) },
                onFailure = { UpdateCheckResult.Error(it.message ?: "Failed to fetch releases") }
            )
        }
        return fetchLatestRelease().fold(
            onSuccess = { latest ->
                if (isNewerVersion(installedVersion, latest.tagName)) {
                    UpdateCheckResult.UpdateAvailable(
                        release = latest,
                        asset = selectPlatformAsset(latest, platformLabel, isTv)
                    )
                } else {
                    UpdateCheckResult.UpToDate(latest)
                }
            },
            onFailure = { UpdateCheckResult.Error(it.message ?: "Failed to check for updates") }
        )
    }

    /** Releases the underlying Ktor HTTP client if owned by this [AppUpdateClient]. */
    fun close() {
        if (ownsClient) client?.close()
    }

    companion object {
        const val RELEASES_ENDPOINT = "https://api.github.com/repos/kenjikellens/IVIDS/releases"
        const val REPO_RELEASES_WEB_URL = "https://github.com/kenjikellens/IVIDS/releases"

        /** Builds the default Ktor OkHttp client with GitHub API timeouts. */
        private fun createDefaultClient(): HttpClient = HttpClient(OkHttp) {
            install(HttpTimeout) {
                connectTimeoutMillis = 6000
                requestTimeoutMillis = 15000
            }
        }

        /** Parses a GitHub Release JSON object into an [AppRelease], or returns null when invalid. */
        fun parseRelease(obj: JsonObject): AppRelease? {
            val tag = obj.str("tag_name").orEmpty().trim()
            if (tag.isEmpty()) return null
            val assets = (obj["assets"] as? JsonArray).orEmpty().mapNotNull { item ->
                val assetObj = item as? JsonObject ?: return@mapNotNull null
                val assetName = assetObj.str("name").orEmpty().trim()
                val url = assetObj.str("browser_download_url").orEmpty().trim()
                if (assetName.isEmpty() || url.isEmpty()) null
                else ReleaseAsset(
                    name = assetName,
                    downloadUrl = url,
                    sizeBytes = (assetObj["size"] as? JsonPrimitive)?.longOrNull ?: 0L
                )
            }
            return AppRelease(
                tagName = tag,
                name = obj.str("name")?.takeIf { it.isNotBlank() } ?: tag,
                body = obj.str("body").orEmpty(),
                htmlUrl = obj.str("html_url").orEmpty().ifBlank { "$REPO_RELEASES_WEB_URL/tag/$tag" },
                publishedAt = obj.str("published_at").orEmpty(),
                prerelease = (obj["prerelease"] as? JsonPrimitive)?.booleanOrNull == true,
                assets = assets
            )
        }

        /** Returns true when [candidate] represents a strictly newer semantic version than [installed]. */
        fun isNewerVersion(installed: String, candidate: String): Boolean =
            compareVersions(candidate, installed) > 0

        /** Compares two semantic version strings (`v0.6.18` style), returning positive if [left] > [right]. */
        fun compareVersions(left: String, right: String): Int {
            val a = parseVersion(left) ?: return if (parseVersion(right) == null) 0 else -1
            val b = parseVersion(right) ?: return 1
            val maxLen = maxOf(a.numbers.size, b.numbers.size)
            for (index in 0 until maxLen) {
                val lv = a.numbers.getOrElse(index) { 0 }
                val rv = b.numbers.getOrElse(index) { 0 }
                if (lv != rv) return lv.compareTo(rv)
            }
            return when {
                a.prerelease == b.prerelease -> 0
                a.prerelease == null -> 1
                b.prerelease == null -> -1
                else -> a.prerelease.compareTo(b.prerelease)
            }
        }

        /** Selects the best installer binary from [release] for the current [platformLabel] and [isTv] target. */
        fun selectPlatformAsset(
            release: AppRelease,
            platformLabel: String,
            isTv: Boolean = false
        ): ReleaseAsset? {
            if (platformLabel.equals("Windows", ignoreCase = true)) {
                return release.assets.firstOrNull { it.name.endsWith(".exe", ignoreCase = true) }
            }
            val apks = release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
            if (apks.isEmpty()) return null
            val keyword = if (isTv) "tv" else "mobile"
            return apks.firstOrNull { it.name.contains(keyword, ignoreCase = true) } ?: apks.first()
        }

        /** Parsed semantic version components with optional pre-release qualifier. */
        private data class ParsedVersion(val numbers: List<Int>, val prerelease: String?)

        /** Parses a `vX.Y.Z[-prerelease]` string into numeric segments and an optional pre-release tag. */
        private fun parseVersion(raw: String): ParsedVersion? {
            val trimmed = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
            if (trimmed.isEmpty()) return null
            val dashIndex = trimmed.indexOf('-')
            val core = if (dashIndex >= 0) trimmed.substring(0, dashIndex) else trimmed
            val pre = if (dashIndex >= 0) trimmed.substring(dashIndex + 1).takeIf { it.isNotBlank() } else null
            val segments = core.split('.')
            if (segments.isEmpty()) return null
            val numbers = segments.map { segment -> segment.toIntOrNull() ?: return null }
            return ParsedVersion(numbers, pre)
        }

        /** Reads a string field from a JSON object or returns null when absent. */
        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
