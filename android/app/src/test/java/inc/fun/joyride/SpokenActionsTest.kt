package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class SpokenActionsTest {
    private var now = 1_000L
    private var queue = listOf<Pair<Long, () -> Unit>>()
    private val log = mutableListOf<String>()
    private var told: (Boolean) -> Unit = {}
    private var speaking = false
    private val actions = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
        { line, done -> log.add("say ${line.english}"); told = done }, { speaking }, Line("refused", "refused"))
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

    /** The words can come after the time is over, and could be a no. */
    @Test fun nothingRunsWhileTheUserTalks() {
        actions.add("a", line("one")) { log.add("did one") }
        read()
        advance(SpokenActions.CANCEL_MS - 100)
        actions.talking(true)
        advance(5_000)
        assertEquals(listOf("say one"), log)
        actions.talking(false)
        assertEquals("did one", log.last())
        actions.add("b", line("two")) { log.add("did two") }
        read()
        actions.talking(true)
        advance(5_000)
        actions.cancel()
        actions.talking(false)
        advance(60_000)
        assertFalse("did two" in log)
    }

    /** The user said yes to a text. The voice can add words to "Texting Dana", and that changes nothing about it. */
    @Test fun whatTheUserAgreedToRunsAlsoWhenItWasNotReadAsWritten() {
        actions.add("a", line("one"), agreed = true) { log.add("did one") }
        read(false)
        advance(SpokenActions.CANCEL_MS - 1)
        assertEquals(listOf("say one"), log)
        advance(1)
        assertEquals(listOf("say one", "did one"), log)
        actions.add("b", line("two"), agreed = true) { log.add("did two") }
        read(false)
        assertTrue(actions.cancel())
        advance(60_000)
        assertFalse("did two" in log)
    }

    @Test fun anActionThatCouldNotBeReadNeverRuns() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        read(false)
        // The next announcement waits until the user heard about the first.
        assertEquals(listOf("say one", "say refused"), log)
        assertTrue(actions.pending)
        read()
        read()
        advance(60_000)
        assertEquals(listOf("say one", "say refused", "say two", "did two"), log)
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

    @Test fun aGoodbyeWaitsForTheTextAndItsResult() {
        lateinit var known: () -> Unit
        val before = actions.sending()
        actions.add("a", line("one")) { log.add("did one"); known = actions.sending() }
        read()
        actions.afterwards { log.add("bye") }
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("say one", "did one"), log)
        actions.result { log.add("sent"); speaking = true }
        // An earlier text says nothing about this one.
        before()
        before()
        speaking = false
        actions.idle()
        assertEquals("sent", log.last())
        known()
        assertEquals("bye", log.last())
        actions.idle()
        assertEquals(1, log.count { it == "bye" })
    }

    @Test fun aGoodbyeIsForgottenWhenTheUserGoesOnAndFollowsACancel() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.afterwards { log.add("bye") }
        actions.stay()
        read()
        advance(30_000)
        assertEquals(listOf("say one", "did one"), log)
        actions.add("b", line("two")) { log.add("did two") }
        actions.afterwards { log.add("bye") }
        assertTrue(actions.cancel())
        actions.urgent { log.add("cancelled"); speaking = true }
        assertEquals("cancelled", log.last())
        speaking = false
        actions.idle()
        assertEquals(listOf("cancelled", "bye"), log.takeLast(2))
        actions.afterwards { log.add("at once") }
        assertEquals("at once", log.last())
        // "Stop" does not wait for the result of a message that already left.
        actions.sending()
        actions.afterwards { log.add("later") }
        assertEquals("at once", log.last())
        actions.afterwards(sent = false) { log.add("now") }
        assertEquals("now", log.last())
    }

    @Test fun answersAndResultsWaitForTheAnnouncementAndForEachOther() {
        actions.add("a", line("one")) { log.add("did one") }
        read()
        actions.reply("text") { log.add("old answer") }
        actions.reply("text") { log.add("answer"); speaking = true }
        actions.result { log.add("result") }
        // A pen stroke or a clear is not an answer.
        actions.reply(" ") { log.add("blank") }
        assertEquals(listOf("say one"), log)
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("say one", "did one", "answer"), log)
        speaking = false
        actions.idle()
        assertEquals("result", log.last())
        actions.reply("text") { log.add("next") }
        assertEquals("next", log.last())
    }

    @Test fun anAnswerWaitsForAResultButReplacesAnOlderAnswer() {
        actions.result { log.add("not sent"); speaking = true }
        actions.reply("text") { log.add("answer") }
        assertEquals(listOf("not sent"), log)
        speaking = false
        actions.idle()
        assertEquals("answer", log.last())
        speaking = true
        actions.reply("text") { log.add("newer") }
        assertEquals("newer", log.last())
    }

    @Test fun anAnnouncementWaitsForAResultAndCanBeCancelledMeanwhile() {
        actions.result { log.add("not sent"); speaking = true }
        actions.add("a", line("one")) { log.add("did one") }
        assertEquals(listOf("not sent"), log)
        assertTrue(actions.cancel())
        actions.urgent { log.add("cancelled") }
        assertEquals(listOf("not sent"), log)
        actions.add("b", line("two")) { log.add("did two") }
        speaking = false
        actions.idle()
        assertEquals("say two", log.last())
        read()
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("not sent", "say two", "did two", "cancelled"), log)
    }

    @Test fun aProgressNoteAfterAResultDoesNotDelayAnAnswer() {
        actions.result { log.add("opening"); speaking = true }
        speaking = false
        actions.idle()
        speaking = true
        actions.reply("text") { log.add("answer") }
        assertEquals(listOf("opening", "answer"), log)
    }

    @Test fun aRefusalCanBeCancelledAndCannotLoop() {
        actions.add("a", line("one")) { log.add("did one") }
        read(false)
        assertTrue(actions.cancel())
        read()
        actions.add("b", line("two")) { log.add("did two") }
        read(false)
        read(false)
        assertFalse(actions.pending)
        assertEquals(listOf("say one", "say refused", "say two", "say refused"), log)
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

    /** The last check for a user whose words can still be on their way. */
    private var checks = listOf<Pair<() -> Boolean, (Boolean) -> Unit>>()
    private val careful = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
        { line, done -> log.add("say ${line.english}"); told = done }, { speaking }, Line("refused", "refused")) { wanted, done -> checks = checks + (wanted to done) }
    private fun announced() {
        careful.add("a", line("one")) { log.add("did one") }
        read()
        advance(SpokenActions.CANCEL_MS)
    }

    @Test fun theLastCheckComesAfterTheTimeToCancel() {
        announced()
        advance(60_000)
        assertEquals(listOf("say one"), log)
        val (wanted, done) = checks.single()
        assertTrue(wanted())
        done(true)
        assertEquals(listOf("say one", "did one"), log)
    }

    @Test fun aNoDuringTheLastCheckCancels() {
        announced()
        val (wanted, done) = checks.single()
        assertTrue(careful.pending)
        assertTrue(careful.cancel())
        assertFalse(wanted())
        done(true)
        advance(60_000)
        assertEquals(listOf("say one"), log)
    }

    @Test fun withoutTheLastCheckNothingRunsAndTheUserHearsIt() {
        announced()
        checks.single().second(false)
        assertEquals(listOf("say one", "say " + Phrases.watchSilent.english), log)
        read()
        advance(60_000)
        assertFalse(careful.pending)
        assertFalse("did one" in log)
    }

    /** What was checked can wait again while the user talks, and then it isn't checked by an old answer. */
    @Test fun talkingDuringTheLastCheckIsHeardOut() {
        announced()
        careful.talking(true)
        checks.single().second(true)
        assertEquals(listOf("say one"), log)
        careful.talking(false)
        assertEquals("did one", log.last())
    }
}
