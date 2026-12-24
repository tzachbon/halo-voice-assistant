package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.ServerSettings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** [value] as maps, lists and texts, because Android's JSON objects can't be compared. */
internal fun plain(value: Any?): Any? = when (value) {
    is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
    is JSONArray -> (0 until value.length()).map { plain(value.get(it)) }
    else -> value.toString()
}

class ServerChatTest {
    private fun chat() = ServerChat("https://example.com/v1", "secret-key", "some-model", "\n- Battery: 80%")
    private fun answer(message: String) = JSONObject("""{"choices":[{"message":$message}]}""")
    private fun call(id: String, name: String, arguments: String) =
        """{"id":"$id","type":"function","function":{"name":"$name","arguments":${JSONObject.quote(arguments)}}}"""

    @Test fun onlyTheNewestPictureIsSentAndTheKeyIsNotInTheBody() {
        val chat = chat()
        chat.ask("Open the clock", "OLD")
        val calls = chat.read(answer("""{"content":null,"tool_calls":[${call("a", "tap", """{"x":1,"y":2}""")},${call("b", "tap", "broken")}]}"""))
        assertEquals(listOf("tap", "tap"), calls.map { it.name })
        assertEquals(2, calls[0].arguments.getInt("y"))
        assertEquals(0, calls[1].arguments.length())
        chat.result(calls[0], "done")
        chat.result(calls[1], "failed")
        val request = chat.ask("The screen now.", "NEW")
        assertFalse(request.getBoolean("stream"))
        val body = request.toString()
        assertFalse(body.contains("OLD"))
        assertTrue(body.contains("NEW") && body.contains("Battery: 80%"))
        assertFalse(body.contains("secret-key"))
    }

    @Test fun aPlainAnswerIsAReplyButNotesNextToActionsAreNot() {
        assertEquals("It is ten.", chat().read(answer("""{"content":"It is ten."}""")).single().let { assertEquals("reply", it.name); it.arguments.getString("text") })
        assertEquals(listOf("go_back"), chat().read(answer("""{"content":"Going back","tool_calls":[${call("a", "go_back", "")}]}""")).map { it.name })
        assertTrue(chat().read(answer("""{"content":""}""")).isEmpty())
    }

    @Test fun aBadAnswerDoesNotBreakTheNextRequest() {
        val chat = chat()
        chat.ask("Open the clock", null)
        chat.read(answer("""{"content":null,"reasoning_content":"thinking","tool_calls":[${call("a", "tap", "{\"x\":1")}]}""")).forEach { chat.result(it, "failed") }
        chat.read(answer("""{"content":""}"""))
        val messages = chat.ask("Again", null).getJSONArray("messages")
        val kept = List(messages.length()) { messages.getJSONObject(it) }.filter { it.getString("role") == "assistant" }.single()
        assertEquals("thinking", kept.getString("reasoning_content"))
        assertEquals("{}", kept.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments"))
    }

    @Test fun anAnswerNextToDoneIsSpoken() = assertEquals(listOf("reply", "done"),
        chat().read(answer("""{"content":"It is ten.","tool_calls":[${call("a", "done", "{}")}]}""")).map { it.name })

    @Test fun aBrokenReplyIsNotAnAnswer() {
        val broken = call("a", "reply", "{\"text")
        assertFalse(chat().read(answer("""{"content":null,"tool_calls":[$broken]}""")).single().complete)
        val calls = chat().read(answer("""{"content":"It is ten.","tool_calls":[$broken]}"""))
        assertEquals("It is ten.", calls.first().text("text"))
        assertEquals(listOf(true, false), calls.map { it.complete })
        // Halo asks for a missing message itself, and typing numbers is fine.
        assertTrue(ToolCall("", "sms", JSONObject("{\"who\":\"Dana\"}")).complete)
        assertFalse(ToolCall("", "call", JSONObject("{\"who\":null}")).complete)
        assertTrue(ToolCall("", "tap", JSONObject("{\"x\":0,\"y\":2}")).complete)
    }

    @Test fun anActionWithoutAnIdStillGetsItsResult() {
        val chat = chat()
        chat.ask("Go back", null)
        chat.read(answer("""{"content":null,"tool_calls":[${call("", "go_back", "{}")}]}""")).forEach { chat.result(it, "done") }
        val messages = chat.ask("The screen now.", null).getJSONArray("messages")
        val id = messages.getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0).getString("id")
        assertTrue(id.isNotEmpty())
        assertEquals(id, messages.getJSONObject(3).getString("tool_call_id"))
    }

