package com.kenjigames.ivids.player

import javafx.scene.media.MediaPlayer

/** One FX-thread playback attempt owns both the decoder and its optional header proxy. */
internal class DesktopMediaAttempt(val request: Long) {
    private val decoder = RetiringResource<MediaPlayer> { it.dispose() }
    private val transport = RetiringResource<StreamProxy> { it.close() }
    var player: MediaPlayer?
        get() = decoder.value
        set(value) { decoder.value = value }
    var proxy: StreamProxy?
        get() = transport.value
        set(value) { transport.value = value }
    var source: StreamSource? = null
    var proof: NativePlaybackWitness.Probe? = null
    var readyReported = false
    var errorReported = false

    /** Attempt both releases even if one fails; never leave an old resource active for a retry. */
    fun release(): Boolean {
        val decoderClosed = decoder.release()
        val proxyClosed = transport.release()
        return decoderClosed && proxyClosed
    }
}
