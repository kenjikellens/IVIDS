package com.kenjigames.ivids.player

import com.kenjigames.ivids.data.AppConstants
import com.kenjigames.ivids.data.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmbedUrlBuilderTest {
    @Test
    fun buildsUrlsForAllBuiltInAndCustomServersAndTrailers() {
        val servers = AppConstants.defaultPlayerProviders()
        assertEquals(
            "https://vidlink.pro/movie/550?autoplay=true&autoPlay=true&ds_lang=en",
            EmbedUrlBuilder.buildEmbedUrl("550", "movie", serverId = "vidlink", servers = servers)
        )
        assertEquals(
            "https://vidsrc.to/embed/tv/1399/2/4?autoplay=true&autoPlay=true&ds_lang=en",
            EmbedUrlBuilder.buildEmbedUrl("1399", "tv", season = 2, episode = 4, serverId = "vidsrc_to", servers = servers)
        )
        assertEquals(
            "https://www.2embed.cc/embed/movie/550?autoplay=true&autoPlay=true&ds_lang=en",
            EmbedUrlBuilder.buildEmbedUrl("550", "movie", serverId = "2embed", servers = servers)
        )
        val custom = Source("custom", "Custom", "https://custom.example.com/player/", true)
        assertEquals(
            "https://custom.example.com/player/movie/550?autoplay=true&autoPlay=true&ds_lang=en",
            EmbedUrlBuilder.buildFromSource(custom, "550", "movie")
        )
        assertEquals(
            "https://www.youtube.com/embed/dQw4w9WgXcQ?autoplay=1&enablejsapi=1",
            EmbedUrlBuilder.buildTrailerUrl("dQw4w9WgXcQ")
        )
        assertNull(EmbedUrlBuilder.buildTrailerUrl("invalid"))
    }

    @Test
    fun rejectsUnsafeSchemesCredentialsAndLoopbackHosts() {
        assertTrue(EmbedUrlBuilder.isSafeEmbedUrl("https://vidlink.pro/movie/550"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("javascript:alert(1)"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("file:///etc/passwd"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("https://user:pass@vidlink.pro/movie/550"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("http://localhost:8080/movie/1"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("http://127.0.0.1/movie/1"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("http://10.0.0.5/movie/1"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("http://192.168.1.10/movie/1"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("http://169.254.169.254/latest/meta-data"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("http://[::1]/movie/1"))
        assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("http://metadata.google.internal/"))
    }

    @Test
    fun adHostFilterExemptsOriginHostAndAvoidsSubstringFalsePositives() {
        assertTrue(AdHostFilter.isAdHost("ads.doubleclick.net", "vidlink.pro"))
        assertTrue(AdHostFilter.isAdHost("vidsrc.me", "vidlink.pro"))
        assertFalse(AdHostFilter.isAdHost("vidsrc.me", "vidsrc.me"))
        assertFalse(AdHostFilter.isAdHost("cdn.2embed.cc", "2embed.cc"))
        assertFalse(AdHostFilter.isAdHost("2embed.cc", "www.2embed.cc"))
        assertFalse(AdHostFilter.isAdHost("download.nl", "vidlink.pro"))
    }
}
