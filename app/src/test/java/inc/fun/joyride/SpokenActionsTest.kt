package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class SpokenActionsTest {
    private var now = 1_000L
    private var queue = listOf<Pair<Long, () -> Unit>>()
    private val log = mutableListOf<String>()
    private var told: (Boolean) -> Unit = {}
    private val actions = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
        { line, done -> log.add("say ${line.english}"); told = done }, { log.add("refused") })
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

    private fun read(ok: Boolean = true) = told.also { told = {} }(ok)

    @Test fun anActionWaitsUntilItWasReadAloudAndLeavesTimeToCancel() {
        actions.add("a", line("one")) { log.add("did one") }
        advance(60_000)
        assertEquals(listOf("say one"), log)
        assertTrue(actions.pending)
        read()
        advance(SpokenActions.CANCEL_MS - 1)
        assertEquals(listOf("say one"), log)
        advance(1)
        assertEquals("did one", log.last())
        assertFalse(actions.pending)
    }

    @Test fun anActionThatCouldNotBeReadNeverRuns() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        read(false)
        read()
        advance(60_000)
        assertEquals(listOf("say one", "refused", "say two", "did two"), log)
        // It never ran, so the user can ask again.
        actions.add("a", line("one")) { log.add("did one") }
        assertEquals("say one", log.last())
    }

    @Test fun theSecondActionNeverTalksOverTheFirst() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        read()
        advance(30_000)
        read()
        advance(30_000)
        assertEquals(listOf("say one", "did one", "say two", "did two"), log)
    }

    @Test fun cancelDropsEverythingThatHasNotRun() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        val late = told
        read()
        advance(100)
        assertTrue(actions.cancel())
        late(true)
        advance(30_000)
        assertEquals(listOf("say one"), log)
        assertFalse(actions.cancel())
        // The user can ask for the same thing again right away.
        actions.add("a", line("one")) { log.add("did one") }
        read()
        advance(30_000)
        assertEquals("did one", log.last())
    }

    @Test fun aRepeatedRequestRunsOnceEvenWithAnotherInBetween() {
        for (key in listOf("a", "a", "b", "a")) actions.add(key, line(key)) { log.add("did $key") }
        repeat(2) { read(); advance(SpokenActions.CANCEL_MS) }
        actions.add("a", line("a")) { log.add("did a") }
        assertEquals(listOf("say a", "did a", "say b", "did b"), log)
        advance(30_000)
        actions.add("a", line("a")) { log.add("did a") }
        assertEquals("say a", log.last())
    }
}
