package inc.`fun`.joyride

import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.art.SettingsPanel
import inc.`fun`.joyride.skydive.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class LookTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val look = Look(context)
    private lateinit var before: Triple<Pointer, Glow, Speed>

    private val store = context.getSharedPreferences("look", 0)
    private var voice: String? = null

    @Before fun save() {
        before = Triple(look.pointer, look.glow, look.speed)
        voice = store.getString("voice", null)
    }
    @After fun restore() {
        look.pointer = before.first
        look.glow = before.second
        look.speed = before.third
        store.edit().putString("voice", voice).commit()
    }

    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all())
    }

    /** What Skydive writes, through to what Halo does and says. */
    private fun ask(mark: String): Pair<Line, Boolean?> {
        var panel: Boolean? = null
        val command = PhoneCommand.parse(mark)!!
        return look.change(command.target.lowercase(), command.text) { panel = it } to panel
    }

    @Test fun onlyKnownSettingsChange() {
        assertEquals(Phrases.changed("pointer", "Comet") to null, ask("@set/en pointer | comet"))
        assertEquals(Pointer.COMET, look.pointer)
        assertEquals(Phrases.changed("glow", "Vivid") to null, ask("@set/he glow | Vivid"))
        look.voice = Provider.SELF
        assertEquals(Phrases.changed("speed", "Slow") to null, ask("@set speed|slow"))
        // ChatGPT's voice has no speed, so Halo must not say that it changed.
        look.voice = Provider.CHATGPT
        assertEquals(Phrases.noSpeed to null, ask("@set speed|fast"))
        assertEquals(Glow.VIVID to Speed.SLOW, look.glow to look.speed)
        val button = look.closeButton
        assertEquals(Phrases.changed("close button", "Off") to null, ask("@set/en close button | off"))
        assertEquals(CloseButton.OFF, look.closeButton)
        look.closeButton = button
        assertEquals(Phrases.settingsOpen to true, ask("@set/en panel | open"))
        assertEquals(Phrases.settingsClosed to false, ask("@set/en panel | close"))
        for (mark in listOf("@set pointer | dragon", "@set volume | normal", "@set panel", "@set panel | closed", "@set name | Dana"))
            assertEquals(mark, Phrases.noSetting to null, ask(mark))
        assertEquals(Pointer.COMET, look.pointer)
    }

    /** A voice change shows in the open panel, and a tap in the panel changes the pointer in place. */
    @Test fun thePanelAndThePointerFollowEveryChange() {
        look.pointer = Pointer.ARROW
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var panel: SettingsPanel
            lateinit var pointer: SkydivePointer
            val match = ViewGroup.LayoutParams.MATCH_PARENT
            scenario.onActivity {
                pointer = SkydivePointer(it)
                panel = SettingsPanel(it) {}
                it.addContentView(pointer, ViewGroup.LayoutParams(match, match))
                it.addContentView(panel, ViewGroup.LayoutParams(match, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            // The pointer finds its place only after the first layout.
            repeat(50) {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                if (!pointer.isLaidOut || !panel.isLaidOut) Thread.sleep(100)
            }
            fun option(name: String) = panel.all().single { it.contentDescription == name }
            fun tip() = pointer.all().filterIsInstance<ImageView>().first().let {
                (it.translationX + it.pivotX) to (it.translationY + it.pivotY)
            }
            lateinit var parked: Pair<Float, Float>
            scenario.onActivity {
                pointer.targetChanged(true)
                parked = tip()
                assertTrue(option("Arrow").isSelected)
                ask("@set/en pointer | comet")
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertTrue(option("Comet").isSelected)
                assertFalse(option("Arrow").isSelected)
                assertEquals(parked.first, tip().first, .5f)
                assertEquals(parked.second, tip().second, .5f)
                assertTrue(option("Halo").performClick())
            }
            assertEquals(Pointer.HALO, look.pointer)
        }
    }
}
