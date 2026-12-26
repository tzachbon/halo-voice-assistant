package inc.`fun`.joyride

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.art.SettingsPanel
import inc.`fun`.joyride.skydive.*
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test

/**
 * Run this class by itself on a test device. It makes Halo the assistant and leaves it so,
 * because Android stops an app, and its tests, when it loses that role.
 */
class FirstSessionTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val context = driver.targetContext
    private val setup = context.getSharedPreferences("setup", Context.MODE_PRIVATE)
    private val account = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    // Halo Controls stays on while the test looks at the screen.
    private val automation = driver.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all())
    }

    private fun waitFor(what: String, ready: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (!ready()) {
            assertTrue("Never saw $what", SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(50)
        }
    }

    private fun ActivityScenario<MainActivity>.sees(text: String): Boolean {
        var found = false
        onActivity { a -> found = a.window.decorView.all().any { it is TextView && it.isShown && it.text.toString() == text } }
        return found
    }
    private fun ActivityScenario<MainActivity>.press(text: String) = onActivity { a ->
        a.window.decorView.all().filterIsInstance<Button>().single { it.isShown && it.text == text }.performClick()
    }

    /** Coming back with Halo chosen starts the first session by itself. */
    @Test fun choosingTheAssistantStartsTheFirstSession() {
        assumeFalse(account.contains("session"))
        assumeFalse(SkydiveWindows.instance != null)
        val role = "android.app.role.ASSISTANT"
        assumeFalse(shell("cmd role get-role-holders $role") == context.packageName)
        val title = context.getString(R.string.assistant_title)
        val look = context.getSharedPreferences("look", 0)
        val talk = look.getString("talk", null)
        try {
            // Only the presence of an account. No browser, network or session.
            account.edit().putString("session", "test-only").commit()
            setup.edit().clear().putBoolean("providers", true).putBoolean("welcomed", true).putBoolean("finished", true).putBoolean("asked_user", true).commit()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitFor(title) { scenario.sees(title) }
                scenario.press(context.getString(R.string.open_assistant_settings))
                SystemClock.sleep(1500)
                // Coming back without choosing changes nothing.
                shell("am start -n ${context.packageName}/${MainActivity::class.java.name}")
                waitFor(title) { scenario.sees(title) }
                assertFalse(setup.contains("first_call"))
                // The user can also get there without Halo's button.
                shell("am start -a android.settings.SETTINGS")
                SystemClock.sleep(1500)
                shell("cmd role add-role-holder $role ${context.packageName}")
                shell("am start -n ${context.packageName}/${MainActivity::class.java.name}")
                // Start reached the access gate, as on Home.
                waitFor("the access gate") { scenario.sees("Enable app access") }
                assertTrue(setup.getBoolean("first_call", false))
                assertTrue(setup.getBoolean("asked_assistant", false))
            }
            // Running setup again with Halo already chosen offers to talk instead.
            setup.edit().remove("asked_assistant").remove("finished").commit()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitFor("app access") { scenario.sees("Enable app access") }
                scenario.press("Skip for now")
                val done = context.getString(R.string.assistant_done_title)
                waitFor(done) { scenario.sees(done) }
                assertTrue(scenario.sees(context.getString(R.string.talk_to_halo)))
                // Holding the power button there, as the page suggests, gives the same first session.
                setup.edit().remove("first_call").commit()
                scenario.onActivity { it.startActivity(StartWidget.start(it)) }
                waitFor("the access gate") { scenario.sees("Enable app access") }
                assertTrue(setup.getBoolean("first_call", false))
            }
        } finally {
            account.edit().remove("session").commit()
            setup.edit().clear().commit()
            // A finished setup stores who answers questions.
            look.edit().putString("talk", talk).commit()
        }
    }

    /** The real overlay, over the home screen: taps change it, and the app below keeps the focus. */
    @Test fun thePanelFloatsOverAnotherApp() {
        val look = Look(context)
        val before = look.pointer
        val button = look.closeButton
        val service = ComponentName(context, SkydiveWindows::class.java).flattenToString()
        val enabled = shell("settings get secure enabled_accessibility_services")
        lateinit var overlays: SkydiveOverlays
        var open = false
        var closed = 0
        var stopped = 0
        try {
            look.pointer = Pointer.HALO
            look.closeButton = CloseButton.ON
            shell("settings put secure enabled_accessibility_services $service")
            shell("settings put secure accessibility_enabled 1")
            waitFor("Halo Controls") { SkydiveWindows.instance != null }
            val ax = SkydiveWindows.instance!!
            shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME")
            val home = context.packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_HOME), 0)!!.activityInfo.packageName
            waitFor("the home screen") { ax.target()?.app == home }
            driver.runOnMainSync {
                overlays = SkydiveOverlays(ax, 4_000, closed = { closed++ }, stop = { stopped++ })
                open = true
                overlays.settings(true)
            }
            fun panel() = WindowInspector.getGlobalWindowViews().asSequence().flatMap { it.all() }
                .filterIsInstance<SettingsPanel>().singleOrNull()
            waitFor("the panel") { panel()?.isLaidOut == true }
            SystemClock.sleep(500)
            val spot = Rect()
            driver.runOnMainSync {
                val at = IntArray(2)
                val comet = panel()!!.all().single { it.contentDescription == "Comet" }.also { it.getLocationOnScreen(at) }
                spot.set(at[0], at[1], at[0] + comet.width, at[1] + comet.height)
            }
            shell("input tap ${spot.centerX()} ${spot.centerY()}")
            waitFor("Comet") { look.pointer == Pointer.COMET }
            waitFor("the focus to stay on the home screen") { ax.target()?.app == home }
            val image = automation.takeScreenshot()
            java.io.File(context.getExternalFilesDir("pictures"), "session-panel.png").outputStream().use {
                image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            assertEquals(0, closed)
            driver.runOnMainSync {
                // Closing it by touch must retire the pictures that still show it.
                panel()!!.all().filterIsInstance<Button>().single { it.text == context.getString(R.string.done) }.performClick()
            }
            assertEquals(1, closed)
            waitFor("the panel to close") { panel() == null }
            fun tab() = WindowInspector.getGlobalWindowViews().singleOrNull { it.contentDescription == context.getString(R.string.stop_session) }
            waitFor("the close button") { tab()?.isLaidOut == true }
            driver.runOnMainSync {
                val at = IntArray(2).also(tab()!!::getLocationOnScreen)
                spot.set(at[0], at[1], at[0] + tab()!!.width, at[1] + tab()!!.height)
                // Halo's own touches are refused here.
                assertTrue(overlays.covers(spot.exactCenterX(), spot.exactCenterY()))
                // Android rounds this one onto the button.
                assertTrue(overlays.covers(spot.left - .4f, spot.exactCenterY()))
                assertFalse(overlays.covers(spot.left - 5f, spot.exactCenterY()))
            }
            val session = automation.takeScreenshot()
            java.io.File(context.getExternalFilesDir("pictures"), "session-close.png").outputStream().use {
                session.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            // Halo's own tap never gets there.
            var tapped: Boolean? = null
            driver.runOnMainSync {
                val screen = Rect(ax.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds)
                SkydiveGesture(ax, screen, overlays).apply("click",
                    org.json.JSONObject().put("x", spot.centerX()).put("y", spot.centerY()), screen.width(), screen.height()) { tapped = it }
            }
            waitFor("the refusal") { tapped == false }
            assertEquals(0, stopped)
            shell("input tap ${spot.centerX()} ${spot.centerY()}")
            waitFor("the tap") { stopped == 1 }
        } finally {
            if (open) driver.runOnMainSync { overlays.close() }
            look.pointer = before
            look.closeButton = button
            shell(if (enabled == "null" || enabled.isEmpty()) "settings delete secure enabled_accessibility_services"
                else "settings put secure enabled_accessibility_services $enabled")
        }
    }
}
