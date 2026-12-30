package com.kenjigames.ivids.player

import javafx.application.Platform
import java.util.concurrent.CompletableFuture

/** The runtime belongs to the process, never to an individual player or Compose visit. */
internal class DesktopFxStartup(private val startup: ((() -> Unit) -> Unit),
                                private val dispatch: ((() -> Unit) -> Unit),
                                private val keepAlive: () -> Unit,
                                private val spawn: ((() -> Unit) -> Unit)) {
    private var result: CompletableFuture<Boolean>? = null

    @Synchronized fun existing(): CompletableFuture<Boolean>? = result

    @Synchronized fun start(): CompletableFuture<Boolean> {
        result?.let { return it }
        val receipt = CompletableFuture<Boolean>()
        result = receipt
        val ready = {
            try { keepAlive(); receipt.complete(true) }
            catch (_: Exception) { receipt.complete(false) }
            catch (_: LinkageError) { receipt.complete(false) }
            Unit
        }
        try {
            spawn {
                try { startup(ready) }
                catch (_: IllegalStateException) {
                    // A previously initialized platform still requires an actual FX-thread handshake.
                    try { dispatch(ready) }
                    catch (_: Exception) { receipt.complete(false) }
                    catch (_: LinkageError) { receipt.complete(false) }
                }
                catch (_: Exception) { receipt.complete(false) }
                catch (_: LinkageError) { receipt.complete(false) }
            }
        } catch (_: Exception) { receipt.complete(false) }
        catch (_: LinkageError) { receipt.complete(false) }
        return receipt
    }
}

internal object DesktopFxRuntime {
    private val startup = DesktopFxStartup(
        startup = { task -> Platform.startup(task) }, dispatch = { task -> Platform.runLater(task) },
        keepAlive = { Platform.setImplicitExit(false) },
        spawn = { task -> Thread(task, "ivids-fx-startup").apply { isDaemon = true }.start() })
    fun start() = startup.start()
    /** Explicit process closure pairs with keeping the runtime alive across multiple surfaces. */
    fun shutdown() { startup.existing()?.whenComplete { ready, _ -> if (ready == true) runCatching { Platform.exit() } } }
}
