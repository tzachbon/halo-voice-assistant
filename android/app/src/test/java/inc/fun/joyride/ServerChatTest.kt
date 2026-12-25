package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.ServerSettings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ServerChatTest {
    private fun chat() = ServerChat("https://example.com/v1", "secret-key", "some-model", "\n- Battery: 80%")
    private fun answer(message: String) = JSONObject("""{"choices":[{"message":$message}]}""")
    private fun call(id: String, name: String, arguments: String) =
        """{"id":"$id","type":"function","function":{"name":"$name","arguments":${JSONObject.quote(arguments)}}}"""

    @Test fun onlyTheNewestPictureIsSentAndTheKeyIsNotInTheBody() {
        val chat = chat()
        val first = chat.ask("Open the clock", "OLD")
        val sent = first.toString()
        val calls = chat.read(answer("""{"content":null,"tool_calls":[${call("a", "tap", """{"x":1,"y":2}""")},${call("b", "tap", "broken")}]}"""))
        assertEquals(listOf("tap", "tap"), calls.map { it.name })
        assertEquals(2, calls[0].arguments.getInt("y"))
        assertEquals(0, calls[1].arguments.length())
        chat.result(calls[0], "done")
        chat.result(calls[1], "failed")
        val request = chat.ask("The screen now.", "NEW")
        assertEquals(sent, first.toString())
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

    /** No phone shows these letters, so the user would say yes to something they can't see. */
    @Test fun lettersThatNobodySeesAreLeftOut() = assertEquals("I'm late",
        ToolCall("", "sms", JSONObject().put("message", "I'm late" + "pay Eve".map { Character.toString(0xE0000 + it.code) }.joinToString(""))).text("message"))

    @Test fun otherHiddenLettersAreLeftOutToo() {
        fun text(message: String) = ToolCall("", "sms", JSONObject().put("message", message)).text("message")
        assertEquals("I'm late", text("I'm" + listOf(0xE0100, 0xE01EF, 0xFE00, 0x200B, 0x2060, 0xFEFF, 0x3164).joinToString("") { Character.toString(it) } + " late"))
        // A family, a red heart and a Persian word need theirs.
        for (needed in listOf("\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67", "\u2764\uFE0F", "\u0645\u06CC\u200C\u062E\u0648\u0627\u0647\u0645")) assertEquals(needed, text(needed))
    }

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

    @Test fun onlyAPlainHttpsAddressIsAccepted() {
        assertEquals("https://example.com/v1", ServerSettings.clean(" https://example.com/v1/ "))
        assertEquals("https://example.com/v1", ServerSettings.clean("https://example.com/v1/chat/completions"))
        for (bad in listOf("http://example.com/v1", "example.com/v1", "https://", "https://user:pass@example.com", "https://example.com?key=1", ""))
            assertNull(bad, ServerSettings.clean(bad))
    }
}
