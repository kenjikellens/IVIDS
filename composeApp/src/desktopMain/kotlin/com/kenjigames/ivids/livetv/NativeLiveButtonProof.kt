package com.kenjigames.ivids.livetv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import java.awt.Window
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.StandardOpenOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.net.URI
import java.net.Proxy
import java.net.ProxySelector
import java.net.InetSocketAddress
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import javax.accessibility.AccessibleAction
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add

internal sealed interface NativeLiveLaunch {
    data object Normal : NativeLiveLaunch
    data object Rejected : NativeLiveLaunch
    data class Verified(val proof: NativeLiveButtonProof) : NativeLiveLaunch
}

internal enum class NativeButtonStage { VERIFIED, CONTENT, GUIDE_SELECTED, DETAILS_ENTERED, PREVIEW_ENTERED, ENGINE_CREATED, FX_RUNTIME_READY, FX_RUNTIME_FAILED, FX_PANEL_ALLOCATED, FX_PANEL_FAILED, FX_SCENE_READY, FX_SCENE_FAILED, FX_WAIT_TIMEOUT, PREVIEW_LOADING, PREVIEW_PLAYING, PREVIEW_UNAVAILABLE, FALLBACK_PRESENT,
    FALLBACK_ABSENT, WINDOW_HIDDEN, TREE_MISSING, TREE_LIMIT, TREE_ERROR, ANY_BUTTON_SEEN, EXACT_LABEL_SEEN, BUTTON_MISSING, BUTTON_FOUND,
    ACTION_MISSING, COMPONENT_MISSING, ACTION_AMBIGUOUS, COMPONENT_HIDDEN, BOUNDS_INVALID, CAPTURE_FAILED, CAPTURED,
    BUTTON_CHANGED, ACTION_ACCEPTED, ACTION_REJECTED, SEARCH_EXPIRED, FAILURE_CAPTURED, FAILURE_CAPTURE_FAILED }

/** Bounded enum-only evidence; constructed only after immutable fixture verification. */
internal class NativeButtonStageWitness(private val directory: File) {
    private val stages = linkedSetOf<NativeButtonStage>()
    @Synchronized fun note(stage: NativeButtonStage) {
        if (!stages.add(stage)) return
        runCatching {
            val target = directory.resolve("native-button-stage.json").toPath()
            val temp = Files.createTempFile(directory.toPath(), "native-button-stage-", ".tmp")
            try {
                Files.writeString(temp, buildJsonArray { stages.forEach { add(it.name) } }.toString())
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally { runCatching { Files.deleteIfExists(temp) } }
        }
    }
}

/** Genuine app-owned accessibility activation of the visible fallback button in one fixed guest proof. */
internal class NativeLiveButtonProof private constructor(private val directory: File, internal val guide: LiveGuide) {
    private val witness = NativeButtonStageWitness(directory).also { it.note(NativeButtonStage.VERIFIED) }
    fun stage(stage: NativeButtonStage) = witness.note(stage)
    fun previewState(state: PreviewState, fallback: Boolean) {
        witness.note(when (state) { PreviewState.Loading -> NativeButtonStage.PREVIEW_LOADING; PreviewState.Playing -> NativeButtonStage.PREVIEW_PLAYING; PreviewState.Unavailable -> NativeButtonStage.PREVIEW_UNAVAILABLE })
        witness.note(if (fallback) NativeButtonStage.FALLBACK_PRESENT else NativeButtonStage.FALLBACK_ABSENT)
    }
    private data class VisibleAction(val action: AccessibleAction, val bounds: Rectangle)
    @Composable
    fun Content(window: Window, content: @Composable () -> Unit) {
        val layer = rememberGraphicsLayer()
        Box(Modifier.fillMaxSize().drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }) { content() }
        LaunchedEffect(window) {
            witness.note(NativeButtonStage.CONTENT)
            repeat(180) {
                delay(150)
                if (findButton(window) == null) return@repeat
                // Let the actual unavailable surface settle; use its own render layer, never the desktop.
                delay(350)
                val displayed = findButton(window) ?: return@repeat
                val captured = capture(layer, "native-fallback-button.png")
                if (!captured) { witness.note(NativeButtonStage.CAPTURE_FAILED); return@LaunchedEffect }
                witness.note(NativeButtonStage.CAPTURED)
                val button = findButton(window)
                if (button == null || button.bounds != displayed.bounds) { witness.note(NativeButtonStage.BUTTON_CHANGED); return@LaunchedEffect }
                // This invokes the real composed button's accessibility semantics, not its callback or a fabricated intent.
                val activated = runCatching { button.action.doAccessibleAction(0) }.getOrDefault(false)
                witness.note(if (activated) NativeButtonStage.ACTION_ACCEPTED else NativeButtonStage.ACTION_REJECTED)
                runCatching {
                    Files.writeString(directory.resolve("native-fallback-action.json").toPath(),buildJsonObject {
                        put("action", LABEL); put("accessibleClick", activated)
                        put("visible", true); put("buttonWidth", button.bounds.width); put("buttonHeight", button.bounds.height)
                    }.toString(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)
                }
                return@LaunchedEffect
            }
            witness.note(NativeButtonStage.SEARCH_EXPIRED)
            witness.note(if (capture(layer, "native-fallback-missing.png")) NativeButtonStage.FAILURE_CAPTURED else NativeButtonStage.FAILURE_CAPTURE_FAILED)
        }
    }

