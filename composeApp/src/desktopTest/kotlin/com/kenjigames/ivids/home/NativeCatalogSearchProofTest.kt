package com.kenjigames.ivids.home

import java.nio.file.Files
import java.net.Proxy
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class NativeCatalogSearchProofTest {
    @Test fun exactGuestGrantAndEffectiveOfflineProxyRequiredBeforeConstruction() {
        val temp=Files.createTempDirectory("ivids-search-proof").toFile()
        try {
            val dir=temp.resolve("IVIDS-ReleaseProof/scratch/desktop-parity-0123456789abcdef0123456789abcdef");assertTrue(dir.mkdirs())
            val token="a".repeat(64);val session="01234567-89ab-cdef-0123-456789abcdef"
            val env=mutableMapOf("TEMP" to temp.path,"IVIDS_DATA_ROOT" to dir.path,"IVIDS_PARITY_CAPTURE" to "guest-fixture",
                "IVIDS_NATIVE_SEARCH_PROOF" to "fixed-v1","IVIDS_SEARCH_TOKEN" to token,"IVIDS_GUIDE_SESSION" to session,
                "JAVA_TOOL_OPTIONS" to "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1",
                "IVIDS_CATALOG" to """{"account":null,"resume":{"section":"Search","query":""}}""")
            val props=mutableMapOf("https.proxyHost" to "127.0.0.1","https.proxyPort" to "1","http.proxyHost" to "127.0.0.1","http.proxyPort" to "1")
            val offline=Proxy(Proxy.Type.HTTP,InetSocketAddress.createUnresolved("127.0.0.1",1));var proxies=listOf(offline)
            fun decide(args:Array<String> = arrayOf("--catalog"))=NativeSearchLaunchPolicy.decide(args,env::get,props::get){proxies}
            assertEquals(NativeSearchLaunch.Rejected,decide())
            dir.resolve("guest-fixture.marker").writeText("synthetic data only\n")
            dir.resolve("library-v1.json").writeText("""{"activeId":"anon","profiles":[{"id":"anon"}]}""")
            val hash=MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString(""){"%02x".format(it)}
            val grant=dir.resolve("native-search-grant.json");grant.writeText("""{"version":1,"owner":"anon","session":"$session","tokenDigest":"$hash"}""")
            assertEquals(NativeSearchLaunch.Rejected,decide(arrayOf("--live")))
            proxies=listOf(offline,Proxy.NO_PROXY);assertEquals(NativeSearchLaunch.Rejected,decide())
            proxies=listOf(offline);props["https.proxyPort"]="80";assertEquals(NativeSearchLaunch.Rejected,decide());props["https.proxyPort"]="1"
            env["IVIDS_SEARCH_TOKEN"]="b".repeat(64);assertEquals(NativeSearchLaunch.Rejected,decide());env["IVIDS_SEARCH_TOKEN"]=token
            env["IVIDS_NATIVE_LIVE_PROOF"]="accessible-v1";assertEquals(NativeSearchLaunch.Rejected,decide());env.remove("IVIDS_NATIVE_LIVE_PROOF")
            dir.resolve("library-v1.json").writeText("""{"activeId":"anon","profiles":[{"id":"anon"},{"id":"other"}]}""");assertEquals(NativeSearchLaunch.Rejected,decide())
            dir.resolve("library-v1.json").writeText("""{"activeId":"anon","profiles":[{"id":"anon"}]}""")
            assertIs<NativeSearchLaunch.Verified>(decide())
            assertEquals(grant.readText(), dir.resolve("native-search-claim.json").readText())
            assertEquals(NativeSearchLaunch.Rejected,decide())
            env.remove("IVIDS_NATIVE_SEARCH_PROOF");assertEquals(NativeSearchLaunch.Normal,decide())
        } finally {temp.deleteRecursively()}
    }

    @Test fun actualCatalogServiceUsesFixedPagesAndOriginalRankWithoutHttp() { runBlocking {
        val fixed=FixedCatalogSearchSource();val service=CatalogService(fixed,"",false,"","#46d369")
        try {
            val first=service.search("",1,SearchFilters());assertTrue(first.items.isEmpty());assertTrue(first.hasMore)
            val second=service.search("",2,SearchFilters());assertEquals(listOf("tv:1","movie:1","movie:2","tv:3"),second.items.map{"${it.type}:${it.id}"});assertFalse(second.hasMore)
            assertEquals("Fixture Series Winner",service.details(second.items.first()).title.title)
            assertEquals(mapOf("movie1" to 1,"tv1" to 1,"movie2" to 1,"tv2" to 1,"details" to 1),fixed.counts())
            assertFailsWith<IllegalArgumentException>{fixed.response(CatalogRequest("https://example.invalid",1,null,emptyMap()))}
            assertFailsWith<IllegalStateException>{service.search("",2,SearchFilters())}
        } finally {service.close()}
    } }
}
