package com.kenjigames.ivids.player.vod

import com.kenjigames.ivids.data.DebridConfig
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.player.StreamSource
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** Pure contracts for the production common domain; injected in-memory provider never makes a request. */
class VodSourceManagerTest {
    private val a = VodRawCandidate("https://a.invalid/video.mp4", title = "1080p")
    private val b = VodRawCandidate("https://b.invalid/video.mp4", title = "1080p")
    private val c = VodRawCandidate("https://c.invalid/video.mp4", title = "1080p")
    private val d = VodRawCandidate("https://d.invalid/video.mp4", title = "1080p")
    private val embed = Source("existing", "Existing", "https://player.invalid", false)
    private val settings = ProfileSettings(listOf(embed), DebridConfig("https://debrid.invalid", "https://direct.invalid"),
        playerBaseUrl = embed.url)
    private val config = VodConfiguration("owner", settings, false)
    private val media = VodMediaIdentity("7", "tv", "tt7", 0, 2)

    @Test fun exactWebScoresAndStableTypedOrdering() {
        val direct = VodCandidateRanking.direct(listOf(
            VodRawCandidate(a.url, "direct stream", "[FREE] 1080p", "original audio"),
            VodRawCandidate(a.url, "ignored duplicate", "1080p"),
            VodRawCandidate(b.url, title = "720p", description = "turkish"),
            c, d, VodRawCandidate("https://locked.invalid/x.mp4", title = "🔒 unavailable")))
        assertEquals(listOf(0,3,4,2), direct.map { it.originalIndex })
        assertEquals(listOf(415,75,75,-505), direct.map { it.score })
        assertEquals("1080p · 1080p", direct.first().label)
        val debrid = VodCandidateRanking.debrid(listOf(
            VodRawCandidate(a.url, "Preferred", "1080p AAC h264 RD+"),
            VodRawCandidate(name="Other", title="720p", providerReference="opaque"),
            VodRawCandidate(b.url, title="❌ unavailable")))
        assertEquals(listOf(0,1),debrid.map { it.originalIndex })
        assertEquals(listOf(590,35),debrid.map { it.score })
        assertEquals("Preferred 1080p",debrid.first().label)
        assertEquals(12,VodCandidateRanking.debrid(List(13){VodRawCandidate(a.url,title="same")}).size)
    }

    @Test fun defaultCustomTierOrderAndRetryAfter() {
        assertEquals(listOf(VodTier.DirectHttp,VodTier.Debrid,VodTier.Embed),VodTierPolicy.order(emptyList(),false,true))
        assertEquals(listOf(VodTier.Embed,VodTier.DirectHttp,VodTier.Debrid),VodTierPolicy.order(
            listOf("embed_servers","unknown","debrid_backup","direct_http"),true,false))
        var now=1000L
        val policy=VodCooldownPolicy({now}) { if(it=="date")5000L else null }
        assertEquals(3L,policy.record429("Example.invalid","3"))
        now=2500
        assertEquals(2L,policy.remaining("example.invalid"))
        assertEquals(3L,policy.retrySeconds("date"))
        assertEquals(60L,policy.retrySeconds("invalid"))
        now=4000
        assertEquals(0L,policy.remaining("example.invalid"))
    }

    @Test fun directWrapRefreshAndExactManualSelection() { runBlocking {
        var now=0L;var current=true
        val cooldown=VodCooldownPolicy({now});cooldown.record429("a.invalid","2")
        val port=MemoryProvider(listOf(listOf(a,b,c),listOf(a,b,c,d),listOf(a,b,c,d)))
        val resolver=VodResolver(config,media,port,cooldown){current}
        val plan=resolver.resolveInitial()
        assertEquals(listOf(VodTier.DirectHttp),port.lookups)
        val session=VodRetrySession(resolver,plan)
        val first=assertIs<VodNext.Play>(session.start()).attempt
        assertEquals(b.url,first.stream.source.url)
        now=2000
        val second=assertIs<VodNext.Play>(session.failed(first)).attempt;assertEquals(c.url,second.stream.source.url)
        val third=assertIs<VodNext.Play>(session.failed(second)).attempt;assertEquals(a.url,third.stream.source.url)
        val fresh=assertIs<VodNext.Play>(session.failed(third)).attempt;assertEquals(d.url,fresh.stream.source.url)
        val terminal=assertIs<VodNext.Embed>(session.failed(fresh));assertEquals(embed.id,terminal.result.selected?.id)
        assertEquals(listOf(VodTier.DirectHttp,VodTier.DirectHttp,VodTier.DirectHttp),port.lookups)
        val selected=assertIs<VodNext.Play>(session.select(VodTier.DirectHttp,2)).attempt
        assertTrue(selected.manual);assertEquals(c.url,selected.stream.source.url)
        assertEquals(c.url,assertIs<VodNext.ManualFailure>(session.failed(selected,429,"1")).candidate?.raw?.url)
        assertEquals(429,assertIs<VodNext.ManualFailure>(session.select(VodTier.DirectHttp,2)).status)
        current=false
        assertIs<VodNext.Stale>(session.select(VodTier.DirectHttp,0))
        session.close()
    } }

