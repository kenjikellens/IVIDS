package com.kenjigames.ivids.livetv

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Normalizes live stream URLs, rewrites known dead upstream hosts, and resolves anti-hotlinking headers. */
object LiveStreamOptimizer {
    /** Maps a dead upstream URL pattern to its replacement mirror URL. */
    private data class HostOverride(val pattern: Regex, val target: String)

    private val deadHostOverrides = listOf(
        HostOverride(Regex("""tv\.streambox\.fr/canal""", RegexOption.IGNORE_CASE), "http://92.114.85.87:8019/play/a003/index.m3u8"),
        HostOverride(Regex("""145\.239\.5\.177/329/index\.m3u8""", RegexOption.IGNORE_CASE), "http://41.205.93.154/LA-UNE/index.m3u8"),
        HostOverride(Regex("""193\.111\.198\.85:8589/stream/mstv/rtbftipik""", RegexOption.IGNORE_CASE), "http://41.205.93.154/TIPIK/index.m3u8")
    )
    private val tsExtRegex = Regex("""\.ts(\?|$|#)""", RegexOption.IGNORE_CASE)
    private val xtreamPlaylistRegex = Regex("""get\.php|player_api\.php|type=m3u""", RegexOption.IGNORE_CASE)
    private val outputParamRegex = Regex("""([?&])output=[^&]*""", RegexOption.IGNORE_CASE)
    private val rawIpOrAstraRegex = Regex(
        """^https?://\d+\.\d+\.\d+\.\d+|:(?:8008|8080|8880|25461|1935)/|/play/[a-z0-9]+""",
        RegexOption.IGNORE_CASE
    )

    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private const val VLC_USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"

    /** Rewrites known dead public hosts to active mirrors and upgrades legacy MPEG-TS URLs to HLS. */
    fun optimizeUrl(url: String): String {
        if (url.isBlank()) return ""
        var trimmed = url.trim()
        for (override in deadHostOverrides) {
            if (override.pattern.containsMatchIn(trimmed)) {
                trimmed = override.target
                break
            }
        }
        if (tsExtRegex.containsMatchIn(trimmed)) {
            trimmed = tsExtRegex.replace(trimmed, ".m3u8$1")
        }
        return trimmed
    }

    /** Ensures Xtream Codes playlist URLs explicitly request HLS output format. */
    fun optimizePlaylistUrl(url: String): String {
        if (url.isBlank()) return ""
        val trimmed = url.trim()
        if (!xtreamPlaylistRegex.containsMatchIn(trimmed)) return trimmed
        return if (outputParamRegex.containsMatchIn(trimmed)) {
            outputParamRegex.replace(trimmed, "$1output=m3u8")
        } else {
            val delimiter = if ('?' in trimmed) '&' else '?'
            "${trimmed}${delimiter}output=m3u8"
        }
    }

    /** Resolves required anti-hotlinking or VLC User-Agent headers for protected sports, Canal+, and raw IP hosts. */
    fun requiredHeaders(url: String): Map<String, String> {
        if (url.isBlank()) return emptyMap()
        val lower = url.lowercase()
        return when {
            "daddylive" in lower || "dlhd" in lower || "daddyhd" in lower -> mapOf(
                "Referer" to "https://daddylive.mp/",
                "Origin" to "https://daddylive.mp",
                "User-Agent" to DEFAULT_USER_AGENT
            )
            "sportshub" in lower -> mapOf(
                "Referer" to "https://sportshub.stream/",
                "Origin" to "https://sportshub.stream",
                "User-Agent" to DEFAULT_USER_AGENT
            )
            "1stream" in lower -> mapOf(
                "Referer" to "https://1stream.top/",
                "Origin" to "https://1stream.top",
                "User-Agent" to DEFAULT_USER_AGENT
            )
            "canal" in lower || "mycanal" in lower -> mapOf(
                "Referer" to "https://www.canalplus.com/",
                "Origin" to "https://www.canalplus.com",
                "User-Agent" to DEFAULT_USER_AGENT
            )
            rawIpOrAstraRegex.containsMatchIn(lower) -> mapOf("User-Agent" to VLC_USER_AGENT)
            else -> emptyMap()
        }
    }

    /** Normalizes a stream URL by stripping scheme, surrounding whitespace, and trailing slashes. */
    fun normalizeUrl(url: String): String {
        if (url.isBlank()) return ""
        var normalized = url.trim().lowercase()
        if (normalized.startsWith("https://")) normalized = normalized.substring(8)
        else if (normalized.startsWith("http://")) normalized = normalized.substring(7)
        return normalized.trimEnd('/')
    }
}

/** Filters known dead streams using opaque SHA-256 status digests from `broken-channels.json`. */
class BrokenChannelFilter(knownIds: Set<String>) {
    private val known = knownIds.filterTo(HashSet()) { isHealthId(it) }

    /** Reports whether [url] or its optimized equivalent matches a known broken-channel digest. */
    fun isBroken(url: String): Boolean {
        if (known.isEmpty() || url.isBlank()) return false
        val rawKey = LiveStreamOptimizer.normalizeUrl(url)
        if (rawKey.isEmpty()) return false
        if ("ch1_${sha256Hex(rawKey)}" in known) return true
        val optimizedKey = LiveStreamOptimizer.normalizeUrl(LiveStreamOptimizer.optimizeUrl(url))
        return optimizedKey.isNotEmpty() && optimizedKey != rawKey && "ch1_${sha256Hex(optimizedKey)}" in known
    }

