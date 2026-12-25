package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.json.JSONObject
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
            assertFalse(each, Consent.halts(each) || Consent.closes(each) || Consent.drops(each) || Consent.goOn(each) || Consent.presses(each))
            assertFalse(each, Consent.objects(each) || Consent.declines(each) || Consent.keeps(each))
            for (call in listOf(true, false)) assertFalse(each, Consent.agrees(each, call, listOf("Dana Levi")) || Consent.refuses(each, call))
        }
    }

    /** Other providers get this, so it has the user's own words and nothing from the screen or a model. */
    @Test fun theProgressShowsNothingFromTheScreen() {
        val errand = Errand()
        assertEquals("", errand.progress())
        errand.begin("copy the oven times\n(Then Halo said: \"Which book?\")", more = false)
        errand.said("copy the oven times")
        errand.keep("Plum cake: 35 minutes")
        errand.plan(listOf("Walnut bread"))
        errand.did("the button in Pelican was pressed")
        assertEquals("The user asked: \"copy the oven times\". 0 of 1 parts are done. It is not finished.", errand.progress())
        errand.after(ToolCall("c1", "reply", JSONObject("""{"text":"Which page of Pelican?","next":"wait"}""")), "finished", first = true, over = false, announced = false, told = "")
        errand.progress().let {
            assertTrue(it, it.endsWith("It waits for the user's answer."))
            for (hidden in listOf("Plum", "Pelican", "book", "Walnut")) assertFalse(it, hidden in it)
        }
        // A correction belongs to the same task, and its words can't look like the end of the line.
        errand.begin("all", more = true)
        errand.said("only \"three\"\nof them")
        assertEquals("The user asked: \"copy the oven times\", then \"only 'three' of them\". 0 of 1 parts are done. It is not finished.", errand.progress())
        for (i in 1..20) errand.said("and $i " + "x".repeat(500))
        assertTrue("${errand.progress().length}", errand.progress().length < 2_000 && "copy the oven times" in errand.progress() && "and 20" in errand.progress())
        errand.close()
        assertEquals("", errand.progress())
        // The next task has nothing of the last one.
        errand.begin("open the clock", more = false)
        errand.said("open the clock")
        assertEquals("The user asked: \"open the clock\". It is not finished.", errand.progress())
    }
}
