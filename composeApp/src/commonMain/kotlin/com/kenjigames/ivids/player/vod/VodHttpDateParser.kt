package com.kenjigames.ivids.player.vod

/** Parses HTTP-date headers (RFC 1123, RFC 850, and asctime) into UTC epoch milliseconds. */
internal object VodHttpDateParser {
    private val months = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
    )
    private val rfc1123 = Regex(
        """^[A-Za-z]{3},\s+(\d{1,2})\s+([A-Za-z]{3})\s+(\d{4})\s+(\d{2}):(\d{2}):(\d{2})\s+(?:GMT|UTC)$""",
        RegexOption.IGNORE_CASE
    )
    private val rfc850 = Regex(
        """^[A-Za-z]+,\s+(\d{2})-([A-Za-z]{3})-(\d{2})\s+(\d{2}):(\d{2}):(\d{2})\s+(?:GMT|UTC)$""",
        RegexOption.IGNORE_CASE
    )
    private val asctime = Regex(
        """^[A-Za-z]{3}\s+([A-Za-z]{3})\s+(\d{1,2})\s+(\d{2}):(\d{2}):(\d{2})\s+(\d{4})$""",
        RegexOption.IGNORE_CASE
    )

    /** Parses [raw] HTTP-date into UTC epoch milliseconds, or returns `null` when invalid. */
    fun parse(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        rfc1123.matchEntire(text)?.let { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return null
            val month = months[m.groupValues[2].lowercase()] ?: return null
            val year = m.groupValues[3].toIntOrNull() ?: return null
            val hour = m.groupValues[4].toIntOrNull() ?: return null
            val minute = m.groupValues[5].toIntOrNull() ?: return null
            val second = m.groupValues[6].toIntOrNull() ?: return null
            return toEpochMillis(year, month, day, hour, minute, second)
        }
        rfc850.matchEntire(text)?.let { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return null
            val month = months[m.groupValues[2].lowercase()] ?: return null
            val yy = m.groupValues[3].toIntOrNull() ?: return null
            val year = if (yy >= 70) 1900 + yy else 2000 + yy
            val hour = m.groupValues[4].toIntOrNull() ?: return null
            val minute = m.groupValues[5].toIntOrNull() ?: return null
            val second = m.groupValues[6].toIntOrNull() ?: return null
            return toEpochMillis(year, month, day, hour, minute, second)
        }
        asctime.matchEntire(text)?.let { m ->
            val month = months[m.groupValues[1].lowercase()] ?: return null
            val day = m.groupValues[2].toIntOrNull() ?: return null
            val hour = m.groupValues[3].toIntOrNull() ?: return null
            val minute = m.groupValues[4].toIntOrNull() ?: return null
            val second = m.groupValues[5].toIntOrNull() ?: return null
            val year = m.groupValues[6].toIntOrNull() ?: return null
            return toEpochMillis(year, month, day, hour, minute, second)
        }
        return null
    }

    /** Validates calendar bounds and converts UTC components to epoch milliseconds. */
    private fun toEpochMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int
    ): Long? {
        if (year < 1970 || month !in 1..12 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) {
            return null
        }
        if (day !in 1..daysInMonth(year, month)) return null
        val y = if (month <= 2) year - 1 else year
        val era = if (y >= 0) y / 400 else (y - 399) / 400
        val yoe = y - era * 400
        val mPrime = month + if (month > 2) -3 else 9
        val doy = (153 * mPrime + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val days = era * 146097L + doe - 719468L
        return ((days * 86400L) + hour * 3600L + minute * 60L + second) * 1000L
    }

    /** Returns the number of days in [month] for [year] under the Gregorian calendar. */
    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
        else -> 0
    }
}