    /** Removes channels whose primary URL is present in the broken-channel digest set. */
    fun filter(channels: List<LiveChannel>): List<LiveChannel> =
        if (known.isEmpty()) channels else channels.filterNot { isBroken(it.url) }

    companion object {
        val EMPTY = BrokenChannelFilter(emptySet())
        private val healthIdRegex = Regex("""^ch1_[0-9a-f]{64}$""")
        private val k = intArrayOf(
            0x428a2f98, 0x71374491, -0x4a3f0431, -0x164a245b, 0x3956c25b, 0x59f111f1, -0x6dc07d5c, -0x54e3a12b,
            -0x27f85568, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, -0x7f214e02, -0x6423f959, -0x3e640e8c,
            -0x1b64963f, -0x1041b87a, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
            -0x67c1aeae, -0x57ce3993, -0x4ffcd838, -0x40a68039, -0x391ff40d, -0x2a586eb9, 0x06ca6351, 0x14292967,
            0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, -0x7e3d36d2, -0x6d8dd37b,
            -0x5d40175f, -0x57e599b5, -0x3db47490, -0x3893ae5d, -0x2e6d17e7, -0x2966f9dc, -0x0bf1ca7b, 0x106aa070,
            0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
            0x748f82ee, 0x78a5636f, -0x7b3787ec, -0x7338fdf8, -0x6f410006, -0x5baf9315, -0x41065c09, -0x398e870e
        )
        private val hInit = intArrayOf(
            0x6a09e667, -0x4498517b, 0x3c6ef372, -0x5ab00ac6,
            0x510e527f, -0x64fa9774, 0x1f83d9ab, 0x5be0cd19
        )

        /** Parses a `broken-channels.json` array into a filter, returning [EMPTY] on blank or invalid input. */
        fun fromJson(json: String): BrokenChannelFilter {
            if (json.isBlank()) return EMPTY
            val array = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return EMPTY
            val ids = array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(::isHealthId) }.toSet()
            return if (ids.isEmpty()) EMPTY else BrokenChannelFilter(ids)
        }

        /** Reports whether [id] conforms to the versioned `ch1_<64-hex>` digest format. */
        fun isHealthId(id: String): Boolean = healthIdRegex.matches(id)

        /** Computes the `ch1_` SHA-256 health digest for the normalized [url], or `null` if blank. */
        fun healthId(url: String): String? {
            val normalized = LiveStreamOptimizer.normalizeUrl(url)
            return if (normalized.isEmpty()) null else "ch1_${sha256Hex(normalized)}"
        }

        /** Computes a lowercase hexadecimal SHA-256 digest of the UTF-8 encoding of [input]. */
        private fun sha256Hex(input: String): String {
            val data = input.encodeToByteArray()
            val totalLen = ((data.size + 8) / 64 + 1) * 64
            val padded = ByteArray(totalLen)
            data.copyInto(padded)
            padded[data.size] = 0x80.toByte()
            val bitLen = data.size.toLong() * 8L
            for (i in 0 until 8) {
                padded[totalLen - 1 - i] = ((bitLen ushr (i * 8)) and 0xffL).toByte()
            }
            val h = hInit.copyOf()
            val w = IntArray(64)
            var offset = 0
            while (offset < totalLen) {
                for (i in 0 until 16) {
                    val j = offset + i * 4
                    w[i] = ((padded[j].toInt() and 0xff) shl 24) or
                        ((padded[j + 1].toInt() and 0xff) shl 16) or
                        ((padded[j + 2].toInt() and 0xff) shl 8) or
                        (padded[j + 3].toInt() and 0xff)
                }
                for (i in 16 until 64) {
                    val s0 = (w[i - 15] ushr 7 or (w[i - 15] shl 25)) xor
                        (w[i - 15] ushr 18 or (w[i - 15] shl 14)) xor (w[i - 15] ushr 3)
                    val s1 = (w[i - 2] ushr 17 or (w[i - 2] shl 15)) xor
                        (w[i - 2] ushr 19 or (w[i - 2] shl 13)) xor (w[i - 2] ushr 10)
                    w[i] = w[i - 16] + s0 + w[i - 7] + s1
                }
                var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]
                var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
                for (i in 0 until 64) {
                    val s1 = (e ushr 6 or (e shl 26)) xor (e ushr 11 or (e shl 21)) xor (e ushr 25 or (e shl 7))
                    val ch = (e and f) xor (e.inv() and g)
                    val temp1 = hh + s1 + ch + k[i] + w[i]
                    val s0 = (a ushr 2 or (a shl 30)) xor (a ushr 13 or (a shl 19)) xor (a ushr 22 or (a shl 10))
                    val maj = (a and b) xor (a and c) xor (b and c)
                    val temp2 = s0 + maj
                    hh = g; g = f; f = e; e = d + temp1
                    d = c; c = b; b = a; a = temp1 + temp2
                }
                h[0] += a; h[1] += b; h[2] += c; h[3] += d
                h[4] += e; h[5] += f; h[6] += g; h[7] += hh
                offset += 64
            }
            val hex = StringBuilder(64)
            for (word in h) {
                for (shift in 28 downTo 0 step 4) {
                    hex.append("0123456789abcdef"[(word ushr shift) and 0xf])
                }
            }
            return hex.toString()
        }
    }
}
