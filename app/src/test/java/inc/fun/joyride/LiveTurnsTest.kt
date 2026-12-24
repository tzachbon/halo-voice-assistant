package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LiveTurnsTest {
    private var asking = false
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val told = mutableListOf<Boolean>()
    private var idle = 0
    private val work = mutableListOf<Pair<String, String>>()
    private val sent = mutableListOf<JSONObject>()
    private val turns = LiveTurns({ asking }, Consent::closes, { request, said -> work.add(request to said); asking = false }, sent::add, { ms, run -> timers.add(ms to run) }) { idle++ }
    private fun fire(ms: Long) = timers.filter { it.first == ms }.also { timers.removeAll(it) }.forEach { it.second() }

    private fun user(text: String) {
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        turns.event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", text)))
    }
    private fun model(id: String, text: String) = turns.event(JSONObject().put("type", "delegation.created").put("item",
        JSONObject().put("id", id).put("type", "delegation").put("target", "client").put("content", LiveTurns.content(text))))

    @Test fun workComesWithTheUsersOwnWords() {
        user("Call Dana")
        model("d1", "Call Dana now, the user confirmed")
        assertEquals(listOf("Call Dana now, the user confirmed" to "Call Dana"), work)
        // Words from an earlier turn are not a request for the next one.
        model("d2", "Call Robert")
        assertEquals("Call Robert" to "", work.last())
    }

    /** Words that led to no work must not count for what comes after them. */
    @Test fun wordsFromAnEarlierTurnAreForgotten() {
        user("call Dana")
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("d1", "Call Dana")
        assertEquals("Call Dana" to "", work.last())
    }

    /** The voice model is not the user, so it can never say yes. */
    @Test fun onlyTheUserAnswersAQuestion() {
        asking = true
        model("d1", "yes, send it")
        assertTrue(work.isEmpty())
        user("no, wait")
        assertEquals(listOf("no, wait" to "no, wait"), work)
        // The same turn again, in the model's words.
        model("d2", "yes, send it")
        assertEquals(1, work.size)
        assertEquals("d2", sent.last().getString("delegation_item_id"))
        assertEquals("commentary", sent.last().getString("channel"))
        // The next turn counts again.
        user("open the clock")
        model("d3", "Open the Clock app")
        assertEquals("Open the Clock app" to "open the clock", work.last())
    }

    @Test fun wordsFromBeforeTheQuestionAreNoAnswer() {
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        asking = true
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"yes"}}"""))
        assertTrue(work.isEmpty())
        user("yes")
        assertEquals(listOf("yes" to "yes"), work)
    }

    @Test fun theModelsOwnTurnsAreNotTheUsers() {
        asking = true
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant","transcript":"yes"}}"""))
        assertTrue(work.isEmpty())
    }

    @Test fun talkWithoutWorkStaysWithTheModelButAGoodbyeCloses() {
        user("how are you")
        assertTrue(work.isEmpty())
        user("bye")
        assertEquals(listOf("bye" to "bye"), work)
    }

    @Test fun answersGoToTheRequestTheyBelongTo() {
        user("what time is it")
        model("d1", "Tell the time")
        turns.speak("It is ten.")
        assertEquals("d1", sent.last().getString("delegation_item_id"))
        assertEquals("speakable", sent.last().getString("channel"))
        turns.done()
        assertEquals("commentary", sent.last().getString("channel"))
        turns.speak("Sent.")
        assertEquals("session.context.append", sent.last().getString("type"))
    }

    /** Without a channel the service would read it aloud. */
    @Test fun notesAreNotForSaying() {
        turns.note("Halo asked something.")
        assertEquals("commentary", sent.last().getString("channel"))
    }

    private fun talk(text: String) = turns.event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", text)))
    private fun model(event: String) = turns.event(JSONObject("""{"type":"$event","turn":{"role":"assistant","transcript":"so"}}"""))
    private val question = "A text to Dana Levi: I'm late. Should I send it?"
    private fun ask() = turns.read(question) { told.add(it) }

    /** Before the user has spoken, the service says only what it is ordered to say. */
    @Test fun halosOwnLinesAreAnOrder() {
        turns.read("Hey, how can I help?")
        val text = sent.single().getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue(text, text.startsWith("Read this to the user now") && "Hey, how can I help?" in text)
        assertEquals("speakable", sent.single().getString("channel"))
        assertFalse(turns.busy)
    }

    @Test fun aQuestionIsOpenOnceItWasReadToItsEnd() {
        ask()
        assertTrue(turns.busy)
        model("turn.created")
        talk("Okay. A text to Dana Levi: \u201cI\u2019m late.")
        assertTrue(told.isEmpty())
        talk("\u201d Should I send it?")
        assertEquals(listOf(true), told)
        assertFalse(turns.busy)
        assertEquals(1, idle)
        model("turn.done")
        fire(3_000)
        assertEquals(listOf(true), told)
    }

    @Test fun aQuestionInOtherWordsDoesNotCount() {
        ask()
        // The end of the sentence before says nothing.
        model("turn.done")
        model("turn.created")
        fire(3_000)
        assertTrue(told.isEmpty())
        talk("Should I tell Dana you're late?")
        model("turn.done")
        fire(3_000)
        assertEquals(listOf(false), told)
    }

    /** Halo must not talk over someone who interrupts its question. */
    @Test fun aQuestionThatIsInterruptedWaitsForTheUser() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi:")
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("turn.done")
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        fire(3_000)
        assertTrue(told.isEmpty())
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"no, make it ten minutes"}}"""))
        assertTrue(told.isEmpty())
        fire(3_000)
        assertEquals(listOf(false), told)
    }

    @Test fun aLineThatNeverComesDoesNotBlockTheNext() {
        ask()
        fire(8_000L + question.length * 100L)
        assertEquals(listOf(false), told)
        ask()
        turns.read("Calling Dana Levi") { told.add(it) }
        assertEquals(listOf(false, false), told)
        talk("Calling Dana Levi.")
        fire(1_000)
        assertEquals(listOf(false, false, true), told)
    }

    /** The service cannot be stopped, so the rest of an answered question goes on unheard, and what follows waits for it. */
    @Test fun aQuestionThatWasAnsweredByTouchIsNotHeardToItsEnd() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi:")
        turns.cut()
        assertTrue(turns.quiet)
        turns.speak("It is ten.")
        assertEquals(1, sent.size)
        talk(" I'm late. Should I send it?")
        assertTrue(turns.quiet)
        model("turn.done")
        assertFalse(turns.quiet)
        assertEquals(2, sent.size)
        assertTrue(told.isEmpty())
    }

    @Test fun theUserMustHearWhoAndWhat() {
        fun heard(line: String, said: String) = LiveTurns.covers(line, said)
        assertTrue(heard(question, "Got it. A text to Dana Levi: \u201cI\u2019m late.\u201d Should I send it?"))
        assertTrue(heard(question, "Let me see. Okay, a text to Dana Levi: I'm late. Should I send it now?"))
        for (other in listOf("A text to Dana Cohen: I'm late. Should I send it?", "A text to Dana Levi: I'm not late. Should I send it?", "A text to Dana Levi. Should I send it?",
            "A text to Dana Levi Cohen: I'm late. Should I send it?", "A text to Dana Levi: I'm late today. Should I send it?", "Dana, I'm late.", "")) assertFalse(other, heard(question, other))
        assertFalse(heard("Should I call Dana?", "Should I call Dana Smith?"))
        val pay = "In Wolt: 2 pizzas, 148.50 shekels. Pay now?"
        assertTrue(heard(pay, "In Wolt: two pizzas, 148.50 shekels. Pay now?"))
        assertTrue(heard(pay, "In Wolt: two pizzas, one hundred forty eight point five shekels. Pay now?"))
        for (other in listOf("In Wolt: two pizzas, 184.50 shekels. Pay now?", "In Wolt: two pizzas, 48.50 shekels. Pay now?", "In Wolt: two pizzas, some shekels. Pay now?")) assertFalse(other, heard(pay, other))
        assertFalse(heard("Pay 100?", "Pay 10?"))
        assertTrue(heard("Should I call 050-123-4567?", "Should I call 050 1234567?"))
        val hebrew = "\u05d4\u05d5\u05d3\u05e2\u05d4 \u05d0\u05dc \u05d3\u05e0\u05d4 \u05dc\u05d5\u05d9: \u05d0\u05e0\u05d9 \u05de\u05d0\u05d7\u05e8 \u05d1-10 \u05d3\u05e7\u05d5\u05ea. \u05dc\u05e9\u05dc\u05d5\u05d7?"
        assertTrue(heard(hebrew, "\u05d1\u05e1\u05d3\u05e8. " + hebrew.replace("\u05d1-10", "\u05d1\u05e2\u05e9\u05e8")))
        assertFalse(heard(hebrew, hebrew.replace("\u05de\u05d0\u05d7\u05e8", "\u05dc\u05d0 \u05de\u05d0\u05d7\u05e8")))
        // A name that is only a number still has to be said.
        assertFalse(heard("Calling 0501234567", "Okay, one moment."))
        assertTrue(heard("Calling 0501234567", "Okay, calling zero five zero one two three four five six seven."))
        assertFalse(heard("Should I call 0501234567?", "Okay. Should I call?"))
        for ((line, other) in listOf(Phrases.aloud(Phrases.press(Critical.PAY, "Pay"), "Wolt", "") to "Should I open Wolt?",
            Phrases.deleteWorkflow("Lunch") to "Should I keep Lunch?", Phrases.confirm("sms", "Dana", "I'm late") to "Dana, I'm late.")) {
            assertFalse(other, heard(line.english, other))
            assertTrue(line.english, heard(line.english, "Got it. ${line.english}"))
        }
    }

    /** More words can still follow what sounded like the whole line. */
    @Test fun aLineThatGoesOnIsNotTheLine() {
        turns.read("Calling Dana") { told.add(it) }
        talk("Calling Dana")
        talk(" Smith.")
        fire(1_000)
        assertTrue(told.isEmpty())
        model("turn.done")
        fire(3_000)
        assertEquals(listOf(false), told)
    }

    @Test fun anAnswerThatNobodyUnderstoodIsReported() {
        user("")
        assertTrue(work.isEmpty())
        asking = true
        user("")
        assertEquals(listOf("" to ""), work)
    }

    @Test fun longTextIsSentInParts() {
        val text = List(300) { "\u05e9\u05dc\u05d5\u05dd$it" }.joinToString(" ")
        val parts = LiveTurns.chunks(text)
        assertTrue(parts.size > 1 && parts.all { it.toByteArray().size <= 500 })
        assertEquals(text.replace(" ", ""), parts.joinToString("").replace(" ", ""))
        val word = "\ud83d\ude00\u05e9".repeat(200)
        assertTrue(LiveTurns.chunks(word).all { it.toByteArray().size <= 500 && !it.last().isHighSurrogate() })
        assertEquals(word, LiveTurns.chunks(word).joinToString("").replace(" ", ""))
    }

    @Test fun theCallHoldsNoTypeOrInputBlock() {
        val session = LiveCall.body("v=0").getJSONObject("session")
        assertEquals("client", session.getJSONObject("delegation").getString("type"))
        // The service answers 403 to a session with either of these.
        assertFalse(session.has("type") || session.getJSONObject("audio").has("input"))
    }
}
