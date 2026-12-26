package inc.`fun`.joyride.skydive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class TalkTest {
    private class Sent(body: JSONObject) {
        // The chat goes on using the same object.
        val body = JSONObject(body.toString())
        val answer = CompletableDeferred<JSONObject>()
        val messages get() = body.getJSONArray("messages").let { all -> List(all.length(), all::getJSONObject) }
        val text: String get() = messages.last().getJSONArray("content").getJSONObject(0).getString("text")
        val results get() = messages.filter { it.getString("role") == "tool" }.map { it.getString("content") }
    }
    private var round = 0
    private val sent = mutableListOf<Sent>()
    /** What Halo did, in this order. */
    private val log = mutableListOf<String>()
    private val passed = mutableListOf<Request>()
    private val chat = ServerChat("https://example.com/v1", "", "some-model", "\n- Battery: 80%", Role.TALK)
    private var found: CompletableDeferred<String>? = null
    private var breaks = false
    private val talk = Talk(CoroutineScope(Dispatchers.Unconfined + SupervisorJob()), { chat }, { body ->
        // Halo closes the connection on a stop, and that can look like a broken one.
        try { Sent(body).also(sent::add).answer.await() } catch (e: CancellationException) { throw if (breaks) IOException() else e }
    }, { round },
        { "" }, { log.add("marked") }, { words, day -> log.add("looked up $words, $day"); found?.await() ?: "We talked about Rome." },
        { text, sources -> log.add("said $text" + sources.joinToString("") { " (${it.title}, ${it.url})" }) }, { log.add("phone"); passed.add(it) }, { _, e -> log.add("failed ${e.javaClass.simpleName}") })

    private fun question(said: String, locked: Boolean = false, moved: Boolean = false) = Request(Turn("t", round, locked, null, null), Lane.ASK, said, moved)
    private fun answer(text: String, vararg calls: Pair<String, String>, more: JSONObject.() -> Unit = {}) = JSONObject().put("choices", JSONArray().put(JSONObject()
        .put("message", JSONObject().put("content", text).apply { if (calls.isNotEmpty()) put("tool_calls", JSONArray(calls.mapIndexed { i, (name, arguments) ->
            JSONObject().put("id", "c${sent.size}-$i").put("function", JSONObject().put("name", name).put("arguments", arguments)) })) }.apply(more))))
    private operator fun Sent.invoke(answer: JSONObject) { this.answer.complete(answer) }
    private val usePhone = "use_phone" to """{"change":false}"""
    private val pastTalks = "past_talks" to """{"words":"Rome","day":""}"""

    @Test fun aQuestionIsAnswered() {
        talk.ask(question("What is Rome like?"))
        assertEquals("What is Rome like?", sent.single().text)
        assertTrue(log.isEmpty())
        sent[0](answer("Warm, and full of people."))
        assertEquals(listOf("said Warm, and full of people."), log)
        // The next one knows the first.
        talk.ask(question("And in May?"))
        assertTrue("Warm" in sent[1].body.toString() && "What is Rome like?" in sent[1].body.toString())
    }

    /** It learns what the talk is about from the chat, so an answer has to be there first. */
    @Test fun oneQuestionAfterTheOther() {
        for (said in listOf("one", "two", "three")) talk.ask(question(said))
        assertEquals(listOf("one"), sent.map { it.text })
        sent[0](answer("First."))
        assertEquals(listOf("one", "two"), sent.map { it.text })
        sent[1].answer.completeExceptionally(IOException())
        assertEquals("three", sent[2].text)
        sent[2](answer("Third."))
        assertEquals(listOf("said First.", "failed IOException", "said Third."), log)
    }

    /** The same request for a server and for the ChatGPT plan. It never gets a picture or a tool of the phone side. */
    @Test fun itsRequestHasOnlyItsOwnToolAndNoPicture() {
        talk.ask(question("What is Rome like?"))
        val body = sent.single().body
        assertEquals("[\"use_phone\"]", JSONArray(body.getJSONArray("tools").let { all -> List(all.length()) { all.getJSONObject(it).getJSONObject("function").getString("name") } }).toString())
        assertEquals("[\"change\"]", JSONArray(body.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getJSONObject("parameters").getJSONObject("properties").keys().asSequence().toList()).toString())
        assertEquals("auto", body.getString("tool_choice"))
        assertFalse("image" in body.toString())
        assertTrue(body.getJSONArray("messages").getJSONObject(0).getString("content").let { it.startsWith(Talk.PROMPT) && it.length > "\n- Battery: 80%".length && "80%" in it })
        val plan = PlanChat.request(body, Role.TALK)
        assertEquals("use_phone", plan.getJSONArray("tools").getJSONObject(0).getString("name"))
        assertEquals("medium", plan.getJSONObject("reasoning").getString("effort"))
        // The words must not come from the model.
        assertTrue(listOf("text", "words", "request", "who").none { it in ServerChat.fields("discuss") } && ServerChat.known("discuss") == "discuss")
    }

    @Test fun usePhonePassesOnTheUsersOwnWords() {
        for (change in listOf(false, true)) {
            passed.clear()
            log.clear()
            val mine = question("send that to Dana")
            talk.ask(mine)
            sent.last()(answer("I'll call Robert for you.", "use_phone" to """{"change":$change,"text":"call Robert"}"""))
            assertEquals(listOf("phone"), log)
            val request = passed.single()
            assertEquals("send that to Dana", request.said)
            assertEquals(if (change) Lane.CHANGE else Lane.PHONE, request.lane)
            assertTrue(request.moved)
            assertSame(mine.turn, request.turn)
        }
        // Every call has its result before the next request.
        talk.ask(question("And in May?"))
        assertEquals(2, sent.last().results.size)
    }

    @Test fun aRequestChangesSidesOnce() {
        talk.ask(question("What is Rome like?", moved = true))
        sent[0](answer("", usePhone))
        assertTrue("$log", log.isEmpty())
        assertTrue(sent[1].results.single(), "answer" in sent[1].results.single())
        assertTrue("What is Rome like?" in sent[1].text)
        sent[1](answer("Warm."))
        assertEquals(listOf("said Warm."), log)
    }

    @Test fun aLockedQuestionNeverReachesThePhoneOrOldTalks() {
        talk.ask(question("What did we say about Rome?", locked = true))
        sent[0](answer("", pastTalks, usePhone))
        assertTrue("$log", log.isEmpty())
        assertEquals(2, sent[1].results.size)
        // Only a watch without a PIN locks a question here.
        for (result in sent[1].results) assertTrue(result, "no PIN" in result)
        sent[1](answer("Your watch needs a PIN first."))
        assertEquals(listOf("said Your watch needs a PIN first."), log)
        assertTrue(passed.isEmpty())
    }

    /** The mark is there before anything of the old talk can be. */
    @Test fun anOldTalkMarksTheSession() {
        talk.ask(question("What did we say about Rome?"))
        sent[0](answer("Let me look.", pastTalks))
        assertEquals(listOf("marked", "looked up Rome, "), log)
        assertEquals(listOf("We talked about Rome."), sent[1].results)
        sent[1](answer("That it is warm."))
        assertEquals("said That it is warm.", log.last())
    }

    /** Several calls in one answer: every old talk is read, and then the phone side takes over. */
    @Test fun thePhoneComesAfterTheOldTalks() {
        talk.ask(question("send Dana what we said about Rome"))
        sent[0](answer("", usePhone, pastTalks))
        assertEquals(listOf("marked", "looked up Rome, ", "phone"), log)
        assertEquals(1, sent.size)
    }

    @Test fun aSearchMarksTheSessionBeforeAnythingElse() {
        val sources = JSONArray("""[{"type":"url_citation","url_citation":{"title":"Weather","url":"https://example.com/weather"}},{"title":"More","url":"https://example.com/more"}]""")
        talk.ask(question("Will it rain?"))
        sent[0](answer("Yes.") { put("searched", true).put("annotations", sources) })
        assertEquals(listOf("marked", "said Yes. (Weather, https://example.com/weather) (More, https://example.com/more)"), log)
        log.clear()
        // Also when it names no source, when the server only names one, and when the phone takes over.
        talk.ask(question("Will it rain?"))
        sent.last()(answer("Yes.") { put("searched", true) })
        talk.ask(question("Will it rain?"))
        sent.last()(answer("Yes.") { put("annotations", sources) })
        talk.ask(question("Will it rain?"))
        sent.last()(answer("", usePhone) { put("searched", true) })
        assertEquals(listOf("marked", "said Yes.", "marked", "said Yes.", "marked", "phone"), log.map { it.substringBefore(" (") })
        log.clear()
        talk.ask(question("How are you?"))
        sent.last()(answer("Fine.") { put("annotations", JSONArray()) })
        assertEquals(listOf("said Fine."), log)
    }

    /** Halo was stopped meanwhile. */
    @Test fun aLateAnswerSaysNothing() {
        talk.ask(question("What is Rome like?"))
        talk.ask(question("And in May?"))
        round++
        sent[0](answer("Warm."))
        assertTrue("$log", log.isEmpty())
        // The one that waited is just as old.
        assertEquals(1, sent.size)
        talk.ask(question("And Paris?"))
        round++
        sent[1](answer("", usePhone))
        talk.ask(question("And Oslo?"))
        round++
        sent[2].answer.completeExceptionally(IOException())
        assertTrue("$log", log.isEmpty())
        // An old talk that is still being looked up.
        found = CompletableDeferred()
        talk.ask(question("send Dana what we said about Rome"))
        sent[3](answer("", pastTalks, usePhone))
        round++
        found!!.complete("We talked about Rome.")
        assertTrue(passed.isEmpty())
        talk.ask(question("And now?"))
        sent[4](answer("Now it works."))
        assertEquals("said Now it works.", log.last())
    }

    @Test fun aStopEndsTheQuestionAndWhatWaits() {
        talk.ask(question("What is Rome like?"))
        talk.ask(question("And in May?"))
        talk.stop()
        sent[0].answer.completeExceptionally(IOException())
        assertTrue("$log", log.isEmpty())
        assertEquals(1, sent.size)
        // Every call has a result, also one that was stopped.
        found = CompletableDeferred()
        talk.ask(question("What did we say about Rome?"))
        sent[1](answer("", pastTalks, pastTalks))
        talk.stop()
        found!!.complete("Too late")
        talk.ask(question("Are you there?"))
        assertEquals(2, sent[2].results.size)
        assertTrue("${sent[2].results}", sent[2].results.all { it.startsWith("stopped") })
        sent[2](answer("Yes."))
        assertEquals("said Yes.", log.last())
        assertFalse(log.any { it.startsWith("failed") })
    }

    @Test fun aStoppedQuestionIsNoBrokenConnection() {
        breaks = true
        talk.ask(question("What is Rome like?"))
        talk.stop()
        assertTrue("$log", log.isEmpty())
        talk.ask(question("Are you there?"))
        sent[1](answer("Yes."))
        assertEquals(listOf("said Yes."), log)
    }

    @Test fun afterFourRoundsItGivesUp() {
        talk.ask(question("What did we say about Rome?"))
        for (i in 0..3) sent[i](answer("", pastTalks))
        assertEquals(4, sent.size)
        assertEquals("failed IOException", log.last())
        talk.ask(question("Are you there?"))
        assertEquals(5, sent.size)
    }

    @Test fun whatCannotBeAnsweredIsSaid() {
        for (broken in listOf(answer(""), JSONObject(), JSONObject("""{"choices":[]}"""))) {
            log.clear()
            talk.ask(question("What is Rome like?"))
            sent.last()(broken)
            assertEquals(1, log.size)
            assertTrue("$log", log.single().startsWith("failed"))
        }
        // A tool that it does not have does nothing.
        log.clear()
        talk.ask(question("What is Rome like?"))
        sent.last()(answer("", "call" to """{"who":"Robert"}"""))
        assertTrue(log.isEmpty())
        sent.last()(answer("Warm."))
        assertEquals(listOf("said Warm."), log)
    }
}
