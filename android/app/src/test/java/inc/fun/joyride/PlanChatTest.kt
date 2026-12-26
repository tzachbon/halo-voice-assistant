package inc.`fun`.joyride.skydive

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PlanChatTest {
    private fun JSONArray.objects() = List(length(), ::getJSONObject)
    private fun item(json: String) = """data: {"type":"response.output_item.done","item":$json}"""
    private val tap = item("""{"type":"function_call","call_id":"c1","name":"tap","arguments":"{\"x\":1,\"y\":2}"}""")
    private val done = """data: {"type":"response.completed","response":{}}"""

    @Test fun aWholeTurnIsTranslatedBothWays() {
        val chat = ServerChat("https://example.com/v1", "", PlanChat.MODEL, "\n- Battery: 80%")
        chat.ask("Open the clock", "OLD", list = "EARLIER")
        val calls = chat.read(PlanChat.answer(sequenceOf("event: response.created", """data: {"type":"response.created"}""", "",
            item("""{"type":"reasoning","summary":[]}"""), item("""{"type":"message","content":[{"type":"output_text","text":"Tapping"}]}"""), tap, done)))
        assertEquals(listOf("tap"), calls.map { it.name })
        assertEquals(2, calls[0].arguments.getInt("y"))
        chat.result(calls[0], "done")
        val request = PlanChat.request(chat.ask("The screen now.", "NEW", list = "LATER"))
        assertTrue("Battery: 80%" in request.getString("instructions"))
        assertEquals(listOf("message", "message", "function_call", "function_call_output", "message"), request.getJSONArray("input").objects().map { it.getString("type") })
        assertEquals(listOf("input_text", "input_text", "input_image"), request.getJSONArray("input").getJSONObject(4).getJSONArray("content").objects().map { it.getString("type") })
        assertFalse(request.getBoolean("store"))
        assertTrue(request.getBoolean("stream") && "OLD" !in request.toString() && "EARLIER" !in request.toString() && "LATER" in request.toString())
        // The plan's endpoint refuses these.
        for (field in listOf("messages", "max_tokens", "max_output_tokens", "reasoning_effort")) assertFalse(field, request.has(field))
        assertEquals(ServerChat.ALL.length(), request.getJSONArray("tools").length())
        assertEquals("tap", request.getJSONArray("tools").getJSONObject(0).getString("name"))
    }

    /** Every field, so nothing can be added, dropped or changed for the phone side by accident. */
    @Test fun thePhoneSideAsksAsBefore() {
        val body = ServerChat("", "", PlanChat.MODEL, "\n- Battery: 80%").ask("Open the clock", "PICTURE")
        val tools = JSONArray(ServerChat.TOOLS.objects().map { JSONObject(it.getJSONObject("function").toString()).put("type", "function").put("strict", false) })
        val expected = JSONObject().put("model", "gpt-6.1-sol").put("stream", true).put("store", false).put("instructions", ServerChat.PROMPT + "\n- Battery: 80%")
            .put("input", JSONArray("""[{"type":"message","role":"user","content":[{"type":"input_text","text":"Open the clock"},
                {"type":"input_image","image_url":"data:image/jpeg;base64,PICTURE"}]}]"""))
            .put("tools", tools).put("tool_choice", "auto").put("parallel_tool_calls", true).put("reasoning", JSONObject().put("effort", "low"))
        for (request in listOf(PlanChat.request(body), PlanChat.request(body, Role.PHONE))) assertEquals(plain(expected), plain(request))
    }

    @Test fun aConversationHasNoPictureAndNoPhoneTools() {
        val request = PlanChat.request(ServerChat("", "", Role.TALK.model, "\n- Battery: 80%", Role.TALK).ask("What is Rome like?", null), Role.TALK)
        val expected = JSONObject().put("model", "gpt-6.1-sol").put("stream", true).put("store", false).put("instructions", Role.TALK.prompt + "\n- Battery: 80%")
            .put("input", JSONArray("""[{"type":"message","role":"user","content":[{"type":"input_text","text":"What is Rome like?"}]}]"""))
            .put("reasoning", JSONObject().put("effort", "medium"))
        assertEquals(plain(expected), plain(request))
    }

    @Test fun halfAnAnswerNeverRuns() {
        for (end in listOf(emptySequence(), sequenceOf("""data: {"type":"response.failed"}"""), sequenceOf("""data: {"type":"response.incomplete"}"""), sequenceOf("data: {broken", done)))
            assertThrows(IOException::class.java) { PlanChat.answer(sequenceOf(tap) + end) }
    }

    @Test fun theFirstActionIsKnownBeforeTheAnswerEnds() {
        val seen = mutableListOf<String>()
        var line = 0
        PlanChat.answer(sequenceOf(item("""{"type":"reasoning","summary":[]}"""), item("""{"type":"function_call","call_id":"c0","name":"go_home","arguments":"{}"}"""), tap, done).onEach { line++ }) {
            seen.add("${it.getString("id")} ${it.getJSONObject("function").getString("name")} at line $line") }
        assertEquals(listOf("c0 go_home at line 2"), seen)
    }

    @Test fun twoMessagesDoNotRunTogether() {
        val both = PlanChat.answer(sequenceOf("One.", "Two.").map { item("""{"type":"message","content":[{"type":"output_text","text":"$it"}]}""") } + """data: {"type":"response.completed"}""")
        assertEquals("One.\nTwo.", ServerChat("", "", "m", "").read(both).single().text("text"))
    }

    /** Why a model will not do something is an answer, not a broken server. */
    @Test fun aRefusalIsAnAnswer() {
        val no = PlanChat.answer(sequenceOf(
            """data: {"type":"response.output_item.done","item":{"type":"message","content":[{"type":"refusal","refusal":"I can't help with that."}]}}""",
            """data: {"type":"response.completed"}"""))
        val chat = ServerChat("", "", "m", "")
        assertEquals("I can't help with that.", chat.read(no).single().text("text"))
        val other = JSONObject("""{"choices":[{"message":{"content":null,"refusal":"No."}}]}""")
        assertEquals("No.", chat.read(other).single().text("text"))
    }
}