    @Test fun theLogNeverRepeatsAWordFromTheServer() {
        assertEquals("tap", ServerChat.known("tap"))
        assertEquals("other", ServerChat.known("Dana Levi"))
    }

    @Test fun madeUpIdsNeverRepeatInALongConversation() {
        val chat = chat()
        lateinit var body: JSONObject
        repeat(60) {
            body = chat.ask("Request $it", null)
            chat.read(answer("""{"content":null,"tool_calls":[${call("", "go_back", "{}")}]}""")).forEach { chat.result(it, "done") }
        }
        val messages = body.getJSONArray("messages")
        val ids = List(messages.length()) { messages.getJSONObject(it).optString("tool_call_id") }.filter(String::isNotEmpty)
        assertEquals(ids.distinct(), ids)
    }

    @Test fun aLongConversationStillStartsWithTheUser() {
        val chat = chat()
        lateinit var body: JSONObject
        repeat(60) { i ->
            body = chat.ask("Request $i", "P")
            chat.read(answer("""{"content":null,"tool_calls":[${call("c$i", "done", "{}")}]}""")).forEach { chat.result(it, "finished") }
        }
        val messages = body.getJSONArray("messages")
        assertTrue("${messages.length()}", messages.length() <= 64)
        assertEquals(listOf("system", "user"), listOf(0, 1).map { messages.getJSONObject(it).getString("role") })
        assertTrue(body.toString().contains("Request 59") && !body.toString().contains("Request 1\""))
    }

    /** Every field, so nothing can be added, dropped or changed for the phone side by accident. */
    @Test fun thePhoneSideAsksAsBefore() {
        val expected = JSONObject().put("model", "some-model").put("stream", false).put("messages", JSONArray()
            .put(JSONObject().put("role", "system").put("content", ServerChat.PROMPT + "\n- Battery: 80%"))
            .put(JSONObject().put("role", "user").put("content", JSONArray("""[{"type":"text","text":"Open the clock"},
                {"type":"image_url","image_url":{"url":"data:image/jpeg;base64,PICTURE"}}]"""))))
            .put("tools", ServerChat.TOOLS).put("tool_choice", "auto").put("max_tokens", 1000).put("reasoning_effort", "low")
        for (chat in listOf(chat(), ServerChat("https://example.com/v1", "secret-key", "some-model", "\n- Battery: 80%", Role.PHONE)))
            assertEquals(plain(expected), plain(chat.ask("Open the clock", "PICTURE")))
        assertEquals(45_000L to 30_000, Role.PHONE.limit to Role.PHONE.silence)
    }

    @Test fun aConversationHasNoPictureAndNoPhoneTools() {
        val request = ServerChat("https://example.com/v1", "secret-key", "some-model", "\n- Battery: 80%", Role.TALK).ask("What is Rome like?", null)
        val expected = JSONObject().put("model", "some-model").put("stream", false).put("messages", JSONArray()
            .put(JSONObject().put("role", "system").put("content", Role.TALK.prompt + "\n- Battery: 80%"))
            .put(JSONObject().put("role", "user").put("content", JSONArray("""[{"type":"text","text":"What is Rome like?"}]"""))))
            .put("max_tokens", 1500).put("reasoning_effort", "medium")
        assertEquals(plain(expected), plain(request))
        assertEquals(90_000L, Role.TALK.limit)
    }

    @Test fun onlyAPlainHttpsAddressIsAccepted() {
        assertEquals("https://example.com/v1", ServerSettings.clean(" https://example.com/v1/ "))
        assertEquals("https://example.com/v1", ServerSettings.clean("https://example.com/v1/chat/completions"))
        for (bad in listOf("http://example.com/v1", "example.com/v1", "https://", "https://user:pass@example.com", "https://example.com?key=1", ""))
            assertNull(bad, ServerSettings.clean(bad))
    }
}
