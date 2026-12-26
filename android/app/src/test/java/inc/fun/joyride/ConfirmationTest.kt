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

    /** The card that was there when the user began, or no card but the request for exactly this. A no to another card is none. */
    @Test fun aNoBelongsToItsOwnCard() {
        val (card, other) = Any() to Any()
        fun turn(number: Int, shown: Any?, change: Turn.() -> Unit = {}) = Turn("$number", 0, false, null, null).also { it.number = number; it.card = shown; it.change() }
        val question = Question(false, listOf("Dana")) {}
        assertTrue(question.meets(turn(5, card), card))
        assertFalse("nobody asked for it", question.meets(turn(5, null), card))
        question.job = Job(Request(turn(3, null), Lane.PHONE, "text Dana"))
        assertTrue("while it was prepared", question.meets(turn(4, null), card))
        assertFalse("before the request", question.meets(turn(2, null), card))
        assertFalse(question.meets(turn(5, other), card))
        assertFalse(question.meets(turn(5, card), null))
        // The voice or a task had asked something else.
        assertFalse(question.meets(turn(4, null) { chatted = true }, card) || question.meets(turn(4, null) { expected = true }, card))
        assertFalse("nobody saw it begin", question.meets(turn(5, card) { unseen() }, card))
    }

    /** It can name the person on the card and nobody else. With "don't" in it, it sounds like a stop. */
    @Test fun aNoCanNameWhoItIsFor() {
        val text = Question(false, listOf("Dana Levi", "Dana")) {}
        for (words in listOf("don't text Dana", "don't send it to Dana Levi", "don't tell her")) assertTrue(words, text.refused(words) && text.forbidden(words, besides = true))
        for (words in listOf("don't text Robert", "don't call Dana", "no, call Dana", "no, phone her")) assertFalse(words, text.refused(words) || text.forbidden(words, besides = true) || text.agreed(words))
        assertFalse("the text is all there is", text.forbidden("don't text Dana", besides = false))
        val note = Question(false, null) {}
        for (besides in listOf(true, false)) {
            assertTrue(note.forbidden("don't save that", besides))
            for (words in listOf("stop", "cancel", "never mind")) assertFalse(words, note.forbidden(words, besides))
        }
        assertFalse("a press ends with its task", Question(false, listOf("Dana"), presses = true) {}.forbidden("don't send it", besides = true))
    }

    /** The card has the name from the contacts, and the user can say it in the other alphabet. */
    @Test fun aNoCanNameThemAsTheRequestDid() {
        val call = Question(true, listOf("Dana Levi", "Dana")) {}
        assertFalse(call.refused("לא להתקשר לדנה"))
        call.job = Job(Request(Turn("a", 0, false, null, null), Lane.PHONE, "תתקשרי לדנה"))
        for (words in listOf("לא להתקשר לדנה", "אל תתקשרי לדנה", "don't call Dana Levi")) assertTrue(words, call.refused(words))
        assertFalse(call.refused("אל תתקשרי לרוברט"))
        call.job = Job(Request(Turn("a", 0, false, null, null), Lane.PHONE, "call Dana and Robert"))
        assertTrue(call.refused("don't call Dana"))
        assertFalse("Robert is someone else", call.refused("don't call Robert"))
        call.job = Job(Request(Turn("a", 0, false, null, null), Lane.PHONE, "call my wife"))
        assertTrue(call.refused("don't call my wife"))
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
