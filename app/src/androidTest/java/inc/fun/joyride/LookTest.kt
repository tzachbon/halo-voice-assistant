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

    @Before fun save() { before = Triple(look.pointer, look.glow, look.speed) }
    @After fun restore() {
        look.pointer = before.first
        look.glow = before.second
        look.speed = before.third
    }

    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all())
    }

    @Test fun onlyKnownSettingsChange() {
        assertEquals("Buddy", look.set("pointer", " buddy "))
        assertEquals(Pointer.BUDDY, look.pointer)
        assertNull(look.set("pointer", "dragon"))
        assertNull(look.set("volume", "normal"))
        assertEquals(Pointer.BUDDY, look.pointer)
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
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            fun option(name: String) = panel.all().single { it.contentDescription == name }
            fun tip() = pointer.all().filterIsInstance<ImageView>().first().let {
                (it.translationX + it.pivotX) to (it.translationY + it.pivotY)
            }
            lateinit var parked: Pair<Float, Float>
            scenario.onActivity {
                pointer.targetChanged(true)
                parked = tip()
                assertTrue(option("Arrow").isSelected)
                look.set("pointer", "glove")
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertTrue(option("Glove").isSelected)
                assertFalse(option("Arrow").isSelected)
                assertEquals(parked.first, tip().first, .5f)
                assertEquals(parked.second, tip().second, .5f)
                assertTrue(option("Comet").performClick())
            }
            assertEquals(Pointer.COMET, look.pointer)
        }
    }
}
