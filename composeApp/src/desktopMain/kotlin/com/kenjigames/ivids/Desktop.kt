package com.kenjigames.ivids

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.kenjigames.ivids.player.*
import androidx.compose.runtime.rememberCoroutineScope
import java.io.File
import androidx.compose.ui.window.WindowPosition
import com.kenjigames.ivids.livetv.GuideHost
import com.kenjigames.ivids.livetv.DesktopLive
import com.kenjigames.ivids.livetv.NativeLiveButtonProof
import com.kenjigames.ivids.livetv.NativeLiveLaunch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.rememberWindowState

/** Opens the live guide by default and preserves explicit home and media arguments. */
fun main(args: Array<String>) {
    // Invalid explicit proof requests must not construct any ordinary route, host or file loader.
    val nativeProof = when (val launch = NativeLiveButtonProof.decide(args)) {
        NativeLiveLaunch.Normal -> null
        NativeLiveLaunch.Rejected -> kotlin.system.exitProcess(42)
        is NativeLiveLaunch.Verified -> launch.proof
    }
    val searchProof = when (val launch = com.kenjigames.ivids.home.NativeSearchLaunchPolicy.decide(args)) {
        com.kenjigames.ivids.home.NativeSearchLaunch.Normal -> null
        com.kenjigames.ivids.home.NativeSearchLaunch.Rejected -> kotlin.system.exitProcess(42)
        is com.kenjigames.ivids.home.NativeSearchLaunch.Verified -> launch.proof
    }
    try { application {
        if (args.firstOrNull() == "--vod") {
            com.kenjigames.ivids.player.DesktopVod().open(this)
            return@application
        }
        if (args.firstOrNull() == "--catalog") {
            com.kenjigames.ivids.home.DesktopCatalog(searchProof).open(this)
            return@application
        }
        if (args.isEmpty() || args.first() == "--live") {
            val host = remember { GuideHost() }
            val live = remember {
                DesktopLive(::exitApplication, host, fixtureGuide = nativeProof?.guide, fixturePreview = nativeProof?.let { it::previewState }, fixtureStage = nativeProof?.let { it::stage }).also { app ->
                    if (nativeProof == null) args.getOrNull(1)?.let { app.open(File(it)) }
                }
            }
            val bounds = host.bounds
            Window(onCloseRequest = ::exitApplication, title = "IVIDS • Live TV",
                onPreviewKeyEvent = { event ->
                    event.type == KeyEventType.KeyDown && event.key == Key.Escape && live.handleGuideBack()
                },
                state = rememberWindowState(width = (bounds?.get(2) ?: 1280).dp, height = (bounds?.get(3) ?: 720).dp,
                    position = if (bounds == null) WindowPosition.PlatformDefault else WindowPosition(bounds[0].dp, bounds[1].dp))) {
                if (nativeProof == null) live.Content() else nativeProof.Content(window) { live.Content() }
                LaunchedEffect(Unit) { host.ready() }
            }
            return@application
        }
        val scope = rememberCoroutineScope()
        val sources = remember {
            args.map { input ->
                StreamSource(if (input.contains("://")) input else File(input).toURI().toString())
            }
        }
        val navigation = remember {
            object : PlayerNavigation {
                override fun openWebPlayer(server: WebServer) = Unit
                override fun nextEpisode(episode: Episode) = Unit
                override fun exit() = exitApplication()
            }
        }
        val title = args.firstOrNull()?.let { if (it.contains("://")) "IVIDS" else File(it).nameWithoutExtension } ?: "IVIDS"
        val session = remember { PlayerSession(title, sources, emptyList(), null, navigation, scope) }
        val engine = remember {
            DesktopVideoEngine(onReady = session::ready, onError = session::failed)
        }
        val screen = remember { PlayerScreen(session, engine, mobile = false) }
        var initialized by remember { androidx.compose.runtime.mutableStateOf(false) }
        DisposableEffect(engine) { onDispose { session.close(); engine.close() } }
        LaunchedEffect(engine) { engine.initialize(); session.start(engine); initialized = true }
        Window(onCloseRequest = ::exitApplication, title = title) {
            if (initialized) screen.Content { DesktopVideoSurface(engine) }
            else DesktopVideoSurface(engine, loading = true)
        }
} } finally { DesktopFxRuntime.shutdown() }
}
