package com.kenjigames.ivids.player

/** Represents one timed subtitle cue in playback milliseconds. */
data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

/** Parses SRT and WebVTT subtitle documents into normalized [SubtitleCue] lists. */
object SubtitleCueParser {
    private val timingLine = Regex(
        """^\s*((?:\d{1,2}:)?\d{2}:\d{2}[,.]\d{3})\s*-->\s*((?:\d{1,2}:)?\d{2}:\d{2}[,.]\d{3})(?:[ \t].*)?$"""
    )
    private val htmlTag = Regex("""<[^>]+>""")
    private val assTag = Regex("""\{\\[^}]*\}""")

    /** Parses [raw] SRT or WebVTT content into sorted [SubtitleCue] entries. */
    fun parse(raw: String): List<SubtitleCue> {
        val normalized = raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        if (normalized.isBlank()) return emptyList()

        val blocks = normalized.split(Regex("""\n{2,}"""))
        val cues = mutableListOf<SubtitleCue>()
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.dropWhile { it.isBlank() }
            if (lines.isEmpty()) continue
            val first = lines.first().trim()
            if (first.startsWith("WEBVTT", ignoreCase = true) ||
                first.startsWith("NOTE", ignoreCase = true) ||
                first.startsWith("STYLE", ignoreCase = true) ||
                first.startsWith("REGION", ignoreCase = true)
            ) {
                continue
            }
            val timingIndex = lines.indexOfFirst { timingLine.matches(it) }
            if (timingIndex < 0) continue
            val match = timingLine.matchEntire(lines[timingIndex]) ?: continue
            val startMs = parseTimestamp(match.groupValues[1]) ?: continue
            val endMs = parseTimestamp(match.groupValues[2]) ?: continue
            if (endMs <= startMs) continue

            val text = lines.drop(timingIndex + 1)
                .joinToString("\n") { cleanCueLine(it) }
                .trim()
            if (text.isNotEmpty()) {
                cues.add(SubtitleCue(startMs, endMs, text))
            }
        }
        return cues.sortedBy { it.startMs }
    }

    /** Returns all cues active at [positionMs] (`startMs <= positionMs < endMs`). */
    fun activeCues(cues: List<SubtitleCue>, positionMs: Long): List<SubtitleCue> {
        if (cues.isEmpty() || positionMs < 0L) return emptyList()
        return cues.filter { positionMs in it.startMs until it.endMs }
    }

    /** Parses `HH:MM:SS.mmm`, `HH:MM:SS,mmm`, `MM:SS.mmm`, or `MM:SS,mmm` into milliseconds. */
    private fun parseTimestamp(raw: String): Long? {
        val unified = raw.trim().replace(',', '.')
        val parts = unified.split(':')
        val (hours, minutes, secPart) = when (parts.size) {
            3 -> Triple(parts[0].toLongOrNull(), parts[1].toLongOrNull(), parts[2])
            2 -> Triple(0L, parts[0].toLongOrNull(), parts[1])
            else -> return null
        }
        if (hours == null || minutes == null || minutes !in 0..59) return null
        val secPieces = secPart.split('.')
        if (secPieces.size != 2) return null
        val seconds = secPieces[0].toLongOrNull() ?: return null
        val millis = secPieces[1].toLongOrNull() ?: return null
        if (seconds !in 0..59 || millis !in 0..999) return null
        return ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L + millis
    }

    /** Strips inline markup tags while keeping readable cue text intact. */
    private fun cleanCueLine(line: String): String =
        line.replace(assTag, "").replace(htmlTag, "").trim()
}
