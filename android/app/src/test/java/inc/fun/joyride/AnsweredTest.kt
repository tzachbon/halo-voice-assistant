package inc.`fun`.joyride.skydive

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AnsweredTest {
    private var asked = 0
    /** Answers the first times with [answers], and "none" is no answer at all. */
    private fun ask(vararg answers: String?) = runBlocking { asked = 0; answered<String>(50) { back -> answers[asked++].let { if (it != "none") back(it) } } }

    /** A slow phone says nothing about the page, and a refusal does. */
    @Test fun onlySilenceIsAskedAgain() {
        assertEquals("page" to false to 1, ask("page") to asked)
        assertEquals("page" to false to 2, ask("none", "page") to asked)
        assertEquals(null to false to 1, ask(null) to asked)
        assertEquals(null to false to 2, ask("none", null) to asked)
        assertEquals(null to true to 2, ask("none", "none") to asked)
    }
}
