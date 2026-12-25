package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Quiet
import org.junit.Assert.*
import org.junit.Test

class QuietTest {
    private val limit = Quiet.AWAY_MS

    @Test fun twoMinutesWithoutAWordEndIt() {
        val quiet = Quiet(1_000)
        assertFalse(quiet.over(120_999, limit, busy = false))
        assertTrue(quiet.over(121_000, limit, busy = false))
    }

    @Test fun aWordStartsTheTimeAgain() {
        val quiet = Quiet(0)
        quiet.stir(119_000)
        assertFalse(quiet.over(238_000, limit, busy = false))
        assertTrue(quiet.over(239_000, limit, busy = false))
    }

    @Test fun workIsNotSilence() {
        val quiet = Quiet(0)
        for (now in 0L..600_000L step 5_000) assertFalse(quiet.over(now, limit, busy = true))
        assertFalse(quiet.over(719_999, limit, busy = false))
        assertTrue(quiet.over(720_000, limit, busy = false))
    }

    @Test fun twoHoursEndEverything() {
        val quiet = Quiet(0)
        quiet.stir(Quiet.LONGEST_MS - 1)
        assertFalse(quiet.over(Quiet.LONGEST_MS - 1, limit, busy = true))
        assertTrue(quiet.over(Quiet.LONGEST_MS, limit, busy = true))
    }
}
