package com.kenjigames.ivids.livetv

import kotlin.io.path.createTempFile
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopGuideFileTest {
    @Test
    fun headersFollowOnlyTheirChannel() {
        val file = createTempFile(suffix = ".m3u").toFile()
        try {
            file.writeText("""
                #EXTM3U
                #EXTINF:-1 tvg-id="news.be" group-title="News" http-user-agent="Test",News 1
                #EXTVLCOPT:http-referrer=https://example.test/
                https://example.test/1.m3u8|Origin=https%3A%2F%2Fexample.test
                #EXTINF:-1 group-title="Sports",Sports 1
                https://example.test/2.m3u8
            """.trimIndent())
            val guide = DesktopGuideFile(file).read()
            assertEquals(2, guide.channels.size)
            val first = guide.channels.first()
            assertEquals("news.be", first.tvgId)
            assertEquals("https://example.test/1.m3u8", first.url)
            assertEquals(mapOf("User-Agent" to "Test", "Referer" to "https://example.test/",
                "Origin" to "https://example.test"), first.headers)
            assertEquals(emptyMap(), guide.channels.last().headers)
            guide.selectCategory("sports")
            assertEquals("Sports 1", guide.selected?.name)
        } finally {
            file.delete()
        }
    }
}
