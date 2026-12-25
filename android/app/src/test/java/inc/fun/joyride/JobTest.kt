package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class JobTest {
    private var now = 0L
    private var timers = listOf<Pair<Long, () -> Unit>>()
    private fun later(ms: Long, run: () -> Unit) { timers = timers + (now + ms to run) }
    private fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
            timers = timers - next
            now = maxOf(now, next.first)
            next.second()
        }
        now = end
    }

    private var count = 0
    private fun job(said: String) = Job(Request(Turn("t${++count}", 0, false, null, null), Lane.PHONE, said))
    private val first = job("text Dana I'm late")
    private var talks = false
    private val started = mutableListOf<Job>()
    private val next = Next({ !first.held && !talks }, { now }, ::later, started::add)

    /** A yes: the work goes on before the card lets go. */
    @Test fun aHoldThatIsTakenInTimeKeepsThePlace() {
        val card = first.hold()
        val second = job("open the clock").also(next::wait)
        advance(1_000)
        val work = first.hold()
        card()
        assertTrue(first.held)
        advance(1_000)
        assertTrue(started.isEmpty())
        work()
        assertFalse(first.held)
        advance(100)
        assertEquals(listOf(second), started)
        assertNull(next.job)
        // It begins once.
        advance(5_000)
        assertEquals(1, started.size)
    }

    @Test fun aSecondReleaseFreesNothingElse() {
        val card = first.hold()
        card()
        val work = first.hold()
        card()
        assertTrue(first.held)
        work()
        assertFalse(first.held)
    }

    /** The answer can come before the time is over, or never. */
    @Test fun aTimeLimitEndsAHold() {
        for (answered in listOf(true, false)) {
            val question = first.hold().also { later(30_000, it) }
            advance(10_000)
            if (answered) question()
            assertEquals(!answered, first.held)
            advance(19_999)
            assertEquals(!answered, first.held)
            advance(1)
            assertFalse(first.held)
        }
    }

    /** An old limit ends only its own hold. */
    @Test fun aLateLimitLeavesTheNextHold() {
        val question = first.hold().also { later(30_000, it) }
        question()
        first.hold()
        advance(60_000)
        assertTrue(first.held)
    }

    @Test fun aStopEndsEverything() {
        val card = first.hold()
        first.hold()
        next.wait(job("open the clock"))
        first.stop()
        next.clear()
        assertFalse(first.held)
        card()
        advance(120_000)
        assertTrue(started.isEmpty())
        // What the user asks for after it is new.
        val third = job("open the calendar").also(next::wait)
        assertEquals(listOf(third), started)
    }

    /** "No, Robert instead" can still be on its way. */
    @Test fun nothingBeginsWhileTheUserTalks() {
        talks = true
        next.wait(job("call Dana"))
        advance(20_000)
        assertTrue(started.isEmpty())
        val changed = job("no, Robert instead").also(next::wait)
        talks = false
        advance(100)
        assertEquals(listOf(changed), started)
    }

    /** After a minute the user can have changed their mind. The words that count are the last ones. */
    @Test fun whatWaitedLongAsksFirst() {
        for ((waited, asks) in listOf(59_000L to false, 60_000L to false, 60_200L to true)) {
            started.clear()
            val held = first.hold()
            next.wait(job("call Dana"))
            advance(waited - 100)
            held()
            advance(100)
            assertEquals("$waited", asks, started.single().request.turn.doubted)
        }
        started.clear()
        val held = first.hold()
        next.wait(job("call Dana"))
        advance(50_000)
        next.wait(job("no, Robert instead"))
        advance(50_000)
        held()
        advance(100)
        assertFalse(started.single().request.turn.doubted)
    }
}
