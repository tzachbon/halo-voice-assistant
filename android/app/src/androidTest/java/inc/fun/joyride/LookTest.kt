package inc.`fun`.joyride

import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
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
    private var talk: String? = null

    @Before fun save() {
        before = Triple(look.pointer, look.glow, look.speed)
        voice = store.getString("voice", null)
        talk = store.getString("talk", null)
    }
    @After fun restore() {
        look.pointer = before.first
        look.glow = before.second
        look.speed = before.third
        store.edit().putString("voice", voice).putString("talk", talk).commit()
    }

    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all())
    }

    /** "setting | value", as a model sends them, through to what Halo does and says. */
    private fun ask(mark: String): Pair<Line, Boolean?> {
        var panel: Boolean? = null
        return look.change(mark.substringBefore('|').trim(), mark.substringAfter('|', "").trim()) { panel = it } to panel
    }

    @Test fun onlyKnownSettingsChange() {
        assertEquals(Phrases.changed("pointer", "Comet") to null, ask("pointer | comet"))
        assertEquals(Pointer.COMET, look.pointer)
        assertEquals(Phrases.changed("glow", "Vivid") to null, ask("glow | Vivid"))
        look.voice = Provider.SELF
        assertEquals(Phrases.changed("speed", "Slow") to null, ask("speed|slow"))
        // ChatGPT's voice has no speed, so Halo must not say that it changed.
        look.voice = Provider.CHATGPT
        assertEquals(Phrases.noSpeed to null, ask("speed|fast"))
        assertEquals(Glow.VIVID to Speed.SLOW, look.glow to look.speed)
        val button = look.closeButton
        assertEquals(Phrases.changed("close button", "Off") to null, ask("close button | off"))
        assertEquals(CloseButton.OFF, look.closeButton)
        look.closeButton = button
        assertEquals(Phrases.settingsOpen to true, ask("panel | open"))
        assertEquals(Phrases.settingsClosed to false, ask("panel | close"))
        for (mark in listOf("pointer | dragon", "volume | normal", "panel", "panel | closed", "name | Dana"))
            assertEquals(mark, Phrases.noSetting to null, ask(mark))
        assertEquals(Pointer.COMET, look.pointer)
    }

    /** Nobody chose yet. ConversationTest has the case where everything goes to the user's own server. */
    @Test fun questionsGoToWhoeverSeesTheScreen() {
        store.edit().remove("talk").commit()
        for (voice in Provider.entries) {
            look.voice = voice
            assertEquals(look.brain, look.talk)
        }
        look.voice = Provider.CHATGPT
        val other = Provider.entries.single { it != look.brain && it != Provider.PHONE }
        store.edit().putString("talk", other.name).commit()
        assertEquals(other, look.talk)
    }

    /** A voice change shows in the open panel, and a tap in the panel changes the pointer in place. */
    @Test fun thePanelAndThePointerFollowEveryChange() {
        look.pointer = Pointer.ARROW
        Page.open { scenario ->
            lateinit var panel: SettingsPanel
            lateinit var pointer: SkydivePointer
            val match = ViewGroup.LayoutParams.MATCH_PARENT
            scenario.onActivity {
                pointer = SkydivePointer(it)
                panel = SettingsPanel(it) {}
                it.addContentView(pointer, ViewGroup.LayoutParams(match, match))
                it.addContentView(panel, ViewGroup.LayoutParams(match, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            // The pointer finds its place only after the first layout. Its dots never stop, so waiting for a quiet screen could take forever.
            repeat(50) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {}
                if (!pointer.isLaidOut || !panel.isLaidOut) Thread.sleep(100)
            }
            fun option(name: String) = panel.all().single { it.contentDescription == name }
            fun tip() = pointer.all().filterIsInstance<ImageView>().first().let {
                (it.translationX + it.pivotX) to (it.translationY + it.pivotY)
            }
            // Not with onActivity, which waits for a quiet screen.
            val driver = InstrumentationRegistry.getInstrumentation()
            lateinit var parked: Pair<Float, Float>
            driver.runOnMainSync {
                pointer.targetChanged(true)
                parked = tip()
                assertTrue(option("Arrow").isSelected)
                ask("pointer | comet")
            }
            driver.runOnMainSync {}
            driver.runOnMainSync {
                assertTrue(option("Comet").isSelected)
                assertFalse(option("Arrow").isSelected)
                assertEquals(parked.first, tip().first, .5f)
                assertEquals(parked.second, tip().second, .5f)
                assertTrue(option("Halo").performClick())
            }
            assertEquals(Pointer.HALO, look.pointer)
            // Closing the page waits for a quiet screen too.
            driver.runOnMainSync { (pointer.parent as ViewGroup).removeView(pointer) }
        }
    }
}
