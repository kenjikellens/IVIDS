package com.kenjigames.ivids.livetv

import com.kenjigames.ivids.data.XtreamConfig
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Base64
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.*

class DesktopEpgTest {
    private val now = Instant.parse("2026-10-25T01:30:00Z").toEpochMilli()

    /** Compresses XMLTV data in memory for the streaming reader. */
    private fun gzip(xml: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(xml.encodeToByteArray()) }
        return bytes.toByteArray()
    }

    /** Verifies time zone offsets, ordering, variant IDs and escaped characters. */
    @Test fun schedule() {
        val xml = """<tv>
            <programme channel="TV.be" start="202610250400 +0100" stop="202610250500 +0100"><title>Later</title></programme>
            <programme channel="TV.be" start="20261025020000 +0100" stop="20261025030000 +0100"><title>News &amp; Weather</title></programme>
            <programme channel="TV.be" start="20261024000000 Z" stop="20261024010000 Z"><title>Previous</title></programme>
            <programme channel="TV.be@HD" start="20261025013000" stop="20261025023000"><title>HD</title></programme>
            <programme channel="TV.be" start="invalid" stop="20261025030000 Z"><title>Invalid</title></programme>
        </tv>"""
        val guide = XmlTvGuide().read(gzip(xml).inputStream(), now) { true }
        val programs = guide.programs("tv.BE@SD", now)
        assertEquals(listOf("News & Weather", "Later"), programs.map { it.title })
        assertEquals(0.5f, programs.first().progress)
        assertNull(programs.last().progress)
        assertEquals("HD", guide.programs("tv.be@hd", now).single().title)
        assertTrue(guide.programs("other.be", now).isEmpty())
    }

    /** Accepts a unique punctuation variant and refuses ambiguous aliases. */
    @Test fun channelAliases() {
        val xml = """<tv>
            <programme channel="NPO.1.nl" start="20261025013000" stop="20261025023000"><title>One</title></programme>
            <programme channel="NPO.2.nl" start="20261025013000" stop="20261025023000"><title>Two</title></programme>
            <programme channel="NPO-2.nl" start="20261025013000" stop="20261025023000"><title>Other</title></programme>
        </tv>"""
        val guide = XmlTvGuide().read(gzip(xml).inputStream(), now) { true }
        assertEquals("One", guide.programs("NPO1.nl", now).single().title)
        assertTrue(guide.programs("NPO2.nl", now).isEmpty())
        assertTrue(guide.programs("NPO1.be", now).isEmpty())
    }

    /** Checks cancellation, payload limits and rejection of external entity expansion. */
    @Test fun boundaries() {
        val input = gzip("<tv><programme channel='a.be'/></tv>")
        assertFails { XmlTvGuide().read(input.inputStream(), now) { false } }
        assertFails { GuideInput(input.inputStream(), 3).readBytes() }
        val xml = """<!DOCTYPE tv [<!ENTITY test SYSTEM "file:///unavailable">]>
            <tv><programme channel="tv.be" start="20261025013000" stop="20261025023000"><title>&test;</title></programme></tv>"""
        assertFails { XmlTvGuide().read(gzip(xml).inputStream(), now) { true } }
    }

    @Test fun knownEmptyScheduleIsDistinctFromMissingChannel() {
        val xml = """<tv><channel id="known.be"/><programme channel="expired.be" start="20261024000000 Z" stop="20261024010000 Z"><title>Old</title></programme></tv>"""
        val guide = XmlTvGuide().read(gzip(xml).inputStream(), now) { true }
        assertEquals(EpgLookupResult.Resolved(emptyList()), guide.lookup("known.be", now))
        assertEquals(EpgLookupResult.Resolved(emptyList()), guide.lookup("expired.be", now))
        assertEquals(EpgLookupResult.Unavailable, guide.lookup("unknown.be", now))
    }

    @Test fun allFailedFeedsPreserveUnavailableWhileKnownEmptyResolves() = runBlocking {
        val failed = NativeEpg(object : GuideScheduleTransport {
            override suspend fun fetch(url: String): GuideSchedule = throw IOException("Synthetic unavailable")
            override fun close() = Unit
        })
        try {
            assertEquals(EpgLookupResult.Unavailable, failed.programs("known.be"))
            assertEquals(EpgLookupResult.Unavailable, failed.programs("known.be")) // negative-cache path
        } finally { failed.close() }
        val empty = NativeEpg(object : GuideScheduleTransport {
            override suspend fun fetch(url: String) = GuideSchedule(emptyMap(), setOf("known.be"))
            override fun close() = Unit
        })
        try {
            assertEquals(EpgLookupResult.Resolved(emptyList()), empty.programs("known.be"))
            assertEquals(EpgLookupResult.Unavailable, empty.programs("unknown.be"))
        } finally { empty.close() }
    }

    /** Verifies `guides.json` feed resolution, language-based epgshare01 fallback, and Xtream short EPG parsing. */
    @Test fun guidesMetadataLanguageFallbackAndXtreamShortEpg() { runBlocking {
        val nowSec = System.currentTimeMillis() / 1000L
        val encodedTitle = Base64.getEncoder().encodeToString("Live Match".toByteArray(Charsets.UTF_8))
        val epg = NativeEpg(object : GuideScheduleTransport {
            override suspend fun fetch(url: String): GuideSchedule = GuideSchedule(emptyMap(), emptySet())
            override suspend fun fetchText(url: String): String = when {
                url == "https://iptv-org.github.io/api/guides.json" -> """[
                    {"channel":"NPO1.nl","feed":"HD","lang":"nld"},
                    {"channel":"CustomFeed","feed":"","lang":"fra"},
                    {"channel":"ESPN.us","feed":"","lang":"eng"}
                ]"""
                "action=get_short_epg" in url -> """{
                    "epg_listings": [
                        {"title":"$encodedTitle","start_timestamp":${nowSec - 600},"stop_timestamp":${nowSec + 1200}}
                    ]
                }"""
                else -> ""
            }
            override fun close() = Unit
        })
        try {
            assertEquals(
                listOf(
                    "https://epgshare01.online/epgshare01/epg_ripper_NL1.xml.gz",
                    "https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/guide.xml.gz"
                ),
                epg.feedsFor("NPO1.nl@HD")
            )
            assertEquals(
                listOf(
                    "https://epgshare01.online/epgshare01/epg_ripper_FR1.xml.gz",
                    "https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/guide.xml.gz"
                ),
                epg.feedsFor("CustomFeed")
            )
            assertEquals(
                listOf("https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/US_guide.xml.gz"),
                epg.feedsFor("ESPN.us")
            )
            assertEquals(
                listOf(
                    "https://epgshare01.online/epgshare01/epg_ripper_DE1.xml.gz",
                    "https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/guide.xml.gz"
                ),
                epg.feedsFor("UnknownGermanChannel", languageHint = "deu")
            )
            val xtreamChannel = LiveChannel("xtream_99", "Xtream 99", "https://tv.test/live/u/p/99.m3u8")
            val shortResult = epg.programs(xtreamChannel, XtreamConfig("https://tv.test", "u", "p"))
            val resolved = assertIs<EpgLookupResult.Resolved>(shortResult)
            assertEquals("Live Match", resolved.programs.single().title)
            assertNotNull(resolved.programs.single().progress)
        } finally {
            epg.close()
        }
        Unit
    } }
}
