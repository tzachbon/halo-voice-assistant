package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class SkydiveGestureTest {
    /** Halo checks what is at these places, so the fingers have to land exactly there. Near the edge both move inwards. */
    @Test fun aZoomLandsClearOfTheEdges() {
        assertEquals(listOf(320 to 80, 440 to 680), rounded(320f, true))
        assertEquals(listOf(200 to 440, 800 to 560), rounded(500f, false))
        // 604.8 and 475.2
        assertEquals(listOf(475f, 605f), SkydiveGesture.fingers(540f, 1_080, true).map { it.first })
        for (x in 0..1_000 step 10) for (closer in listOf(true, false)) for ((from, to) in rounded(x.toFloat(), closer)) assertTrue(from in 80..920 && to in 80..920)
    }
    private fun rounded(x: Float, closer: Boolean) = SkydiveGesture.fingers(x, 1_000, closer).map { (from, to) -> Math.round(from) to Math.round(to) }
}
