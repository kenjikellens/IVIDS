package com.kenjigames.ivids.player.vod

/** Pure stable ranking from the existing web providers. Exact raw identity is retained for deduplication. */
internal object VodCandidateRanking {
    private fun matches(pattern: Regex, value: String) = pattern.containsMatchIn(value)
    private val directPaywall = Regex("🔒|paypal|premium streams available|free trial", RegexOption.IGNORE_CASE)
    private val originalAudioOrMulti = Regex("original audio|multilang|english|dutch|nederlands|🌐|🇬🇧|🇺🇸|🇳🇱", RegexOption.IGNORE_CASE)
    private val foreignDub = Regex("türkçe|turkish|audio latino|castellano|hindi|dublado|vf\\b|vostfr|italiano|deutsch|polski|русск|🇹🇷|🇲🇽|🇪🇸|🇮🇳|🇧🇷", RegexOption.IGNORE_CASE)
    private val freeMarker = Regex("\\[free\\]", RegexOption.IGNORE_CASE)
    private val originalAudio = Regex("original audio", RegexOption.IGNORE_CASE)
    private val directPlaybackTag = Regex("all players|vidplay|moviebox|direct stream", RegexOption.IGNORE_CASE)
    private val fullHd = Regex("1080p|fhd", RegexOption.IGNORE_CASE)
    private val hd = Regex("720p|hd", RegexOption.IGNORE_CASE)
    private val freeTrial = Regex("free trial", RegexOption.IGNORE_CASE)
    private val foreignAudio = Regex("audio latino|castellano|hindi|turkish|dubbed", RegexOption.IGNORE_CASE)
    private val progressiveOrHls = Regex("\\.mp4(\\?|$)|\\.m3u8(\\?|$)", RegexOption.IGNORE_CASE)
    private val debridFailure = Regex("❌|no active subscription|invalid.*api|expired", RegexOption.IGNORE_CASE)
    private val cachedBadge = Regex("\\b(RD\\+|TB\\+|AD\\+|PM\\+|⚡)", RegexOption.IGNORE_CASE)
    private val rdDownload = Regex("\\bRD download\\b", RegexOption.IGNORE_CASE)
    private val browserFormat = Regex("\\.mp4\\b|\\.m3u8\\b|webm", RegexOption.IGNORE_CASE)
    private val browserAudio = Regex("\\b(aac|mp3|opus|vorbis|stereo|2\\.0)\\b", RegexOption.IGNORE_CASE)
    private val avc = Regex("\\b(h\\.?264|x264|avc)\\b", RegexOption.IGNORE_CASE)
    private val ultraHd = Regex("2160p|4k|uhd", RegexOption.IGNORE_CASE)
    private val heavyAudio = Regex("dolbyd|ddp?\\s*5\\.1|e?-?ac-?3|\\bdts\\b|truehd|atmos", RegexOption.IGNORE_CASE)
    private val heavyVideo = Regex("remux|dv\\b|dolby\\s*vision|hevc|x265|h\\.265", RegexOption.IGNORE_CASE)
    private val stereoscopic = Regex("\\b(3d|hsbs|hou)\\b", RegexOption.IGNORE_CASE)
    private val quality = Regex("\\b(2160p|4K|1080p|720p|480p)\\b", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("\\s+")
    private val freeBadge = Regex("\\[FREE.*?\\]", RegexOption.IGNORE_CASE)
    private fun combined(row: VodRawCandidate) = "${row.name} ${row.title} ${row.description}"
    private fun clean(value: String) = value.replace(whitespace, " ").trim().take(26)
    private fun http(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)

    fun direct(rows: List<VodRawCandidate>): List<VodCandidate> {
        val seen = HashSet<String>()
        return rows.mapIndexedNotNull { index, row ->
            if (!http(row.url) || row.url in seen) return@mapIndexedNotNull null
            val text = combined(row)
            if (matches(directPaywall, text)) return@mapIndexedNotNull null
            seen.add(row.url)
            val original = matches(originalAudioOrMulti, text)
            val dub = matches(foreignDub, text)
            var score = 0
            if (matches(freeMarker, text)) score += 160
            if (matches(originalAudio, text)) score += 120
            if (matches(directPlaybackTag, text)) score += 60
            if (matches(fullHd, text)) score += 45 else if (matches(hd, text)) score += 35
            if (matches(freeTrial, text)) score -= 80
            if (matches(foreignAudio, text) && !matches(originalAudio, text)) score -= 70
            if (matches(progressiveOrHls, row.url)) score += 30
            if (dub && !original) score -= 500
            val res = quality.find(text)?.value?.let { if (it.equals("4k", true)) "4K" else it.lowercase() }.orEmpty()
            val title = row.title.replace(whitespace, " ").replace(freeBadge, "").trim().take(26)
            val label = when {
                res.isNotEmpty() && title.isNotEmpty() -> "$res · $title"
                res.isNotEmpty() -> "$res · HTTP #${index + 1}"
                title.isNotEmpty() -> title
                else -> "HTTP #${index + 1}"
            }
            VodCandidate(VodTier.DirectHttp, index, label, score, row)
        }.sortedWith(compareByDescending<VodCandidate> { it.score }.thenBy { it.originalIndex })
    }

    fun debrid(rows: List<VodRawCandidate>): List<VodCandidate> = rows.mapIndexedNotNull { index, row ->
        if (row.url.isEmpty() && row.providerReference.isNullOrEmpty()) return@mapIndexedNotNull null
        val text = combined(row)
        if (matches(debridFailure, text)) return@mapIndexedNotNull null
        val full = "${row.url} $text"
        var score = 0
        if (http(row.url)) score += 200
        if (matches(cachedBadge, text)) score += 140
        if (matches(rdDownload, text)) score -= 120
        if (matches(browserFormat, full)) score += 70
        if (matches(browserAudio, full)) score += 75
        if (matches(avc, full)) score += 55
        if (matches(fullHd, text)) score += 50 else if (matches(hd, text)) score += 35 else if (matches(ultraHd, text)) score += 25
        if (matches(heavyAudio, full)) score -= 65
        if (matches(heavyVideo, full)) score -= 50
        if (matches(stereoscopic, full)) score -= 90
        val res = quality.find(text)?.value?.let { if (it.equals("4k", true)) "4K" else it.lowercase() }.orEmpty()
        val name = clean(row.name)
        val label = if (name.isNotEmpty() && res.isNotEmpty() && !name.uppercase().contains(res)) "$name $res"
            else name.ifBlank { "Real-Debrid #${index + 1}" }
        VodCandidate(VodTier.Debrid, index, label, score, row)
    }.sortedWith(compareByDescending<VodCandidate> { it.score }.thenBy { it.originalIndex }).take(12)
}
