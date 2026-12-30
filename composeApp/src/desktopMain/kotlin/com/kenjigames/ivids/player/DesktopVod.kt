package com.kenjigames.ivids.player

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.kenjigames.ivids.data.I18nCatalog
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Exchanges source lists with the trusted Electron host for the lifetime of one title. */
internal class VodConnection : AutoCloseable {
    private val socket = Socket()
    private val input by lazy { socket.getInputStream().bufferedReader() }
    private val output by lazy { socket.getOutputStream().bufferedWriter() }
    private val reader = Mutex()
    private var refreshAttempt = 0L
    val bounds = System.getenv("IVIDS_VOD_BOUNDS")?.split(',')?.mapNotNull { it.toIntOrNull() }
        ?.takeIf { it.size == 4 && it[2] > 0 && it[3] > 0 }

    /** Authenticates before accepting the source queue from the parent process. */
    fun connect(): JsonObject {
        val port = System.getenv("IVIDS_VOD_PORT").toInt()
        socket.connect(InetSocketAddress("127.0.0.1", port), 5000)
        socket.soTimeout = 15000
        send(checkNotNull(System.getenv("IVIDS_VOD_TOKEN")))
        return Json.parseToJsonElement(input.readLine()).jsonObject
    }

    /** Sends one navigation result or a request for fresh links. */
    @Synchronized
    fun send(message: String) {
        output.write(message)
        output.newLine()
        output.flush()
    }

    /** Serializes socket reads and accepts only the resolver reply matching the current attempt. */
    suspend fun refresh(): List<StreamSource> = reader.withLock {
        withContext(Dispatchers.IO) {
            val id = ++refreshAttempt
            send("refresh:$id")
            repeat(8) {
                val line = input.readLine() ?: return@withContext emptyList()
                val packet = Json.parseToJsonElement(line) as? JsonObject ?: return@repeat
                if ((packet["id"] as? JsonPrimitive)?.longOrNull == id) {
                    return@withContext links(packet["links"] as? JsonArray ?: JsonArray(emptyList()))
                }
            }
            emptyList()
        }
    }

    /** Keeps only direct HTTP sources provided by the resolver. */
    fun links(rows: JsonArray): List<StreamSource> = rows.mapNotNull {
        val url = it.jsonPrimitive.content
        if (url.startsWith("http://", true) || url.startsWith("https://", true)) StreamSource(url) else null
    }

    /** Unblocks a pending read when playback ends. */
    override fun close() = socket.close()
}

/** Hosts the Electron-bridged Desktop VOD window or standalone [DesktopVodScreen] session. */
class DesktopVod {
    /** Opens the player after the parent has supplied the real title and its source queue. */
    @Composable
    fun open(app: ApplicationScope) {
        val connection = remember { VodConnection() }
        var request by remember { mutableStateOf<JsonObject?>(null) }
        DisposableEffect(connection) { onDispose { connection.close() } }
        LaunchedEffect(connection) {
            try {
                request = withContext(Dispatchers.IO) { connection.connect() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                app.exitApplication()
            }
        }
        request?.let { player(app, connection, it) }
    }

    /** Connects the shared player session to the native window and Electron navigation. */
    @Composable
    private fun player(app: ApplicationScope, connection: VodConnection, data: JsonObject) {
        val scope = rememberCoroutineScope()
        val i18n = remember { loadI18n(data["language"]?.jsonPrimitive?.contentOrNull) }
        fun returnDirect(source: StreamSource?): Boolean = runCatching {
            // The original renderer owns the URL. Send only a fixed action or exact source digest.
            val digest = source?.let { MessageDigest.getInstance("SHA-256").digest(it.url.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) } }
            connection.send(if (digest == null) "web-direct" else "web-direct:$digest")
            app.exitApplication()
            true
        }.getOrDefault(false)
        val session = remember {
            val servers = data.getValue("servers").jsonArray.map { item ->
                val server = item.jsonObject
                WebServer(server.getValue("id").jsonPrimitive.content, server.getValue("name").jsonPrimitive.content)
            }
            val next = (data["next"] as? JsonObject)?.let {
                Episode(it.getValue("season").jsonPrimitive.int, it.getValue("episode").jsonPrimitive.int)
            }
            val navigation = object : PlayerNavigation {
                /** Closes the native player and returns control to the embedded browser. */
                private fun finish(result: String) {
                    runCatching { connection.send(result) }
                    app.exitApplication()
                }

                /** Requests the selected server in the original app window. */
                override fun openWebPlayer(server: WebServer) = finish("web:" + server.id)

                /** Uses the existing episode route and its history handling. */
                override fun nextEpisode(episode: Episode) = finish("next")

                /** Returns to the originating details page. */
                override fun exit() = finish("back")
            }
            PlayerSession(
                title = data.getValue("title").jsonPrimitive.content,
                sources = connection.links(data.getValue("sources").jsonArray),
                servers = servers,
                next = next,
                navigation = navigation,
                scope = scope,
                reload = connection::refresh,
                directWebFallback = ::returnDirect,
                i18n = i18n
            )
        }
        val engine = remember { DesktopVideoEngine(session::ready, session::failed, i18n = i18n) }
        val screen = remember {
            val accent = data["accent"]?.jsonPrimitive?.content?.removePrefix("#")?.toIntOrNull(16)
            PlayerScreen(session, engine, false, Color((accent ?: 0x46d369) or 0xff000000.toInt()), i18n = i18n)
        }
        val bounds = connection.bounds
        Window(
            onCloseRequest = { runCatching { connection.send("back") }; app.exitApplication() },
            title = session.title,
            onPreviewKeyEvent = { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    screen.back()
                    true
                } else false
            },
            state = rememberWindowState(
                width = (bounds?.get(2) ?: 1280).dp,
                height = (bounds?.get(3) ?: 720).dp,
                position = if (bounds == null) WindowPosition.PlatformDefault else WindowPosition(bounds[0].dp, bounds[1].dp)
            )
        ) {
            var initialized by remember { mutableStateOf(false) }
            DisposableEffect(session) { onDispose { session.close(); engine.close() } }
            LaunchedEffect(session) {
                if (!engine.initialize() && returnDirect(null)) return@LaunchedEffect
                session.start(
                    engine,
                    data.getValue("index").jsonPrimitive.int,
                    manual = data["manual"]?.jsonPrimitive?.booleanOrNull == true
                )
                initialized = true
            }
            LaunchedEffect(session) { connection.send("ready") }
            if (initialized) screen.Content { DesktopVideoSurface(engine) }
            else DesktopVideoSurface(engine, loading = true)
        }
    }

    /** Loads the packaged translation bundle for [language] with English fallback. */
    private fun loadI18n(language: String?): I18nCatalog {
        val code = language?.takeIf { it.isNotBlank() } ?: "en"
        val en = javaClass.getResourceAsStream("/lang/en.json")?.bufferedReader()?.use { it.readText() }.orEmpty()
        val primary = if (code == "en") en
        else javaClass.getResourceAsStream("/lang/$code.json")?.bufferedReader()?.use { it.readText() } ?: en
        return I18nCatalog(primary, en)
    }
}
