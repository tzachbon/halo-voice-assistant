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

    /** "Tell me which one." can be answered with a no, so that is no stop. */
    @Test fun aNoAnswersWhatIsNeeded() {
        asking.asked("Tell me which one.", needed = true)
        asking.began()
        assertFalse(asking.drops("no", live = true))
        now += 60_000
        assertTrue(asking.drops("no", live = true))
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
