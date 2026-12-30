package com.kenjigames.ivids.livetv

import java.io.FilterInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2

/** Timed XMLTV entry; milliseconds preserve compatibility with older Android versions. */
internal data class Broadcast(val title: String, val start: Long, val end: Long)

/** Matches channel variants and renders a limited upcoming schedule in the local time zone. */
internal class GuideSchedule(private val rows: Map<String, List<Broadcast>>, private val knownIds: Set<String> = rows.keys) {
    private val aliases = knownIds.groupBy(::canonical)

    /** Matches punctuation differences without collapsing distinct countries or variants. */
    private fun canonical(key: String): String {
        val base = key.substringBefore('@')
        val name = base.substringBeforeLast('.').filter { it.isLetterOrDigit() }
        return name + "." + base.substringAfterLast('.', "") + key.removePrefix(base)
    }

    /** Prefers the exact feed variant and never guesses when aliases are ambiguous. */
    fun programs(id: String, now: Long): List<LiveProgram> {
        return (lookup(id, now) as? EpgLookupResult.Resolved)?.programs.orEmpty()
    }

    /** A feed without this channel cannot certify that its schedule is empty. */
    fun lookup(id: String, now: Long): EpgLookupResult {
        val key = id.trim().lowercase()
        val base = key.substringBefore('@')
        val match = aliases[canonical(key)]?.singleOrNull() ?: aliases[canonical(base)]?.singleOrNull()
        val matched = when {
            key in knownIds -> key
            base in knownIds -> base
            else -> match ?: return EpgLookupResult.Unavailable
        }
        val entries = rows[matched].orEmpty()
        val time = SimpleDateFormat("HH:mm", Locale.ROOT)
        return EpgLookupResult.Resolved(entries.filter { it.end > now }.take(6).map { entry ->
            val progress = if (entry.start <= now) (now - entry.start).toFloat() / (entry.end - entry.start) else null
            LiveProgram(entry.title, time.format(Date(entry.start)), time.format(Date(entry.end)), progress)
        })
    }
}

/** Bounds both compressed traffic and inflated XML, including chunked responses. */
internal class GuideInput(input: InputStream, private var remaining: Int) : FilterInputStream(input) {
    /** Enforces the same byte ceiling for individual bytes and buffer reads. */
    override fun read(): Int {
        val byte = super.read()
        if (byte >= 0) require(--remaining >= 0)
        return byte
    }

    /** Reads one byte past the permitted limit at most, to distinguish EOF from overflow. */
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = super.read(buffer, offset, minOf(length, remaining + 1))
        if (count > 0) remaining -= count
        require(remaining >= 0)
        return count
    }
}

/** Shared streaming XMLTV reader hardened to reject document types and external entities. */
internal class XmlTvGuide {
    /** Reads gzip XMLTV and fails closed if the platform cannot supply the DTD callback. */
    fun read(input: InputStream, now: Long, active: () -> Boolean): GuideSchedule {
        val handler = GuideHandler(now, active)
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
        reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        reader.entityResolver = handler
        reader.contentHandler = handler
        reader.errorHandler = handler
        val compressed = GuideInput(input, 16 * 1024 * 1024)
        GuideInput(GZIPInputStream(compressed), 128 * 1024 * 1024).use { xml -> reader.parse(InputSource(xml)) }
        return GuideSchedule(handler.rows, handler.knownIds)
    }
}

/** Retains only the earliest eight upcoming entries per channel, regardless of XML ordering. */
private class GuideHandler(private val now: Long, private val active: () -> Boolean) : DefaultHandler2() {
    val rows = mutableMapOf<String, MutableList<Broadcast>>()
    val knownIds = mutableSetOf<String>()
    private val date = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.ROOT).apply { isLenient = false }
    private val timestamp = Regex("""(\d{12})(\d{2})?\s*([+-]\d{4}|Z)?""")
    private var channel = ""
    private var start: Long? = null
    private var end: Long? = null
    private var inTitle = false
    private val title = StringBuilder()

    /** Converts local XMLTV dates and UTC offsets to epoch milliseconds. */
    private fun time(value: String?): Long? {
        val (minutes, seconds, zone) = timestamp.matchEntire(value?.trim().orEmpty())?.destructured ?: return null
        val offset = if (zone.isEmpty() || zone == "Z") "+0000" else zone
        return runCatching { date.parse(minutes + seconds.ifEmpty { "00" } + " " + offset)?.time }.getOrNull()
    }

    /** Stops parsing all DTDs before entity declarations may be processed. */
    override fun startDTD(name: String?, publicId: String?, systemId: String?) {
        throw SAXException("XMLTV document type is not allowed")
    }

    /** Refuses external entities on platforms using the original SAX resolver. */
    override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
        throw SAXException("XMLTV external entities are not allowed")

    /** Refuses external entities on platforms using the extended SAX resolver. */
    override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?): InputSource =
        throw SAXException("XMLTV external entities are not allowed")

    /** Captures the programme identity, clocks and first title. */
    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
        check(active())
        when (localName.orEmpty().ifEmpty { qName.orEmpty() }) {
            "channel" -> rememberChannel(attributes.getValue("id"))
            "programme" -> {
                channel = attributes.getValue("channel").orEmpty().trim().lowercase()
                start = time(attributes.getValue("start"))
                end = time(attributes.getValue("stop"))
                title.clear()
                inTitle = false
            }
            "title" -> inTitle = channel.isNotEmpty() && title.isEmpty()
        }
    }

    private fun rememberChannel(value: String?) {
        val id = value.orEmpty().trim().lowercase()
        if (id.isNotEmpty() && id.length <= 256) {
            knownIds.add(id)
            require(knownIds.size <= 16_000)
        }
    }

    /** Accepts a bounded title, including escaped characters and CDATA. */
    override fun characters(chars: CharArray, start: Int, length: Int) {
        check(active())
        if (inTitle && title.length < 512) title.append(chars, start, minOf(length, 512 - title.length))
    }

    /** Closes the title and commits complete, upcoming programmes only. */
    override fun endElement(uri: String?, localName: String?, qName: String?) {
        when (localName.orEmpty().ifEmpty { qName.orEmpty() }) {
            "title" -> inTitle = false
            "programme" -> {
                val from = start
                val until = end
                if (channel.isNotEmpty() && channel.length <= 256 && from != null && until != null &&
                    until > from && title.isNotBlank()) {
                    rememberChannel(channel)
                    if (until > now) retain(Broadcast(title.toString().trim(), from, until))
                }
                channel = ""
                inTitle = false
            }
        }
    }

    /** Keeps the earliest entries and limits the number of unique channels. */
    private fun retain(entry: Broadcast) {
        val schedule = rows.getOrPut(channel) { mutableListOf() }
        require(rows.size <= 16_000)
        if (schedule.size < 8 || entry.start < schedule.last().start) {
            schedule.add(entry)
            schedule.sortBy { it.start }
            if (schedule.size > 8) schedule.removeAt(8)
        }
    }
}
