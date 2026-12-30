package com.kenjigames.ivids.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withTimeoutOrNull
import javafx.application.Platform
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.layout.StackPane
import javafx.scene.media.Media
import javafx.scene.media.MediaPlayer
import javafx.scene.media.MediaView
import javafx.scene.paint.Color
import javafx.util.Duration
import javax.swing.SwingUtilities

/** JavaFX Windows engine. Public operations are issued on Swing; decoder ownership stays on FX. */
internal class DesktopVideoEngine(
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit,
    private val muted: Boolean = false,
    private val initializationStage: ((DesktopFxStage) -> Unit)? = null
) : VideoEngine {
    @Volatile private var surfaceAttached = false
    private val initialization = DesktopEngineInitialization<JFXPanel>()
    var panel by mutableStateOf<JFXPanel?>(null)
        private set
    private fun stage(value: DesktopFxStage) { initializationStage?.invoke(value) }
    private val gate = DesktopPlaybackRequestGate()
    private val closeReceipt = DesktopCloseReceipt()
    private val witness = NativePlaybackWitness.forFixture()
    private lateinit var view: MediaView
    private var indicator: DesktopLoadingIndicator? = null
    private var attempt: DesktopMediaAttempt? = null
    @Volatile private var activeGeneration = -1L
    @Volatile private var position = 0L
    @Volatile private var duration = 0L
    @Volatile private var playing = false
    private var retiringAttempt: DesktopMediaAttempt? = null
    @Volatile private var startDenied = false

    /** Begin once, outside Compose apply; FX startup and Swing allocation have separate ownership. */
    internal suspend fun initialize(): Boolean {
        if (initialization.begin()) DesktopFxRuntime.start().whenComplete { ready, error ->
            if (error != null || ready != true) {
                stage(DesktopFxStage.RUNTIME_FAILED); initialization.fail()
            } else {
                stage(DesktopFxStage.RUNTIME_READY)
                SwingUtilities.invokeLater { allocateSurface() }
            }
        }
        while (!initialization.result.isCompleted) {
            val remaining = initialization.remainingMs()
            if (remaining <= 0L) break
            withTimeoutOrNull(remaining) { initialization.result.await() }
        }
        if (initialization.expireBudget()) stage(DesktopFxStage.WAIT_TIMEOUT)
        return initialization.isReady()
    }

    private fun allocateSurface() {
        check(SwingUtilities.isEventDispatchThread())
        if (!initialization.claimAllocation()) return
        val allocated = try { JFXPanel() }
        catch (_: Exception) { stage(DesktopFxStage.PANEL_FAILED); null }
        catch (_: LinkageError) { stage(DesktopFxStage.PANEL_FAILED); null }
        if (!initialization.allocated(allocated) || allocated == null) return
        stage(DesktopFxStage.PANEL_ALLOCATED)
        try {
            allocated.background = java.awt.Color.BLACK
            allocated.isOpaque = true
            allocated.addHierarchyListener { surfaceAttached = allocated.isShowing }
            Platform.runLater {
                if (!initialization.canConfigure()) return@runLater
                try {
                    view = MediaView()
                    val root = StackPane(view).apply { style = "-fx-background-color: black;" }
                    view.isPreserveRatio = true
                    view.fitWidthProperty().bind(root.widthProperty())
                    view.fitHeightProperty().bind(root.heightProperty())
                    if (muted) DesktopLoadingIndicator().also { indicator = it; root.children.add(it.node) }
                    allocated.scene = Scene(root, Color.BLACK)
                    SwingUtilities.invokeLater {
                        if (initialization.publishReady { panel = allocated }) stage(DesktopFxStage.SCENE_READY)
                        else if (initialization.didPublicationFail()) {
                            runCatching { if (panel === allocated) panel = null }
                            stage(DesktopFxStage.SCENE_FAILED)
                        } else if (initialization.didTimeOut()) {
                            runCatching { if (panel === allocated) panel = null }
                            stage(DesktopFxStage.WAIT_TIMEOUT)
                        }
                    }
                } catch (_: Exception) { stage(DesktopFxStage.SCENE_FAILED); initialization.fail() }
                catch (_: LinkageError) { stage(DesktopFxStage.SCENE_FAILED); initialization.fail() }
            }
        } catch (_: Exception) { stage(DesktopFxStage.SCENE_FAILED); initialization.fail() }
        catch (_: LinkageError) { stage(DesktopFxStage.SCENE_FAILED); initialization.fail() }
    }

    /** Dark loading display inside the mounted JavaFX preview surface; VOD never uses it. */
    internal fun previewLoading(loading: Boolean) {
        if (muted && initialization.isReady()) Platform.runLater { indicator?.show(loading) }
    }

    override fun play(source: StreamSource) {
        if (gate.capture() == null) return
        val request = gate.next()
        if (!initialization.isReady()) { report(request) { onError("EngineUnavailable") }; return }
        Platform.runLater {
            if (!gate.current(request)) return@runLater
            if (startDenied || !disposeAttempt()) {
                report(request) { onError("TeardownFailed") }
                return@runLater
            }
            val active = DesktopMediaAttempt(request)
            attempt = active
            active.proof = witness?.begin(source.url)
            try {
                if (source.headers.isNotEmpty()) active.proxy = StreamProxy(source)
                val media = Media(active.proxy?.url ?: source.url)
                media.setOnError { fail(active, media.error?.type?.name ?: "MediaError") }
                if (media.error != null) { fail(active, media.error.type.name); disposeAttempt(); return@runLater }
                val current = MediaPlayer(media)
                active.player = current
                current.isMute = muted
                view.mediaPlayer = current
                activeGeneration = request
                current.currentTimeProperty().addListener { _, _, time ->
                    if (isActive(active)) {
                        position = time.millis()
                        active.proof?.observe(view, media, position, playing, surfaceAttached)
                    }
                }
                current.totalDurationProperty().addListener { _, _, time ->
                    if (isActive(active)) duration = time.millis()
                }
                current.statusProperty().addListener { _, _, status ->
                    if (isActive(active)) playing = status == MediaPlayer.Status.PLAYING
                }
                current.setOnEndOfMedia { if (isActive(active)) playing = false }
                current.setOnReady { ready(active, current) }
                current.setOnError { fail(active, current.error?.type?.name ?: "PlayerError") }
                current.setOnHalted { fail(active, current.error?.type?.name ?: "PlaybackHalted") }
                if (current.error != null || media.error != null) {
                    fail(active, current.error?.type?.name ?: media.error?.type?.name ?: "MediaError")
                    disposeAttempt()
                    return@runLater
                }
                if (current.status == MediaPlayer.Status.READY || current.status == MediaPlayer.Status.PLAYING) ready(active, current)
                current.play()
            } catch (error: Exception) {
                fail(active, error.javaClass.simpleName)
                disposeAttempt()
            }
        }
    }

    private fun isActive(active: DesktopMediaAttempt) = attempt === active && gate.current(active.request)

    private fun ready(active: DesktopMediaAttempt, player: MediaPlayer) {
        if (isActive(active) && !active.readyReported && !active.errorReported) {
            active.readyReported = true
            duration = player.totalDuration.millis()
            report(active.request, onReady)
        }
    }

    private fun fail(active: DesktopMediaAttempt, reason: String) {
        if (!isActive(active) || active.errorReported) return
        active.errorReported = true
        active.proof?.failed(reason)
        playing = false
        report(active.request) { onError(reason) }
    }

    private fun report(request: Long, callback: () -> Unit) {
        SwingUtilities.invokeLater { if (gate.current(request)) callback() }
    }

    /** A queued control action must not accidentally apply to a newer stream. */
    private fun control(action: (MediaPlayer) -> Unit) {
        val request = gate.capture() ?: return
        if (!initialization.isReady()) return
        Platform.runLater {
            val active = attempt ?: return@runLater
            if (active.request == request && isActive(active)) active.player?.let(action)
        }
    }

    override fun pause() = control { it.pause() }
    override fun resume() = control { current ->
        if (duration > 0 && position >= duration) current.seek(Duration.ZERO)
        current.play()
    }
    override fun seekTo(positionMs: Long) = control { current ->
        val limit = if (duration > 0) duration else Long.MAX_VALUE
        current.seek(Duration.millis(positionMs.coerceIn(0L, limit).toDouble()))
    }
    override fun positionMs(): Long = if (gate.current(activeGeneration)) position else 0L
    override fun durationMs(): Long = if (gate.current(activeGeneration)) duration else 0L
    override val isPlaying: Boolean get() = gate.current(activeGeneration) && playing

    private fun Duration.millis(): Long =
        if (isUnknown || isIndefinite) 0L else toMillis().toLong().coerceAtLeast(0L)

    /** A predecessor release failure prevents this engine from opening another decoder. */
    internal fun allowPlayback(allowed: Boolean) { startDenied = !allowed }

    override fun stop() {
        if (gate.capture() == null) return
        gate.invalidate()
        if (initialization.isReady()) Platform.runLater { disposeAttempt() }
    }

    private fun disposeAttempt(): Boolean {
        activeGeneration = -1L
        val retired = attempt.also { attempt = null } ?: retiringAttempt
        val detached = !::view.isInitialized || runCatching { view.mediaPlayer = null }.isSuccess
        val released = retired?.release() ?: true
        position = 0L
        duration = 0L
        playing = false
        retiringAttempt = if (released) null else retired
        return detached && released
    }

    override fun close() { requestClose(retryFailed = false) }

    private fun requestClose(retryFailed: Boolean) {
        gate.close()
        val receipt = closeReceipt.begin(retryFailed) ?: return
        initialization.closeWhenSettled {
            val allocated = initialization.resource()
            if (allocated == null) closeReceipt.complete(receipt, true)
            else {
                try {
                    Platform.runLater {
                        val disposed = runCatching { disposeAttempt() }.getOrDefault(false)
                        val indicatorClosed = runCatching { indicator?.close() }.isSuccess
                        val sceneClosed = runCatching { allocated.scene = null }.isSuccess
                        val released = disposed && indicatorClosed && sceneClosed
                        if (released) initialization.clearReleased(allocated)
                        SwingUtilities.invokeLater { if (panel === allocated) panel = null }
                        closeReceipt.complete(receipt, released)
                    }
                } catch (_: Exception) { closeReceipt.complete(receipt, false) }
                catch (_: LinkageError) { closeReceipt.complete(receipt, false) }
            }
        }
    }

    /** Exact FX completion, not enqueue acknowledgement; timeout never authorizes a handoff. */
    internal fun beginRelease(retryFailed: Boolean) = requestClose(retryFailed)

    internal suspend fun awaitClosed(timeoutMs: Long = 4_000): Boolean {
        requestClose(retryFailed = false)
        return closeReceipt.await(timeoutMs)
    }

    internal fun isReleased() = closeReceipt.released()
}