    /** Capture only the app-owned Compose layer in the validated synthetic guest. This is diagnostic, never acceptance. */
    private suspend fun capture(layer: GraphicsLayer, filename: String): Boolean = try {
        val bitmap = layer.toImageBitmap()
        if (bitmap.width <= 0 || bitmap.height <= 0 || bitmap.width.toLong() * bitmap.height > 16_777_216L) false else {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.readPixels(pixels)
            withContext(Dispatchers.IO) {
                val image = BufferedImage(bitmap.width, bitmap.height, BufferedImage.TYPE_INT_ARGB)
                image.setRGB(0,0,image.width,image.height,pixels,0,image.width)
                val output = directory.resolve(filename)
                check(output.createNewFile())
                ImageIO.write(image,"png",output) && output.length() > 1024
            }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (_: Exception) { false }

    /** Traverse only this window's actual accessible tree; ambiguity or an unavailable action fails closed. */
    private fun findButton(window: Window): VisibleAction? = runCatching {
        if (!window.isShowing || !window.isVisible || !window.isEnabled) return@runCatching reject(NativeButtonStage.WINDOW_HIDDEN)
        val windowBounds = Rectangle(window.locationOnScreen, window.size)
        val root = window.accessibleContext ?: return@runCatching reject(NativeButtonStage.TREE_MISSING)
        val queue = ArrayDeque<AccessibleContext>().apply { add(root) }
        val visited = Collections.newSetFromMap(IdentityHashMap<AccessibleContext,Boolean>())
        var match: VisibleAction? = null
        while (queue.isNotEmpty() && visited.size < 512) {
            val node = queue.removeFirst()
            if (!visited.add(node)) continue
            val isButton = node.accessibleRole == AccessibleRole.PUSH_BUTTON
            val exactLabel = if (isButton) node.accessibleName == LABEL else runCatching { node.accessibleName == LABEL }.getOrDefault(false)
            if (isButton) witness.note(NativeButtonStage.ANY_BUTTON_SEEN)
            if (exactLabel) witness.note(NativeButtonStage.EXACT_LABEL_SEEN)
            if (isButton && exactLabel) {
                val action = node.accessibleAction ?: return@runCatching reject(NativeButtonStage.ACTION_MISSING)
                val component = node.accessibleComponent ?: return@runCatching reject(NativeButtonStage.COMPONENT_MISSING)
                if (match != null || action.accessibleActionCount != 1) return@runCatching reject(NativeButtonStage.ACTION_AMBIGUOUS)
                if (!component.isVisible || !component.isShowing || !component.isEnabled) return@runCatching reject(NativeButtonStage.COMPONENT_HIDDEN)
                val buttonBounds = Rectangle(component.locationOnScreen, component.size)
                if (buttonBounds.isEmpty || !windowBounds.contains(buttonBounds)) return@runCatching reject(NativeButtonStage.BOUNDS_INVALID)
                match = VisibleAction(action, buttonBounds)
            }
            val count = node.accessibleChildrenCount
            if (count < 0 || count > 512 || queue.size + count > 512) return@runCatching reject(NativeButtonStage.TREE_LIMIT)
            for (index in 0 until count) node.getAccessibleChild(index)?.accessibleContext?.let(queue::addLast)
        }
        if (queue.isNotEmpty()) reject(NativeButtonStage.TREE_LIMIT) else if (match == null) reject(NativeButtonStage.BUTTON_MISSING) else match.also { witness.note(NativeButtonStage.BUTTON_FOUND) }
    }.getOrElse { reject(NativeButtonStage.TREE_ERROR) }

    private fun reject(stage: NativeButtonStage): VisibleAction? { witness.note(stage); return null }

    companion object {
        private const val LABEL = "Use web player"
        private const val GUIDE_SHA = "fbd4f3c9d6a4fa2dd3fb128efe2b0ec8ea625cab2f70935e38522d99f69c3ff3"
        private const val OFFLINE_JAVA = "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1"

        /** Any explicit proof env value, even invalid/empty, is a request that must fail closed. */
        fun requested(environment: (String) -> String? = System::getenv) = environment("IVIDS_NATIVE_LIVE_PROOF") != null

        fun decide(args: Array<String>, environment: (String) -> String? = System::getenv,
                   property: (String) -> String? = System::getProperty,
                   selectProxy: (URI) -> List<Proxy>? = { ProxySelector.getDefault()?.select(it) }): NativeLiveLaunch {
            if (!requested(environment)) return NativeLiveLaunch.Normal
            if (args.size != 2 || args[0] != "--live") return NativeLiveLaunch.Rejected
            return forFixture(args[1],environment,property,selectProxy)?.let { NativeLiveLaunch.Verified(it) } ?: NativeLiveLaunch.Rejected
        }

        fun forFixture(input: String?, environment: (String) -> String? = System::getenv,
                       property: (String) -> String? = System::getProperty,
                       selectProxy: (URI) -> List<Proxy>? = { ProxySelector.getDefault()?.select(it) }): NativeLiveButtonProof? = runCatching {
            if (environment("IVIDS_NATIVE_LIVE_PROOF") != "accessible-v1" || environment("IVIDS_PARITY_CAPTURE") != "guest-fixture" ||
                environment("JAVA_TOOL_OPTIONS") != OFFLINE_JAVA || environment("IVIDS_LIVE_FALLBACK_TOKEN")?.matches(Regex("[a-f0-9]{64}")) != true ||
                environment("IVIDS_LIVE_FALLBACK_PORT")?.toIntOrNull()?.let { it in 1..65535 } != true) return@runCatching null
            UUID.fromString(environment("IVIDS_GUIDE_SESSION") ?: return@runCatching null)
            if (property("http.proxyHost") != "127.0.0.1" || property("https.proxyHost") != "127.0.0.1" ||
                property("http.proxyPort") != "1" || property("https.proxyPort") != "1") return@runCatching null
            val proxy = selectProxy(URI("https://fixture.invalid/channel.m3u8"))?.singleOrNull() ?: return@runCatching null
            val address = proxy.address() as? InetSocketAddress ?: return@runCatching null
            if (proxy.type() != Proxy.Type.HTTP || address.hostString != "127.0.0.1" || address.port != 1) return@runCatching null
            val requested = environment("IVIDS_DATA_ROOT")?.let(::File)?.absoluteFile ?: return@runCatching null
            val directory = requested.canonicalFile
            val root = environment("TEMP")?.let(::File)?.resolve("IVIDS-ReleaseProof/scratch")?.canonicalFile ?: return@runCatching null
            if (directory != requested || !directory.isDirectory || directory.parentFile != root ||
                !directory.name.matches(Regex("desktop-parity-[a-f0-9]{32}"))) return@runCatching null
            val marker = directory.resolve("guest-fixture.marker")
            if (marker.canonicalFile != marker.absoluteFile || !marker.isFile || marker.length() != 20L ||
                marker.readText() != "synthetic data only\n") return@runCatching null
            val file = input?.let(::File)?.absoluteFile ?: return@runCatching null
            if (file != directory.resolve("native-live-guide.json") || file.canonicalFile != file || !file.isFile || file.length() !in 1..2048) return@runCatching null
            val bytes = Files.newInputStream(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(2049) }
            if (bytes.size !in 1..2048) return@runCatching null
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            if (hash != GUIDE_SHA) return@runCatching null
            val text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            // Parse the same verified bytes now; the live route never reopens this path.
            NativeLiveButtonProof(directory, LiveGuide.fromJson(text))
        }.getOrNull()
    }
}
