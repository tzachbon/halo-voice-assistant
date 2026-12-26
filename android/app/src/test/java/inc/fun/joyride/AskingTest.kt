package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class AskingTest {
    private var now = 1_000L
    private val asking = Asking { now }

    /** Nobody asked anything, so it can only be about what Halo does. */
    @Test fun aNoWithoutAQuestionStops() {
        asking.began()
        for (no in listOf("no", "no no", "no, thanks", "\u05dc\u05d0", "I said no")) assertTrue(no, asking.drops(no, live = true))
        // More than a no is a request or a change.
        for (other in listOf("no, use the second address", "no, what time is it", "I don't know", "yes", "")) assertFalse(other, asking.drops(other, live = true))
    }

    /** The voice or Halo asked before the user began, so this is the answer. */
    @Test fun aNoToAQuestionStopsNothing() {
        asking.asked("Do you like soup?")
        asking.began()
        assertFalse(asking.drops("no", live = true))
        // Only this one can answer it.
        asking.answered(live = true)
        asking.began()
        assertTrue(asking.drops("no", live = true))
    }

    /** Nobody answers a question that they had not heard when they began. It still waits for the next sentence. */
    @Test fun aQuestionThatComesAfterTheNoBeganIsNotAnswered() {
        asking.began()
        asking.asked("Do you like soup?")
        assertTrue(asking.drops("no", live = true))
        asking.answered(live = true)
        assertTrue(asking.waits)
        asking.began()
        assertFalse(asking.drops("no", live = true))
    }

    /** The phone's own recognizer doesn't always say when the user begins, and it hears nothing while Halo asks. */
    @Test fun thePhonesOwnRecognizerHearsOnlyAnswers() {
        asking.asked("Which one?")
        assertFalse(asking.drops("no", live = false))
        asking.answered(live = false)
        assertTrue(asking.drops("no", live = false))
    }

    /** "Tell me what to write." has no question mark, and Halo needs the answer all the same. "Go home" is still no answer to it. */
    @Test fun anAnswerIsNeededWhateverTheSigns() {
        asking.asked("Tell me what to write.", needed = true)
        assertTrue(asking.needs && !asking.waits)
        // The voice reads it, and what it says on its own needs no answer.
        asking.asked("?")
        assertTrue(asking.needs && asking.waits)
        asking.began()
        asking.answered(live = true)
        assertFalse(asking.needs || asking.waits)
        asking.asked("Do you like soup?")
        assertTrue(asking.waits && !asking.needs)
        asking.asked("Which one?", needed = true)
        now += 60_000
        assertFalse(asking.needs)
    }

    /** A task can't go on without the answer, however long the user thinks. Only small talk of the voice is over soon. */
    @Test fun aTaskWaitsForItsAnswer() {
        var task: Int? = 1
        val asking = Asking({ task }) { now }
        fun later() { now += 60_000 }
        asking.asked("What should I write?", needed = true, by = 1)
        later()
        assertTrue(asking.needs && asking.open && !asking.waits)
        // "Hold on", or a question about something else.
        repeat(2) {
            asking.began()
            asking.answered(live = true)
            assertFalse(asking.open)
            asking.again(asking.number)
            later()
            assertTrue(asking.needs)
        }
        // Another task doesn't wait for it, and neither does one that is over.
        for (other in listOf(2, null)) { task = other; assertFalse("$other", asking.open) }
        task = 1
        asking.began()
        asking.answered(live = true)
        assertFalse(asking.open)
        // Nobody works on a task while this is asked.
        asking.asked("Want me to try again?", needed = true)
        assertTrue(asking.needs)
        later()
        assertFalse(asking.open)
    }

    /** The user already gives the answer while Halo still finds out that the sentence before was none. */
    @Test fun aQuickAnswerStillCounts() {
        val asking = Asking({ 1 }) { now }
        asking.asked("What should I write?", needed = true, by = 1)
        asking.began()
        asking.answered(live = true)
        asking.began()
        asking.again(asking.number)
        assertTrue(asking.needs)
        asking.answered(live = true)
        assertFalse(asking.open)
    }

    /** "How is the weather?" is still being sorted, so the question is as good as open. What comes now is no command and no plain no. */
    @Test fun aQuestionIsOpenUntilTheSentenceIsSorted() {
        var sorting = false
        val asking = Asking({ 1 }, { sorting }) { now }
        asking.asked("What should I write?", needed = true, by = 1)
        asking.began()
        asking.answered(live = true)
        assertTrue(!asking.open && asking.drops("no", live = true))
        sorting = true
        asking.began()
        assertTrue(asking.open)
        assertFalse(asking.drops("no", live = true))
    }

    /** Both sentences ended before the first one was sorted. That one is no answer and opens the question again, and the second one is the answer. */
    @Test fun anAnsweredQuestionDoesNotComeBack() {
        for (by in listOf(1, null)) {
            val asking = Asking({ 1 }) { now }
            asking.asked("What should I write?", needed = true, by = by)
            val first = asking.number
            repeat(2) { asking.began(); asking.answered(live = true) }
            asking.again(first)
            assertTrue(asking.needs)
            asking.met(first)
            assertFalse("$by", asking.open)
            asking.again(first)
            assertFalse("$by", asking.open)
            // A newer question is not the one that they answered, and it is not replaced by the old one.
            asking.asked("To which Dana?", needed = true, by = by)
            asking.met(first)
            assertTrue(asking.needs)
            asking.began()
            asking.answered(live = true)
            asking.again(first)
            assertFalse("$by", asking.open)
        }
    }

    /** However the task ended, "go home" is a command again at once. */
    @Test fun aQuestionEndsWithItsTask() {
        var task: Int? = null
        val asking = Asking({ task }) { now }
        // Halo still works while it asks, and the user can stop it in the middle of that.
        asking.asked("Which one?", needed = true, by = 1)
        assertTrue(asking.needs && asking.waits)
        asking.ended()
        assertFalse(asking.open)
        asking.asked("Which one?", needed = true, by = 1)
        task = 1
        assertTrue(asking.open)
        task = null
        asking.ended()
        assertFalse(asking.open)
        // A sentence that is still being sorted can't open it again.
        val old = asking.number
        task = 1
        asking.asked("Which one?", needed = true, by = 1)
        assertNotEquals(old, asking.number)
        val number = asking.number
        asking.began()
        asking.answered(live = true)
        asking.ended()
        asking.again(number)
        assertFalse(asking.open)
        // This one is not about a task.
        asking.asked("Do you like soup?")
        asking.ended()
        assertTrue(asking.waits)
    }

    /** "Tell me which one", and "no" is the answer. */
    @Test fun aNoAnswersWhatIsNeeded() {
        asking.asked("Tell me what to write.", needed = true)
        asking.began()
        assertFalse(asking.drops("no", live = true))
    }

    @Test fun anOldQuestionIsOver() {
        asking.asked("Do you like soup?")
        asking.began()
        now += 60_000
        assertFalse(asking.waits)
        assertTrue(asking.drops("no", live = true))
        // News is no question, and takes none back.
        asking.asked("Do you like soup?")
        asking.asked("Sent.")
        assertTrue(asking.waits)
    }

    /** A tap on the card is an answer too, so what the user says next is a request of its own. */
    @Test fun aTapEndsTheQuestion() {
        asking.asked("Should I send it?")
        assertTrue(asking.waits)
        asking.over()
        assertFalse(asking.waits)
        asking.began()
        assertTrue(asking.drops("no", live = true))
    }
}
