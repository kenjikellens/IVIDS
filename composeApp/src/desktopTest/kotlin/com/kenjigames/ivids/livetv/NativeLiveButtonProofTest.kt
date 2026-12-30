package com.kenjigames.ivids.livetv

import java.nio.file.Files
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.URI
import kotlin.test.*

class NativeLiveButtonProofTest {
    @Test fun onlyExactNonceGuestGuideAndOfflineControlScopeCanActivateProof() {
        val temp = Files.createTempDirectory("ivids-native-button").toFile()
        try {
            val directory = temp.resolve("IVIDS-ReleaseProof/scratch/desktop-parity-0123456789abcdef0123456789abcdef")
            assertTrue(directory.mkdirs())
            val marker = directory.resolve("guest-fixture.marker")
            val guide = directory.resolve("native-live-guide.json")
            val env = mutableMapOf("TEMP" to temp.path,"IVIDS_DATA_ROOT" to directory.path,
                "IVIDS_NATIVE_LIVE_PROOF" to "accessible-v1","IVIDS_PARITY_CAPTURE" to "guest-fixture",
                "IVIDS_LIVE_FALLBACK_TOKEN" to "a".repeat(64),"IVIDS_LIVE_FALLBACK_PORT" to "12345",
                "IVIDS_GUIDE_SESSION" to "01234567-89ab-cdef-0123-456789abcdef",
                "JAVA_TOOL_OPTIONS" to "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1")
            val properties = mutableMapOf("https.proxyHost" to "127.0.0.1", "https.proxyPort" to "1", "http.proxyHost" to "127.0.0.1", "http.proxyPort" to "1")
            val offline = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1",1))
            var proxies = listOf(offline)
            val select: (URI) -> List<Proxy> = { proxies }
            fun proof() = NativeLiveButtonProof.forFixture(guide.path,env::get,properties::get,select)
            fun decision(args: Array<String> = arrayOf("--live",guide.path)) = NativeLiveButtonProof.decide(args,env::get,properties::get,select)
            assertEquals(NativeLiveLaunch.Rejected,decision())
            assertNull(proof())
            val trace = directory.resolve("native-button-stage.json")
            assertFalse(trace.exists())
            marker.writeText("synthetic data only\n")
            guide.writeText("""{"channels":[{"id":"live_x3zq0w","name":"Fixture Channel","url":"https://fixture.invalid/channel.m3u8","group":"News","tvgId":"","logo":"","headers":{"X-IVIDS-Fixture-Offline":"1"}}],"categoryKey":"genre:news","searchQuery":"Fixture","selected":{"id":"live_x3zq0w","url":"https://fixture.invalid/channel.m3u8"},"selectedIndex":0}""")
            assertTrue(NativeLiveButtonProof.requested(env::get))
            val accepted = assertIs<NativeLiveLaunch.Verified>(decision()).proof
            accepted.previewState(PreviewState.Loading,true)
            accepted.previewState(PreviewState.Loading,true)
            accepted.previewState(PreviewState.Unavailable,true)
            assertEquals("[\"VERIFIED\",\"PREVIEW_LOADING\",\"FALLBACK_PRESENT\",\"PREVIEW_UNAVAILABLE\"]",trace.readText())
            assertEquals(NativeLiveLaunch.Rejected,decision(arrayOf("--catalog")))
            proxies = listOf(Proxy.NO_PROXY)
            assertEquals(NativeLiveLaunch.Rejected,decision())
            proxies = listOf(offline,Proxy.NO_PROXY)
            assertEquals(NativeLiveLaunch.Rejected,decision())
            proxies = listOf(offline)
            properties["https.proxyPort"]="80"
            assertEquals(NativeLiveLaunch.Rejected,decision())
            properties["https.proxyPort"]="1"
            assertEquals("live_x3zq0w",accepted.guide.selected?.id)
            assertEquals("genre:news",accepted.guide.categoryKey)
            assertEquals("Fixture",accepted.guide.searchQuery)
            assertNull(NativeLiveButtonProof.forFixture(marker.path,env::get,properties::get,select))
            env.remove("JAVA_TOOL_OPTIONS")
            assertNull(proof())
            env["JAVA_TOOL_OPTIONS"]="-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1"
            guide.appendText(" ")
            assertNull(proof())
            // Already accepted guide is the immutable verified input, not a path re-read.
            assertEquals("live_x3zq0w",accepted.guide.selected?.id)
            env["IVIDS_NATIVE_LIVE_PROOF"]=""
            assertTrue(NativeLiveButtonProof.requested(env::get))
            assertNull(proof())
            env.remove("IVIDS_NATIVE_LIVE_PROOF")
            assertFalse(NativeLiveButtonProof.requested(env::get))
            assertEquals(NativeLiveLaunch.Normal,decision())
        } finally { temp.deleteRecursively() }
    }
}
