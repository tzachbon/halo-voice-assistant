package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class ConfirmationTest {
    private var now = 1_000L
    private val confirmation = Confirmation { now }
    private val first = Question(true, listOf("Dana")) {}
    private val second = Question(false, listOf("Dana")) {}

    @Test fun aQuestionCountsOnceAndOnlyAfterItWasRead() {
        val asked = confirmation.ask(first)
        assertFalse(confirmation.drop())
        asked.read()
        assertNull(confirmation.take())
        confirmation.ask(first).read()
        assertSame(first, confirmation.take())
        assertNull(confirmation.take())
    }

    /** Such as a no that was not understood, a mute or a cancel. A later yes is about something else. */
    @Test fun aMissedAnswerEndsTheQuestion() {
        confirmation.ask(first).read()
        assertTrue(confirmation.drop())
        assertFalse(confirmation.drop())
        assertNull(confirmation.take())
    }

    @Test fun aQuestionThatWaitedTooLongIsNotAskedAnymore() {
        val waiting = confirmation.ask(first)
        // The user said something else before Halo could read it.
        assertNull(confirmation.take())
        assertFalse(waiting.current)
        waiting.read()
        assertNull(confirmation.take())
    }

    @Test fun onlyTheNewestQuestionCounts() {
        val old = confirmation.ask(first)
        val new = confirmation.ask(second)
        new.read()
        old.read()
        assertSame(second, confirmation.take())
    }

    @Test fun anotherLineEndsAQuestionThatWasReadButNotOneThatWaits() {
        confirmation.ask(first).read()
        confirmation.close()
        assertNull(confirmation.take())
        val waiting = confirmation.ask(second)
        confirmation.close()
        waiting.read()
        assertSame(second, confirmation.take())
    }

    @Test fun aYesCountsOnlyForTheQuestionItBeganUnder() {
        fun yes(under: Question?) = Request(Turn("t", 0, false, under, null), Lane.PHONE, "yes")
        assertTrue(second.agreed(yes(second)))
        assertFalse(second.agreed(yes(first)))
        assertFalse(second.agreed(yes(null)))
        assertFalse(second.agreed(Request(Turn("t", 0, false, second, null), Lane.PHONE, "no")))
    }

    /** Halo says once that it needs a tap, also when more of the question arrives. */
    @Test fun aQuestionThatNeedsATapIsOver() {
        val asked = confirmation.ask(first)
        asked.read()
        asked.unread()
        assertFalse(asked.current)
        asked.read()
        assertNull(confirmation.take())
    }

    @Test fun anOldQuestionExpires() {
        confirmation.ask(first).read()
        now += 30_000
        assertNull(confirmation.take())
    }
}
