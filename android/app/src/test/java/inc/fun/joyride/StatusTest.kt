package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.junit.Assert.*
import org.junit.Test

class StatusTest {
    private val questions = listOf("How far are you?", "Okay, how far along are you now?", "What are you doing?", "What are you working on right now?", "What's the status?", "Status update, please.",
        "Are you done yet?", "Are you still working on it?", "Is it finished?", "Have you finished?", "What's left?", "How much longer?", "What's taking so long?", "Where are you with that?", "Where are you up to?", "What have you done so far?", "What's done?", "מה עשית עד עכשיו?",
        "מה אתה עושה?", "סיימת?", "סיימת כבר?", "כמה נשאר?", "איפה זה עומד?", "זה מוכן?", "עוד כמה זמן?")

    @Test fun onlyAWholeQuestionAboutTheProgressCounts() {
        for (each in questions) assertTrue(each, Status.asks(each))
        for (other in listOf("", "yes", "stop", "how far is it to Rome", "what are you doing tomorrow", "ask Dana what are you doing", "are you done, then call Dana", "is it finished or should I wait", "how is it going",
            "open the clock", "what time is it", "where are you", "what have you done to my phone", "tell her I'm done", "מה המצב", "מה אתה עושה מחר", "תשאל את דנה מה היא עושה")) assertFalse(other, Status.asks(other))
    }

    /** Otherwise a stop, a goodbye or a yes would be taken for a question, because this is asked first. */
    @Test fun noneOfThemIsAnAnswer() {
        for (each in questions) {
            assertFalse(each, Consent.closes(each) || Consent.objects(each) || Consent.declines(each) || Consent.presses(each) || Consent.keeps(each))
            for (call in listOf(true, false)) assertFalse(each, Consent.agrees(each, call, listOf("Dana Levi")) || Consent.refuses(each, call))
        }
    }
}
