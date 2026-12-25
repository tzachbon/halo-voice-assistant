package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Barrier
import org.junit.Assert.*
import org.junit.Test

class BarrierTest {
    private var time = 0L
    private var talking = false
    private var wanted = true
    private val asked = mutableListOf<Int>()
    private val results = mutableListOf<Boolean>()
    private val waiting = mutableListOf<Pair<Long, () -> Unit>>()
    private val barrier = Barrier({ time }, { ms, run -> waiting.add(time + ms to run) }, { asked.add(it) }) { talking }

    private fun pass() = barrier.pass({ wanted }) { results.add(it) }
    private fun pause(ms: Long) {
        val end = time + ms
        while (true) {
            val next = waiting.filter { it.first <= end }.minByOrNull { it.first } ?: break
            waiting.remove(next)
            time = next.first
            next.second()
        }
        time = end
    }

    @Test fun nothingGoesOutBeforeTheWatchAnswers() {
        pass()
        pause(2_999)
        assertEquals(emptyList<Boolean>(), results)
        barrier.answered(asked.single(), secure = true)
        assertEquals(listOf(true), results)
        // The time that ran for the answer changes nothing afterwards.
        pause(60_000)
        assertEquals(listOf(true), results)
    }

    @Test fun withoutAnAnswerNothingGoesOut() {
        pass()
        pause(3_000)
        assertEquals(listOf(false), results)
        barrier.answered(asked.single(), secure = true)
        assertEquals(listOf(false), results)
    }

    @Test fun aLateNoStopsIt() {
        pass()
        // The "no" was on its way, so it is here before the answer.
        wanted = false
        barrier.answered(asked.single(), secure = true)
        assertEquals(listOf(false), results)
    }

    @Test fun thanksDoesNotStopIt() {
        pass()
        talking = true
        barrier.answered(asked.single(), secure = true)
        pause(5_000)
        assertEquals(emptyList<Boolean>(), results)
        talking = false
        pause(100)
        // An answer from before those words says nothing about them.
        barrier.answered(asked.first(), secure = true)
        assertEquals(emptyList<Boolean>(), results)
        barrier.answered(asked.last(), secure = true)
        assertEquals(listOf(true), results)
    }

    @Test fun aLockedWatchStopsIt() {
        pass()
        barrier.answered(asked.single(), secure = false)
        assertEquals(listOf(false), results)
    }

    @Test fun nobodyWaitsForever() {
        talking = true
        pass()
        pause(20_100)
        assertEquals(listOf(false), results)
        assertEquals(emptyList<Int>(), asked)
    }

    @Test fun aLostConnectionStopsEverythingThatWaits() {
        pass()
        pass()
        barrier.answered(asked.last(), secure = true)
        assertEquals(listOf(true), results)
        barrier.close()
        assertEquals(listOf(true, false), results)
    }
}