    @Test fun lazyTierUsesOnlyChosenLookupAndRetainsManualChoice() { runBlocking {
        val port = MemoryProvider(listOf(listOf(a,b)), premium = true)
        val embeddedFirst = VodConfiguration("owner", ProfileSettings(listOf(embed),
            DebridConfig("https://debrid.invalid", "https://direct.invalid"), playerBaseUrl = embed.url,
            playbackSourceOrder = listOf("embed_servers","direct_http","debrid_primary"), hasCustomSourceOrder = true), true)
        val resolver = VodResolver(embeddedFirst,media,port,VodCooldownPolicy({0L})){true}
        val session = VodRetrySession(resolver,resolver.resolveInitial())
        assertIs<VodNext.Embed>(session.start())
        assertTrue(port.lookups.isEmpty())
        val first = assertIs<VodNext.Play>(session.triggerTier(VodTier.Debrid)).attempt
        assertEquals(VodTier.Debrid,first.tier)
        assertEquals(listOf(VodTier.Debrid),port.lookups)
        val cached = assertIs<VodNext.Play>(session.triggerTier(VodTier.Debrid)).attempt
        assertEquals(first.index,cached.index)
        assertEquals(listOf(VodTier.Debrid),port.lookups)
        assertIs<VodNext.Stale>(session.failed(first))
        val exact = assertIs<VodNext.Play>(session.select(VodTier.Debrid,1)).attempt
        assertTrue(exact.manual)
        assertEquals(b.url,exact.candidate.raw.url)
        assertIs<VodNext.ManualFailure>(session.failed(exact))
        assertEquals(listOf(VodTier.Debrid),port.lookups)
        session.close()
    } }

    @Test fun ownerChangesDuringThrowCannotCommitFinalEmbed() { runBlocking {
        var current = true
        val port = MemoryProvider(emptyList(), beforeLookup = { current = false; error("offline") })
        val resolver = VodResolver(config,media,port,VodCooldownPolicy({0L})){current}
        assertFailsWith<kotlinx.coroutines.CancellationException> { resolver.resolveInitial() }
    } }

    private class MemoryProvider(private val responses: List<List<VodRawCandidate>>,
        private val premium: Boolean = false, private val beforeLookup: () -> Unit = {}):VodProviderPort {
        val lookups=mutableListOf<VodTier>()
        override suspend fun lookup(tier:VodTier,media:VodMediaIdentity,configuration:VodConfiguration):List<VodRawCandidate> {
            check(tier==VodTier.DirectHttp || premium && tier==VodTier.Debrid)
            beforeLookup();lookups+=tier;return responses.getOrElse(lookups.lastIndex){emptyList()}
        }
        override suspend fun hasDebridCredentials(configuration:VodConfiguration)=premium
        override suspend fun hasDebridPremium(configuration:VodConfiguration)=premium
        override fun canonicalHost(rawUrl:String)=rawUrl.substringAfter("://").substringBefore('/')
        override fun directStream(candidate:VodCandidate,configuration:VodConfiguration)=VodResolvedStream(StreamSource(candidate.raw.url),canonicalHost(candidate.raw.url))
        override suspend fun resolveDebrid(candidate:VodCandidate,configuration:VodConfiguration):VodResolvedStream? =
            if (premium) directStream(candidate,configuration) else null
    }
}
