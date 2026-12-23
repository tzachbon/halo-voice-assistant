package inc.`fun`.joyride

import android.app.UiAutomation
import android.content.ComponentName
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.ScrollView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.skydive.SkydiveGesture
import inc.`fun`.joyride.skydive.SkydiveOverlays
import inc.`fun`.joyride.skydive.SkydiveWindows
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Scrolls a real page with a real touch. Run it on a test device, because it turns Halo Controls on. */
class ScrollTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val context = driver.targetContext
    private val automation = driver.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }
    private fun waitFor(what: String, ready: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (!ready()) {
            assertTrue("Never saw $what", SystemClock.uptimeMillis() < end)
            SystemClock.sleep(50)
        }
    }

    @Test fun aPageMovesAsFarAsTheSwipe() {
        val enabled = shell("settings get secure enabled_accessibility_services")
        try {
            shell("settings put secure enabled_accessibility_services ${ComponentName(context, SkydiveWindows::class.java).flattenToString()}")
            shell("settings put secure accessibility_enabled 1")
            waitFor("Halo Controls") { SkydiveWindows.instance != null }
            val ax = SkydiveWindows.instance!!
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var page: ScrollView
                scenario.onActivity { a ->
                    page = ScrollView(a).apply { addView(View(a).apply { minimumHeight = 60_000 }) }
                    a.setContentView(page)
                }
                waitFor("the page") { page.isLaidOut && page.canScrollVertically(1) }
                SystemClock.sleep(1_000)
                val screen = Rect(ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds)
                lateinit var overlays: SkydiveOverlays
                lateinit var gesture: SkydiveGesture
                driver.runOnMainSync {
                    overlays = SkydiveOverlays(ax, 4_000)
                    gesture = SkydiveGesture(ax, screen, overlays, 1_000)
                }
                try {
                    // A long and a short one, down and back up, from the middle of a long page.
                    for (far in listOf(-screen.height() / 2, screen.height() / 2, -screen.height() / 8, screen.height() / 8)) {
                        driver.runOnMainSync { page.scrollTo(0, 20_000) }
                        var done: Boolean? = null
                        driver.runOnMainSync {
                            gesture.apply("drag", JSONObject().put("from_x", screen.width() / 2).put("from_y", screen.height() / 2 - far / 2)
                                .put("to_x", screen.width() / 2).put("to_y", screen.height() / 2 + far / 2), screen.width(), screen.height()) { done = it }
                        }
                        waitFor("the end of the swipe") { done != null }
                        assertTrue(done!!)
                        // Long enough for a throw to run out.
                        SystemClock.sleep(3_000)
                        val moved = 20_000 - page.scrollY
                        driver.sendStatus(2, Bundle().apply { putString("scroll", "finger $far page $moved") })
                        // Android keeps the first few pixels to tell a swipe from a tap.
                        assertTrue("Moved $moved for $far", moved * far > 0 && abs(moved) in abs(far) * 3 / 4..abs(far) * 11 / 10)
                    }
                } finally {
                    // Its animation would keep the test from ever closing the page.
                    driver.runOnMainSync { overlays.close() }
                }
            }
        } finally {
            shell(if (enabled == "null" || enabled.isEmpty()) "settings delete secure enabled_accessibility_services"
                else "settings put secure enabled_accessibility_services $enabled")
        }
    }
}
