package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.junit.Assert.*
import org.junit.Test

class ConfirmationTest {
    private var now = 1_000L
    private val confirmation = Confirmation { now }
    private val first = Question(true, listOf("Dana")) {}
    private val second = Question(false, listOf("Dana")) {}

    /** The user unlocks the phone in the middle of it. The yes began when there was no screen, so it presses nothing there. A text needs no screen. */
    @Test fun aYesFromALockedPhonePressesNothing() {
        for (away in listOf(false, true)) for (presses in listOf(false, true)) {
            val question = Question(false, listOf("Dana"), presses = presses) {}
            val turn = Turn("a", 0, false, question, null).apply { phone(away, away) }
            assertEquals("$away $presses", !(away && presses), question.agreed(Request(turn, null, "yes, send it")))
        }
    }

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
    /** The user can tap Add and go on talking. Halo can't take an event back, so a no or another time has to stop it. */
    @Test fun wordsAfterTheYesStopAnEvent() {
        val line = "Should I add Lunch to your main calendar: Friday, 25 December, 13:00 to 14:00?"
        val event = Question(false, null, yes = Consent::adds, late = Phrases.eventNotAdded) {}
        for (words in listOf("no", "no, make it three", "make it three", "wait", "לא, בשלוש", "yes, but at three")) assertFalse(words, event.lets(words, line))
        for (words in listOf("yes", "yes, add it", "thanks", "כן, תוסיף")) assertTrue(words, event.lets(words, line))
        assertEquals("A press says that it could not press", Phrases.notPressed, Question(false, listOf("Dana"), presses = true) {}.late)
        assertNull("A note can be deleted again, so it is saved at once", Question(false, null) {}.late)
    }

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
