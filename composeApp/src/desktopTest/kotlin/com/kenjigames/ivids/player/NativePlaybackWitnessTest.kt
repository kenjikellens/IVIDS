package com.kenjigames.ivids.player

import java.nio.file.Files
import kotlin.test.*

class NativePlaybackWitnessTest {
    @Test fun onlyExactNonceGuestDirectoryAndFixedMediaEnableWitness() {
        val temp = Files.createTempDirectory("ivids-native-witness").toFile()
        try {
            val root = temp.resolve("IVIDS-ReleaseProof/scratch/desktop-parity-0123456789abcdef0123456789abcdef")
            assertTrue(root.mkdirs())
            val env = mutableMapOf("TEMP" to temp.path, "IVIDS_DATA_ROOT" to root.path,
                "IVIDS_NATIVE_PLAYBACK_WITNESS" to "fixed-local-v1", "IVIDS_PARITY_CAPTURE" to "guest-fixture")
            assertNull(NativePlaybackWitness.forFixture(env::get))
            root.resolve("guest-fixture.marker").writeText("synthetic data only\n")
            val witness = assertNotNull(NativePlaybackWitness.forFixture(env::get))
            assertNotNull(witness.begin("http://127.0.0.1:17861/native-proof.m3u8"))
            assertNotNull(witness.begin("http://127.0.0.1:17861/native-proof.mp4"))
            assertNull(witness.begin("https://example.test/real"))
            assertNull(witness.begin("http://127.0.0.1:17861/native-proof.m3u8?secret=value"))
            env.remove("IVIDS_NATIVE_PLAYBACK_WITNESS")
            assertNull(NativePlaybackWitness.forFixture(env::get))
        } finally { temp.deleteRecursively() }
    }
}
