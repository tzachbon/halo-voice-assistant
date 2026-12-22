package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class HaloTrailTest {
    @Test fun grainsFollowMovesAndTapsThenRunOut() {
        val trail = HaloTrail(1f, Random(1))
        repeat(30) { trail.step(.016f, 100f, 100f, 27f) }
        assertEquals("A pointer at rest sheds nothing", 0, trail.count)
        repeat(10) { trail.step(.016f, 100f + it * 20, 100f, 27f) }
        assertTrue("${trail.count}", trail.count > 40)
        repeat(4) { trail.burst(280f, 100f, 27f) }
        assertEquals(HaloTrail.MOST, trail.count)
        trail.each { _, _, radius, alpha, _ -> assertTrue(radius > 0 && alpha in 0f..1f) }
        repeat(80) { trail.step(.016f, 280f, 100f, 27f) }
        assertEquals(0, trail.count)
    }

    @Test fun aNewStartLeavesNoStreak() {
        val trail = HaloTrail(1f, Random(2))
        trail.step(.016f, 0f, 0f, 27f)
        trail.clear()
        trail.step(.016f, 400f, 900f, 27f)
        assertEquals(0, trail.count)
    }
}
