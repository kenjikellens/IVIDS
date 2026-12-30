package com.kenjigames.ivids.livetv

import com.kenjigames.ivids.data.DesktopLibrary
import java.io.File
import java.util.UUID
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.*

/** Binds the packaged window to the renderer that started this session. */
class GuideHost {
    private val session = System.getenv("IVIDS_GUIDE_SESSION")?.let { UUID.fromString(it) }
    private val directory = session?.let { File(checkNotNull(System.getenv("IVIDS_DATA_ROOT"))) }
    private val marker = directory?.resolve("guide-$session")
    private val fallbackPort = System.getenv("IVIDS_LIVE_FALLBACK_PORT")?.toIntOrNull()?.takeIf { it in 1..65535 }
    private val fallbackToken = System.getenv("IVIDS_LIVE_FALLBACK_TOKEN")?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
    internal val fallbackAvailable get() = marker != null && fallbackPort != null && fallbackToken != null
    private val canonicalSha = System.getenv("IVIDS_CANONICAL_LIVE_SHA")?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
    internal val canonicalLive get() = canonicalSha != null && directory != null

    /** Consumes only this host session's exact catalogue; never persists a source path or logs rows. */
    internal fun readCanonicalGuide(owner: String): LiveGuide {
        check(canonicalLive)
        require(fallbackAvailable)
        val request = buildJsonObject {
            put("phase", "catalogue")
            put("session", session.toString())
            put("owner", owner)
        }
        val bytes = Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", checkNotNull(fallbackPort)), 1000)
            socket.soTimeout = 5000
            socket.getOutputStream().apply {
                write((checkNotNull(fallbackToken) + "\n" + request + "\n").toByteArray(Charsets.UTF_8)); flush()
            }
            val input = java.io.DataInputStream(socket.getInputStream())
            val size = input.readInt()
            require(size in 1..(32 * 1024 * 1024))
            input.readNBytes(size).also { require(it.size == size && input.read() == -1) }
        }
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        require(hash == canonicalSha)
        val data = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        require(data.getValue("session").jsonPrimitive.content == session.toString())
        require(data.getValue("profileId").jsonPrimitive.content == owner)
        require(data.getValue("revision").jsonPrimitive.long > 0)
        val rows = data.getValue("channels").jsonArray
        require(rows.size in 1..100000)
        val guide = LiveGuide.fromData(data)
        require(guide.channels.size == rows.size)
        require(rows.indices.all { i ->
            val row = rows[i].jsonObject
            row.getValue("id").jsonPrimitive.content == guide.channels[i].id &&
                row.getValue("url").jsonPrimitive.content == guide.channels[i].url
        })
        return guide
    }

    val library = directory?.let { DesktopLibrary(it) } ?: DesktopLibrary()
    val bounds = System.getenv("IVIDS_GUIDE_BOUNDS")?.split(',')?.mapNotNull { it.toIntOrNull() }
        ?.takeIf { it.size == 4 && it[2] > 0 && it[3] > 0 }

    /** Signals a mounted Compose window without exposing profile data. */
    fun ready() {
        marker?.let {
            if (!(canonicalLive && it.isFile && it.readText() == "web")) check(it.createNewFile())
        }
    }

    /** Sends a fixed navigation result to the owning Electron process. */
    fun settings(): Boolean {
        val file = marker ?: return false
        file.writeText("settings")
        return true
    }

    /** Sends sensitive filter state only through the authenticated one-owner control socket. */
    internal fun requestWebFallback(id: Int, intent: LiveFallbackIntent) = control(id, "prepare", intent)
    internal fun confirmWebFallback(id: Int) = control(id, "commit")
    internal fun cancelWebFallback(id: Int) = control(id, "cancel")

    private fun control(id: Int, phase: String, intent: LiveFallbackIntent? = null): Boolean {
        val port = fallbackPort ?: return false
        val token = fallbackToken ?: return false
        if (!fallbackAvailable) return false
        val request = buildJsonObject {
            put("operationId", id)
            put("phase", phase)
            if (intent != null) put("intent", Json.parseToJsonElement(intent.encode()))
        }
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 1_000)
                socket.soTimeout = 1_500
                socket.getOutputStream().apply {
                    write((token + "\n" + request + "\n").toByteArray(Charsets.UTF_8)); flush()
                }
                socket.getInputStream().readNBytes(3).contentEquals("ok\n".toByteArray())
            }
        }.getOrDefault(false)
    }

    /** The result marker contains only a fixed action; the parent accepts it after normal exit. */
    internal fun commitWebFallback() {
        val target = checkNotNull(marker)
        val temporary = Files.createTempFile(target.toPath().parent, "guide-result-", ".tmp")
        try {
            Files.writeString(temporary, "fallback")
            Files.move(temporary, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { runCatching { Files.deleteIfExists(temporary) } }
    }

    /** Returns a navigation request over the session-specific response file. */
    fun result(value: String) {
        marker?.writeText(value)
    }
}
