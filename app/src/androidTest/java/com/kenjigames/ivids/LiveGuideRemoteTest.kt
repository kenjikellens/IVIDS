package com.kenjigames.ivids

import android.os.SystemClock
import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Remote acceptance for a staged Android TV app with synthetic guide rows and local video only. */
class LiveGuideRemoteTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** Opens the production Compose overlay through its trusted bridge and uses actual D-pad events. */
    @Test fun returnsToTheExactGuideRowAfterFullscreen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("remoteFixture") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            eventually { javascript(scenario, "typeof window.AndroidSettings?.openLiveGuide === 'function'") == "true" }
            val seed = """
                (() => {
                    if (!window.SpatialNav) return false;
                    const rows = Array.from({length:45}, (_, n) => ({
                        id:'fixture-'+n, name:'Fixture Channel '+String(n).padStart(2,'0'),
                        url:'http://127.0.0.1:17861/guide.m3u8#channel-'+n, group:'Fixture'
                    }));
                    const snapshot = {revision:'remote-fixture', profileId:'anon', categoryKey:'all',
                        searchQuery:'', size:rows.length, favorites:[], selectedIndex:0};
                    const program = [{title:'Fixture evening bulletin',start:'18:00',end:'18:30',progress:0.5}];
                    window.__fixtureRow = -1;
                    window.__fixtureEpg = -1;
                    window.kotlinLiveGuide = {
                        snapshot: () => JSON.stringify(snapshot),
                        rows: (_token, start, count) => JSON.stringify(rows.slice(start,start+count)),
                        suspend: token => token === snapshot.revision,
                        requestPrograms: (_token, row) => { window.__fixtureRow = row; },
                        programResult: (_token, row) => { window.__fixtureEpg = row; return JSON.stringify({resolved:true,programs:program}); }
                    };
                    window.__fixtureBack = false;
                    const back = window.SpatialNav.back.bind(window.SpatialNav);
                    window.SpatialNav.back = (...args) => { window.__fixtureBack = true; return back(...args); };
                    window.AndroidSettings.openLiveGuide();
                    return true;
                })()
            """.trimIndent()
            assertEquals("true", javascript(scenario, seed))
            eventually("first channel is focused and its EPG was delivered") {
                javascript(scenario, "window.__fixtureEpg") == "0" && focusTop() != null
            }
            repeat(13) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
                SystemClock.sleep(140)
            }
            eventually("a channel outside the first screen is selected and its EPG was delivered") {
                (javascript(scenario, "window.__fixtureEpg")?.toIntOrNull() ?: -1) >= 10 && focusTop() != null
            }
            val beforeRow = javascript(scenario, "window.__fixtureEpg")
            val beforeTop = checkNotNull(focusTop())
            capture("guide-before-fullscreen.png")
            javascript(scenario, "window.__fixtureEpg = -1")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            eventually("fullscreen removed the guide's focus outline") { focusTop() == null }
            eventually("fullscreen resolves the selected channel EPG") {
                javascript(scenario, "window.__fixtureEpg") == beforeRow
            }
            eventually("the live-only HUD exposes its EPG") { hasText("Fixture evening bulletin") }
            capture("live-fullscreen.png")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            eventually("Stream Options opens in fullscreen") { hasText("Stream Options") }
            capture("live-stream-options.png")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            eventually("Back closes options without leaving fullscreen") { !hasText("Stream Options") && focusTop() == null }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            SystemClock.sleep(900)
            capture("guide-after-back.png")
            eventually("Back restores the same channel, EPG and focus outline") {
                javascript(scenario, "window.__fixtureEpg") == beforeRow && focusTop() != null
            }
            assertEquals("Visible focus position changed after Back", beforeTop, focusTop())
            println("IVIDS TV fixture: restored row $beforeRow at y=$beforeTop after fullscreen")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            eventually("reopened fullscreen removed guide focus") { focusTop() == null }
            javascript(scenario, "window.__fixtureEpg = -1")
            repeat(3) { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN) }
            val zappedRow = checkNotNull(beforeRow?.toIntOrNull()) + 3
            eventually("rapid zapping resolves the final channel") { javascript(scenario, "window.__fixtureEpg") == zappedRow.toString() }
            capture("live-zap.png")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            eventually("Back restores the zapped row") { javascript(scenario, "window.__fixtureEpg") == zappedRow.toString() && focusTop() != null }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            eventually("Back shows the WebView and returns to its route owner") {
                javascript(scenario, "window.__fixtureBack === true") == "true" && visibleBrowser(scenario)
            }
        }
    }

    /** Checks the actual accessibility tree of the synthetic app-only TV fixture. */
    private fun hasText(text: String): Boolean {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
        return root.findAccessibilityNodeInfosByText(text).any { it.text?.toString() == text }
    }

    /** Measures the visible white row-focus stroke in this isolated emulator's TV layout. */
    private fun focusTop(): Int? {
        val screen = instrumentation.uiAutomation.takeScreenshot() ?: return null
        try {
            val from = (screen.width * .33).toInt()
            val end = (screen.width * .42).toInt()
            val pixels = IntArray(end - from)
            for (y in (screen.height * .43).toInt() until screen.height) {
                screen.getPixels(pixels, 0, pixels.size, from, y, pixels.size, 1)
                if (pixels.count { it and 0xffffff > 0xf0f0f0 } * 10 >= pixels.size * 9) return y
            }
            return null
        } finally {
            screen.recycle()
        }
    }

    /** Keeps bridge calls on the Activity UI thread and waits on the instrumentation thread. */
    private fun javascript(scenario: ActivityScenario<MainActivity>, script: String): String? {
        val complete = CountDownLatch(1)
        var result: String? = null
        scenario.onActivity { activity ->
            val browser = checkNotNull(webView(activity.findViewById(android.R.id.content)))
            browser.evaluateJavascript(script) { result = it; complete.countDown() }
        }
        assertTrue("No WebView callback", complete.await(6, TimeUnit.SECONDS))
        return result
    }

    /** Stores only images from the opt-in test emulator for comparison and failure diagnostics. */
    private fun capture(name: String) {
        val directory = checkNotNull(instrumentation.targetContext.getExternalFilesDir("remote-fixture"))
        val screen = instrumentation.uiAutomation.takeScreenshot() ?: return
        try {
            directory.resolve(name).outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            screen.recycle()
        }
    }

    /** Finds the trusted Activity's bundled WebView without reflection or global device inspection. */
    private fun webView(view: View): WebView? = when (view) {
        is WebView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { webView(view.getChildAt(it)) }
        else -> null
    }

    /** Checks the actual platform view handoff instead of mistaking a WebView highlight for native focus. */
    private fun visibleBrowser(scenario: ActivityScenario<MainActivity>): Boolean {
        var shown = false
        scenario.onActivity { activity -> shown = webView(activity.findViewById(android.R.id.content))?.isShown == true }
        return shown
    }

    /** Allows asynchronous Compose, media and accessibility transitions to settle within a deadline. */
    private fun eventually(step: String = "the trusted app route is ready", check: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 18_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (check()) return
            SystemClock.sleep(150)
        }
        fail("Android TV fixture did not finish: $step (visible focus y=${focusTop()})")
    }

}
