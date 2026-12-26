package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** When a talk ends by itself. [QuietTest] has the clock alone. */
class TalkLimitTest {
    private val limit = Outside().quiet(false)
    private val quiet = Quiet(0, Outside().longest())
    private fun over(seconds: Long, limit: Long = this.limit, busy: Boolean = false, talking: Boolean = false) = ending(quiet, seconds * 1_000, limit, busy, talking)

    @Test fun tenQuietMinutesEndIt() {
        assertNull(over(9 * 60 + 59))
        assertEquals(R.string.pill_timeout, over(10 * 60 + 1))
    }

    @Test fun twoQuietMinutesEndItWithoutAScreen() {
        assertNull(over(119, Outside().quiet(true)))
        assertEquals(R.string.pill_timeout, over(121, Outside().quiet(true)))
    }

    @Test fun workKeepsItOpenAndStartsTheTimeAgain() {
        for (now in 0L..3_600 step 5) assertNull(over(now, busy = true))
        assertNull(over(3_600 + 9 * 60 + 59))
        assertEquals(R.string.pill_timeout, over(3_600 + 10 * 60 + 1))
    }

    @Test fun twoHoursEndEverything() {
        for (now in 0L..7_199 step 5) assertNull(over(now, busy = true, talking = true))
        assertNull(over(7_199, busy = true, talking = true))
        assertEquals(R.string.pill_longest, over(7_201, busy = true, talking = true))
    }

    /** A noise can look like the beginning of a sentence at every look, and the end of a real one can get lost. */
    @Test fun aSentenceThatGoesOnIsWaitedForButNotForGood() {
        for (now in 0L..19 * 60 + 59 step 5) assertNull(over(now, talking = true))
        assertEquals(R.string.pill_timeout, over(20 * 60 + 1, talking = true))
    }

    @Test fun aNoiseStartsNoTimeAgain() {
        for (now in 0L..599 step 5) assertNull(over(now, talking = now % 10 == 0L))
        assertNull(over(600, talking = true))
        assertEquals(R.string.pill_timeout, over(605))
    }

    /** Everything that anyone says goes through [Said], so that alone starts the time again. */
    @Test fun onlyWordsStartTheTimeAgain() {
        var stirred = 0
        val said = Said().apply { stirs = { stirred++ } }
        said.open(Said.Who.YOU, "y1")
        said.close(Said.Who.YOU, "y1", " ")
        said.close(Said.Who.HALO, "h1", "")
        assertEquals(0, stirred)
        said.open(Said.Who.YOU, "y2")
        assertEquals(0, stirred)
        said.close(Said.Who.YOU, "y2", "hello")
        assertEquals(1, stirred)
        // An event that comes twice is one line.
        said.close(Said.Who.YOU, "y2", "hello")
        assertEquals(1, stirred)
        said.close(Said.Who.HALO, "h2", "Hi.")
        said.add(Said.Who.YOU, "tell me more")
        said.reads("Rome is warm.")
        assertEquals(4, stirred)
    }

    /** Also while one waits behind another. However each of them ends, nothing stays busy. */
    @Test fun aQuestionIsWorkUntilItEnds() {
        val answers = mutableListOf<CompletableDeferred<JSONObject>>()
        var failed = 0
        val talk = Talk(CoroutineScope(Dispatchers.Unconfined + SupervisorJob()), { ServerChat("https://example.com/v1", "", "some-model", "", Role.TALK) },
            { CompletableDeferred<JSONObject>().also(answers::add).await() }, { 0 }, { "" }, {}, { _, _ -> "" }, { _, _, _ -> }, {}, { _, _ -> failed++ })
        fun ask() = talk.ask(Request(Turn("t", 0, false, null, null), Lane.ASK, "What is Rome like?"))
        assertFalse(talk.busy)
        ask()
        ask()
        assertTrue(talk.busy)
        answers[0].complete(JSONObject("""{"choices":[{"message":{"content":"Warm."}}]}"""))
        assertTrue(talk.busy)
        answers[1].completeExceptionally(IOException())
        assertEquals(1, failed)
        assertFalse(talk.busy)
        ask()
        ask()
        assertTrue(talk.busy)
        talk.stop()
        assertFalse(talk.busy)
    }
}
