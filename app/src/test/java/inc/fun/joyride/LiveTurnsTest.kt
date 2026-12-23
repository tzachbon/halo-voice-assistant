package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LiveTurnsTest {
    private var asking = false
    private var now = 50_000L
    private val work = mutableListOf<Pair<String, String>>()
    private val sent = mutableListOf<JSONObject>()
    private val turns = LiveTurns({ asking }, Consent::closes, { request, said -> work.add(request to said); asking = false }, sent::add) { now }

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

    /** Without a channel the service would read it aloud, over Halo's own voice. */
    @Test fun notesAreNotForSaying() {
        turns.note("Halo asked something.")
        assertEquals("commentary", sent.last().getString("channel"))
    }

    private fun talk() = turns.event(JSONObject("""{"type":"output_transcript.added","item":{"text":"so"}}"""))
    private fun model(event: String) = turns.event(JSONObject("""{"type":"$event","turn":{"role":"assistant","transcript":"so"}}"""))

    @Test fun onlyHaloTalksWhileItAsks() {
        assertFalse(turns.quiet)
        turns.hush(true)
        assertTrue(turns.quiet)
        turns.hush(false)
        // The model said nothing meanwhile.
        assertFalse(turns.quiet)
    }

    @Test fun aSentenceFromDuringTheQuestionIsNeverHeardHalfway() {
        turns.hush(true)
        model("turn.created")
        talk()
        turns.hush(false)
        assertTrue(turns.quiet)
        talk()
        assertTrue(turns.quiet)
        model("turn.done")
        assertFalse(turns.quiet)
        // The next sentence is heard also when the end of the last one never came.
        talk()
        turns.hush(true)
        turns.hush(false)
        assertTrue(turns.quiet)
        model("turn.created")
        assertFalse(turns.quiet)
        // And it is never silent for good.
        talk()
        turns.hush(true)
        turns.hush(false)
        now += 10_000
        assertFalse(turns.quiet)
    }

    @Test fun longTextIsSentInParts() {
        val text = List(300) { "\u05e9\u05dc\u05d5\u05dd$it" }.joinToString(" ")
        val parts = LiveTurns.chunks(text)
        assertTrue(parts.size > 1 && parts.all { it.toByteArray().size <= 500 })
        assertEquals(text.replace(" ", ""), parts.joinToString("").replace(" ", ""))
    }

    @Test fun theCallHoldsNoTypeOrInputBlock() {
        val session = LiveCall.body("v=0").getJSONObject("session")
        assertEquals("client", session.getJSONObject("delegation").getString("type"))
        // The service answers 403 to a session with either of these.
        assertFalse(session.has("type") || session.getJSONObject("audio").has("input"))
    }
}
