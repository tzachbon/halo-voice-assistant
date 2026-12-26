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
        assertTrue(request.getBoolean("stream"))
        val body = request.toString()
        assertFalse(body.contains("OLD"))
        assertTrue(body.contains("NEW") && body.contains("Battery: 80%"))
        assertFalse(body.contains("secret-key"))
    }

    /** Names on an earlier screen are as private as its picture, and the numbers would aim at something else. */
    @Test fun onlyTheNewestListIsSent() {
        val chat = chat()
        chat.ask("Open the clock", "OLD", list = "1 button \"Earlier\"")
        chat.read(answer("""{"content":null,"tool_calls":[${call("a", "tap", """{"x":1,"y":2}""")}]}""")).forEach { chat.result(it, "done") }
        fun parts(body: JSONObject) = body.getJSONArray("messages").let { all -> List(all.length(), all::getJSONObject) }
            .filter { it.getString("role") == "user" }.map { it.getJSONArray("content").let { parts -> List(parts.length(), parts::getJSONObject) } }
        val (first, second) = parts(chat.ask("The screen now.", "NEW", list = "1 button \"Later\""))
        assertEquals(listOf("Open the clock"), first.map { it.optString("text") })
        assertEquals(listOf("text", "text", "image_url"), second.map { it.getString("type") })
        assertEquals("1 button \"Later\"", second[1].getString("text"))
        // An empty part would make some servers refuse the request.
        for (none in listOf(null, "")) assertEquals(listOf("text", "image_url"), parts(chat.ask("Again", "NEW", list = none)).last().map { it.getString("type") })
    }

    /** So it takes no longer than without them. */
    @Test fun theFirstRequestSaysNothingAboutStepsAndLists() {
        val chat = chat()
        fun names(body: JSONObject) = body.getJSONArray("tools").let { all -> List(all.length()) { all.getJSONObject(it).getJSONObject("function").getString("name") } }
        fun system(body: JSONObject) = body.getJSONArray("messages").getJSONObject(0).getString("content")
        val first = chat.ask("Open the clock", "OLD")
        val second = chat.ask("The screen now.", "NEW", steps = true)
        assertFalse("steps" in names(first))
        assertEquals(names(first) + "steps", names(second))
        assertEquals(system(first) + Steps.PROMPT, system(second))
        // The next request of the user begins like the first one.
        val third = chat.ask("Go home", "NEXT")
        assertEquals(names(first) to system(first), names(third) to system(third))
    }

    /** What was kept goes out with each picture, so the conversation holds it once and not once for each round. */
    @Test fun onlyTheNewestRequestIsWhole() {
        val chat = chat()
        chat.ask("The request was: copy the oven times. Kept: one", "A", "The screen then.")
        chat.read(answer("""{"content":null,"tool_calls":[${call("a", "keep", """{"text":"two"}""")}]}""")).forEach { chat.result(it, "done") }
        val body = chat.ask("The request was: copy the oven times. Kept: one, two", "B").toString()
        assertFalse("Kept: one\"" in body)
        assertTrue("The screen then." in body && "Kept: one, two" in body)
    }

    /** The text of a page is long and private, so it goes out once, like a picture. What was kept goes out until another task begins. */
    @Test fun oldPagesAndWhatWasKeptLeaveTheConversation() {
        val chat = chat()
        val page = "Plum cake ".repeat(300)
        chat.ask("Copy the oven times", null)
        chat.read(answer("""{"content":null,"tool_calls":[${call("a", "read_screen", "{}")}]}""")).forEach { chat.result(it, page) }
        assertTrue(page in chat.ask("The screen now.", null).toString())
        chat.read(answer("""{"content":null,"reasoning_content":"It says 35 minutes","tool_calls":[${call("b", "keep", """{"text":"Plum cake: 35 minutes"}""")},${call("c", "read_screen", "{}")}]}""")).forEach { chat.result(it, if (it.name == "keep") "done" else "Soup $page") }
        val next = chat.ask("The screen now.", null).toString()
        assertFalse("\"$page\"" in next)
        assertTrue("Soup" in next && "Plum cake: 35 minutes" in next)
        chat.another()
        val other = chat.ask("What time is it", null).toString()
        for (part in listOf("Plum cake", "Soup", "35 minutes")) assertFalse(part, part in other)
        // Every call still has its result, or a server refuses the request.
        assertTrue(listOf("a", "b", "c").all { "\"tool_call_id\":\"$it\"" in other })
    }

    /** Below that, Android does not say which page is protected. */
    @Test fun pagesAreReadOnlyWhereAndroidTellsWhichAreProtected() {
        assertNotNull(unreadable(33))
        assertNull(unreadable(34))
    }

    @Test fun aQuestionIsKnownInEveryLanguage() {
        for (text in listOf("Which one?", "\u05d0\u05d9\u05d6\u05d4?", "\u0623\u064a \u0648\u0627\u062d\u062f\u061f", "\u3069\u308c\u3067\u3059\u304b\uff1f"))
            assertTrue(text, ToolCall("", "reply", JSONObject().put("text", text)).waits)
        assertFalse(ToolCall("", "reply", JSONObject("{\"text\":\"Anything else?\",\"next\":\"done\"}")).waits)
        assertFalse(ToolCall("", "reply", JSONObject("{\"text\":\"It is ten.\"}")).waits)
        assertTrue(ToolCall("", "reply", JSONObject("{\"text\":\"Tap Pay first.\",\"next\":\"wait\"}")).waits)
    }

    /** Some models leave out what comes after a reply. The user still hears it. */
    @Test fun aReplyWithoutWhatComesNextIsAnAnswer() = assertTrue(ToolCall("", "reply", JSONObject("{\"text\":\"It is ten.\"}")).complete)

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

    private fun piece(delta: String, finish: String = "null") = """data: {"choices":[{"index":0,"delta":$delta,"finish_reason":$finish}]}"""
    private fun part(index: Int, id: String, name: String, arguments: String) =
        piece("""{"tool_calls":[{"index":$index,"id":"$id","type":"function","function":{"name":"$name","arguments":${JSONObject.quote(arguments)}}}]}""")
    private val end = piece("{}", "\"tool_calls\"")

    /** The way the user's own server sends it: the ID with every piece, no arguments for an action without any, and no [DONE]. */
    @Test fun anAnswerInPiecesIsPutTogether() {
        val seen = mutableListOf<String>()
        var line = 0
        val whole = ServerChat.whole(listOf(piece("""{"role":"assistant"}"""), "", piece("""{"reasoning_content":"think"}"""), piece("""{"reasoning_content":"ing"}"""),
            part(0, "a", "go_home", ""), part(1, "b", "open_app", ""),
            piece("""{"tool_calls":[{"index":1,"id":"b","function":{"arguments":"{\"name\""}}]}"""), piece("""{"tool_calls":[{"index":1,"function":{"arguments":":\"Paint\"}"}}]}"""),
            part(2, "c", "done", ""), end).asSequence().onEach { line++ }) { seen.add(it.getJSONObject("function").getString("name") + " at line $line") }
        // As soon as the next action begins, and only once.
        assertEquals(listOf("go_home at line 6"), seen)
        val chat = chat()
        chat.ask("Go home, then open Paint", null)
        val calls = chat.read(whole)
        assertEquals(listOf("a go_home", "b open_app", "c done"), calls.map { "${it.id} ${it.name}" })
        assertEquals("Paint", calls[1].text("name"))
        calls.forEach { chat.result(it, "done") }
        val kept = chat.ask("Again", null).getJSONArray("messages").getJSONObject(2)
        assertEquals("thinking", kept.getString("reasoning_content"))
        assertFalse(kept.getJSONArray("tool_calls").getJSONObject(0).has("index"))
    }

    /** Some servers call every action number 0. */
    @Test fun onlyTheIdCanTellActionsApart() = assertEquals(listOf("go_home", "open_app"),
        chat().read(ServerChat.whole(sequenceOf(part(0, "a", "go_home", "{}"), part(0, "b", "open_app", """{"name":"Paint"}"""), end))).map { it.name })

    @Test fun aServerCanStillAnswerInOnePiece() {
        for (text in listOf("""{"choices":[{"message":{"content":"It is ten."}}]}""", "\n{\n\"choices\":[{\"message\":\n{\"content\":\"It is ten.\"}}]}"))
            assertEquals("It is ten.", chat().read(ServerChat.whole(text.lineSequence())).single().text("text"))
        assertEquals("It is ten.", chat().read(ServerChat.whole(sequenceOf(piece("""{"content":"It is "}"""), piece("""{"content":"ten."}"""), "data: [DONE]"))).single().text("text"))
    }

    @Test fun halfAnAnswerInPiecesNeverRuns() {
        val home = part(0, "a", "go_home", "")
        for (rest in listOf(emptyList<String>(), listOf("data: {broken", end), listOf("""data: {"error":{"message":"overloaded"}}""", end), listOf(part(1, "b", "done", ""), part(0, "a", "", "{}"), end)))
            assertThrows(java.io.IOException::class.java) { ServerChat.whole((listOf(home) + rest).asSequence()) }
    }

    private fun offered(name: String, arguments: String) = JSONObject(call("a", name, arguments))

    /** Everything that touches an app, writes, asks or talks waits for the whole answer. */
    @Test fun onlyHarmlessActionsStartEarly() {
        val all = List(ServerChat.ALL.length()) { ServerChat.ALL.getJSONObject(it).getJSONObject("function").getString("name") }
        val ran = (all + "made_up").filter { name ->
            val got = mutableListOf<ToolCall>()
            val request = ServerChat.Call({ got.add(it) }) { true }
            repeat(2) { request.offer(offered(name, JSONObject(ServerChat.fields(name).associateWith { "1" }).toString())) }
            assertTrue(name, got.size <= 1 && request.begun == (got.size == 1))
            got.isNotEmpty()
        }
        assertEquals(setOf("go_home", "open_app", "highlight"), ran.toSet())
    }

    @Test fun nothingStartsEarlyThatIsBrokenOrNotWantedAnyMore() {
        val none = { _: ToolCall -> fail("It started") }
        for (arguments in listOf("", "{}", "{\"name\":\"Pai", "{\"name\":null}")) ServerChat.Call(none) { true }.offer(offered("open_app", arguments))
        ServerChat.Call(none) { false }.offer(offered("go_home", "{}"))
    }

    /** Answers one request after the other. */
    private class Server(vararg answers: String) : ServerChat("https://example.com/v1", "", "m", "") {
        val left = answers.toMutableList()
        val streams = mutableListOf<Boolean>()
        override fun post(body: JSONObject, wanted: Call): JSONObject {
            streams.add(body.getBoolean("stream"))
            val answer = left.removeAt(0)
            answer.toIntOrNull()?.let { throw Refused(it) }
            return whole(answer.lineSequence(), wanted::offer)
        }
    }

    @Test fun aServerThatCannotStreamIsAskedOnceMoreForTheWholeAnswer() {
        val whole = """{"choices":[{"message":{"content":"It is ten."}}]}"""
        for (first in listOf("400", piece("{}", "\"stop\""), piece("""{"reasoning_content":"hm"}""", "\"length\""))) {
            val server = Server(first, whole)
            assertEquals("It is ten.", server.read(server.send(server.ask("What time is it?", null), ServerChat.Call { true })).single().text("text"))
            assertEquals(first, listOf(true, false), server.streams)
            assertFalse(server.ask("Again", null).getBoolean("stream"))
        }
    }

    /** Some servers break on a stream with actions, and answer the same request without one. */
    @Test fun aServerThatBreaksOnAStreamIsAskedOnceMoreForTheWholeAnswer() {
        for (status in listOf("500", "503")) {
            val server = Server(status, """{"choices":[{"message":{"content":"It is ten."}}]}""")
            assertEquals("It is ten.", server.read(server.send(server.ask("What time is it?", null), ServerChat.Call { true })).single().text("text"))
            assertEquals(status, listOf(true, false), server.streams)
            assertFalse(server.ask("Again", null).getBoolean("stream"))
        }
    }

    /** Both requests fail, so the stream was not the reason. */
    @Test fun aServerThatIsDownIsAskedForAStreamAgainNextTime() {
        val server = Server("503", "502")
        val refused = assertThrows(ServerChat.Refused::class.java) { server.send(server.ask("What time is it?", null), ServerChat.Call { true }) }
        assertEquals(502, refused.status)
        assertEquals(listOf(true, false), server.streams)
        assertTrue(server.ask("Again", null).getBoolean("stream"))
    }

    @Test fun noSecondRequestWhenItCannotHelpOrAnActionBegan() {
        for (status in listOf("401", "429")) Server(status).let { server ->
            assertThrows(ServerChat.Refused::class.java) { server.send(server.ask("Go home", null), ServerChat.Call { true }) }
            assertEquals(status, listOf(true), server.streams)
        }
        var asked = 0
        val server = object : ServerChat("https://example.com/v1", "", "m", "") {
            override fun post(body: JSONObject, wanted: Call): JSONObject { asked++; wanted.offer(offered("go_home", "{}")); throw Refused(500) }
        }
        assertThrows(ServerChat.Refused::class.java) { server.send(server.ask("Go home", null), ServerChat.Call { true }) }
        assertEquals(1, asked)
    }

    /** The limit cut the answer off after its first action had started. */
    @Test fun whatStartedEarlyNeverRunsAgain() {
        val got = mutableListOf<String>()
        val server = Server(listOf(part(0, "a", "go_home", ""), part(1, "b", "open_app", "{\"na"), piece("{}", "\"length\"")).joinToString("\n"))
        val calls = server.read(server.send(server.ask("Go home", null), ServerChat.Call({ got.add(it.name) }) { true }))
        assertEquals(listOf("go_home"), got)
        assertEquals(listOf(true), server.streams)
        assertEquals(listOf(true, false), calls.map { it.complete })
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
        val expected = JSONObject().put("model", "some-model").put("stream", true).put("messages", JSONArray()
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

    /** Someone else wrote what these bring in, so every call and every new memory asks after them. */
    @Test fun whatIsReadFromAPageIsForeign() {
        val names = List(ServerChat.TOOLS.length()) { ServerChat.TOOLS.getJSONObject(it).getJSONObject("function").getString("name") }
        assertEquals(setOf("read_screen", "keep", "calendar_read"), names.filter { ToolCall("", it, JSONObject()).foreign }.toSet())
    }

    /** On a locked phone, a new tool is refused until someone adds it here on purpose. */
    @Test fun whatSeesOrTouchesTheScreenIsRefusedWithoutOne() {
        val all = List(ServerChat.ALL.length()) { ServerChat.ALL.getJSONObject(it).getJSONObject("function").getString("name") }.toSet()
        assertEquals(setOf("tap", "tap_critical", "swipe", "draw", "zoom", "highlight", "type_text", "read_screen", "go_back", "go_home", "open_app", "set_alarm", "set_timer", "whatsapp", "steps"), all - ServerChat.BLIND_TOOLS)
        assertEquals("These are no tools any more", emptySet<String>(), ServerChat.BLIND_TOOLS - all)
        assertEquals(setOf("reply", "done", "close"), ServerChat.HARMLESS)
    }
}
