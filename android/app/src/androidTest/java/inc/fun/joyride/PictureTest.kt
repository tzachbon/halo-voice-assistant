package inc.`fun`.joyride

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.art.HomeView
import inc.`fun`.joyride.art.SettingsPanel
import inc.`fun`.joyride.art.SetupView
import inc.`fun`.joyride.art.WelcomeView
import inc.`fun`.joyride.art.dp
import inc.`fun`.joyride.skydive.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Saves a picture of each new screen in the app's external files, for a person to look at. */
class PictureTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val context = driver.targetContext

    private fun picture(name: String): Bitmap {
        val image = driver.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        File(context.getExternalFilesDir("pictures"), "$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return image
    }

    private fun stage(color: Int, body: (MainActivity, FrameLayout) -> Unit, look: () -> Unit) {
        // A system dialog, such as an app not responding, would cover every picture.
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val stage = FrameLayout(activity).apply { setBackgroundColor(color) }
                activity.addContentView(stage, LayoutParams(MATCH_PARENT, MATCH_PARENT))
                body(activity, stage)
            }
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (driver.uiAutomation.rootInActiveWindow?.packageName != context.packageName) {
                assertTrue("Another window is in front", SystemClock.uptimeMillis() < deadline)
                Thread.sleep(100)
            }
            look()
        }
    }

    @Test fun speechPilesUpAtTheEdgeAndSettles() {
        for ((name, color) in listOf("dark" to Color.BLACK, "light" to Color.WHITE)) {
            lateinit var aura: AuraView
            stage(color, { activity, stage ->
                aura = AuraView(activity).apply { state = Aura.LISTENING }
                stage.addView(aura)
            }) {
                Thread.sleep(2_500)
                val quiet = picture("border-$name-quiet")
                val loud = doubleArrayOf(.9, .7, .8, .45, .6)
                repeat(40) {
                    driver.runOnMainSync { aura.hear(loud) }
                    Thread.sleep(40)
                }
                val talking = picture("border-$name-talking")
                driver.runOnMainSync { aura.hear(DoubleArray(5)) }
                Thread.sleep(1_500)
                val after = picture("border-$name-after")
                // Count how much of a strip near the left edge is lit.
                fun lit(image: Bitmap) = (image.height / 5 until image.height * 4 / 5 step 4).count { y ->
                    (context.dp(22)..context.dp(40) step 3).any { x ->
                        val p = image.getPixel(x, y)
                        val parts = listOf(Color.red(p), Color.green(p), Color.blue(p))
                        parts.max() - parts.min() > 60
                    }
                }
                assertTrue("${lit(talking)} against ${lit(quiet)}", lit(talking) > lit(quiet) + 20)
                assertTrue(lit(after) < lit(talking) / 2)
                // The middle of the screen stays free.
                assertEquals(color, talking.getPixel(talking.width / 2, talking.height / 2))
            }
        }
    }

    @Test fun settingsPanel() = stage(0xff30343f.toInt(), { activity, stage ->
        stage.addView(ScrollView(activity).apply { addView(SettingsPanel(activity) {}) },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(24, 500, 24, 0) })
    }) {
        Thread.sleep(1_000)
        picture("panel")
    }

    /** The real page, signed in only for the test. */
    @Test fun settingsPage() {
        val setup = context.getSharedPreferences("setup", android.content.Context.MODE_PRIVATE)
        val account = context.getSharedPreferences("account", android.content.Context.MODE_PRIVATE)
        org.junit.Assume.assumeFalse(account.contains("session"))
        val look = context.getSharedPreferences("look", 0)
        val talk = look.getString("talk", null)
        try {
            setup.edit().putBoolean("welcomed", true).putBoolean("finished", true).putBoolean("asked_assistant", true).commit()
            account.edit().putString("session", "test-only").commit()
            androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                Thread.sleep(2_000)
                picture("home-real")
                fun android.view.View.all(): Sequence<android.view.View> = sequence {
                    yield(this@all)
                    if (this@all is android.view.ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all())
                }
                scenario.onActivity { a -> a.window.decorView.all().filterIsInstance<android.widget.TextView>().single { it.text.toString() == "Settings" }.performClick() }
                Thread.sleep(1_000)
                picture("settings-top")
                scenario.onActivity { a -> a.window.decorView.all().filterIsInstance<ScrollView>().first().fullScroll(android.view.View.FOCUS_DOWN) }
                Thread.sleep(1_000)
                picture("settings-end")
            }
        } finally {
            account.edit().remove("session").commit()
            setup.edit().clear().commit()
            // A finished setup stores who answers questions.
            look.edit().putString("talk", talk).commit()
        }
    }

    @Test fun homeAndWelcome() {
        stage(Color.BLACK, { activity, stage -> stage.addView(HomeView(activity, {}, {}).apply { show(false, false, "") }) }) {
            Thread.sleep(2_000)
            picture("home")
        }
        stage(Color.BLACK, { activity, stage -> stage.addView(WelcomeView(activity, "Alex") {}) }) {
            Thread.sleep(2_000)
            picture("welcome")
        }
    }

    @Test fun assistantStep() = stage(Color.BLACK, { activity, stage ->
        stage.addView(SetupView(activity, true, {}, {}, {}).apply {
            setPadding(paddingLeft, activity.dp(40), paddingRight, activity.dp(40))
            show(activity.getString(R.string.assistant_title), android.text.TextUtils.expandTemplate(
                activity.getText(R.string.assistant_help), "Halo"), activity.getString(R.string.open_assistant_settings), canSkip = true)
            showClip(R.drawable.assistant_clip, R.string.assistant_clip)
        })
    }) {
        Thread.sleep(4_000)
        picture("assistant")
    }

    @Test fun everyPointerParksAndStaysOnTheScreen() {
        val look = Look(context)
        val before = look.pointer
        try {
            for (pointer in Pointer.entries) {
                look.pointer = pointer
                lateinit var view: SkydivePointer
                stage(0xff7a7f8c.toInt(), { activity, stage ->
                    view = SkydivePointer(activity)
                    stage.addView(view)
                }) {
                    driver.runOnMainSync {
                        view.targetChanged(true)
                        view.greet(Phrases.firstCall("Alex").english, stay = true)
                    }
                    Thread.sleep(900)
                    picture("pointer-${pointer.name.lowercase()}")
                    driver.runOnMainSync { view.point(view.width - 12f, view.height - 60f, true) }
                    Thread.sleep(180)
                    picture("tap-${pointer.name.lowercase()}")
                    Thread.sleep(700)
                    picture("corner-${pointer.name.lowercase()}")
                }
            }
        } finally { look.pointer = before }
    }
}
