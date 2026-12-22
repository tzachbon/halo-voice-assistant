package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class SpokenActionsTest {
    private var now = 1_000L
    private var queue = listOf<Pair<Long, () -> Unit>>()
    private val log = mutableListOf<String>()
    private var reading = false
    private val actions = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
        { reading }, { log.add("say ${it.english}") })
    private fun line(text: String) = Line(text, text)

    private fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = queue.filter { it.first <= end }.minByOrNull { it.first } ?: break
            queue = queue - next
            now = maxOf(now, next.first)
            next.second()
        }
        now = end
    }

    @Test fun anActionWaitsUntilItWasReadAloud() {
        actions.add("a", line("Texting Dana: hi")) { log.add("sent") }
        advance(0)
        assertEquals(listOf("say Texting Dana: hi"), log)
        assertTrue(actions.pending)
        advance(SpokenActions.CANCEL_MS)
        assertEquals(1, log.size)
        advance(5_000)
        assertEquals("sent", log.last())
        assertFalse(actions.pending)
    }

    @Test fun anActionWaitsForASlowVoiceAndCanStillBeCancelled() {
        reading = true
        actions.add("a", line("one")) { log.add("did one") }
        advance(60_000)
        assertEquals(listOf("say one"), log)
        assertTrue(actions.pending)
        reading = false
        advance(SpokenActions.CANCEL_MS)
        assertEquals("did one", log.last())
        reading = true
        actions.add("b", line("two")) { log.add("did two") }
        advance(60_000)
        assertTrue(actions.cancel())
        reading = false
        advance(60_000)
        assertFalse("did two" in log)
    }

    @Test fun theSecondActionNeverTalksOverTheFirst() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        advance(30_000)
        assertEquals(listOf("say one", "did one", "say two", "did two"), log)
    }

    @Test fun cancelDropsEverythingThatHasNotRun() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        advance(100)
        assertTrue(actions.cancel())
        advance(30_000)
        assertEquals(listOf("say one"), log)
        assertFalse(actions.cancel())
        // The user can ask for the same thing again right away.
        actions.add("a", line("one")) { log.add("did one") }
        advance(30_000)
        assertEquals("did one", log.last())
    }

    @Test fun aRepeatedRequestRunsOnce() {
        repeat(2) { actions.add("a", line("one")) { log.add("did one") } }
        advance(4_000)
        actions.add("a", line("one")) { log.add("did one") }
        advance(30_000)
        assertEquals(1, log.count { it == "did one" })
        actions.add("a", line("one")) { log.add("did one") }
        advance(30_000)
        assertEquals(2, log.count { it == "did one" })
    }
}
