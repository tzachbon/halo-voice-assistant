package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.ChatCredentials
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
        chat.ask("Open the clock", "OLD")
        val calls = chat.read(PlanChat.answer(sequenceOf("event: response.created", """data: {"type":"response.created"}""", "",
            item("""{"type":"reasoning","summary":[]}"""), item("""{"type":"message","content":[{"type":"output_text","text":"Tapping"}]}"""), tap, done)))
        assertEquals(listOf("tap"), calls.map { it.name })
        assertEquals(2, calls[0].arguments.getInt("y"))
        chat.result(calls[0], "done")
        val request = PlanChat.request(chat.ask("The screen now.", "NEW"))
        assertTrue("Battery: 80%" in request.getString("instructions"))
        assertEquals(listOf("message", "message", "function_call", "function_call_output", "message"), request.getJSONArray("input").objects().map { it.getString("type") })
        assertEquals(listOf("input_text", "input_image"), request.getJSONArray("input").getJSONObject(4).getJSONArray("content").objects().map { it.getString("type") })
        assertFalse(request.getBoolean("store"))
        assertTrue(request.getBoolean("stream") && "OLD" !in request.toString())
        // The plan's endpoint refuses these.
        for (field in listOf("messages", "max_tokens", "max_output_tokens", "reasoning_effort")) assertFalse(field, request.has(field))
        assertEquals(ServerChat.TOOLS.length(), request.getJSONArray("tools").length())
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

    /** The plan's service without a network. It refuses the first requests with [refusals]. */
    private class Plan(role: Role, vararg refusals: Int) : PlanChat({ refresh -> ChatCredentials.stored(JSONObject().put("access_token", if (refresh) "new" else "old")) }, "", role) {
        private val left = refusals.toMutableList()
        val sent = mutableListOf<JSONObject>()
        val tokens = mutableListOf<String>()
        override fun post(body: JSONObject, credentials: ChatCredentials, wanted: Call): JSONObject {
            sent.add(JSONObject(body.toString()))
            tokens.add(credentials.token)
            left.removeFirstOrNull()?.let { throw Refused(it) }
            return JSONObject("""{"choices":[{"message":{"content":"Fine."}}]}""")
        }
        fun ask() = send(ask("Will it rain?", null).apply { if (role === Role.TALK) put("tools", Talk.TOOLS).put("tool_choice", "auto") }, Call { true })
    }
    private val search = """{"type":"web_search","external_web_access":true,"search_context_size":"low"}"""
    private fun tools(request: JSONObject) = request.optJSONArray("tools")?.objects().orEmpty()

    @Test fun onlyTheConversationSearchesTheWeb() {
        val talk = Plan(Role.TALK).apply { ask() }.sent.single()
        assertEquals(listOf("function", "function", "web_search"), tools(talk).map { it.getString("type") })
        assertEquals(plain(JSONObject(search)), plain(tools(talk).last()))
        assertEquals("auto", talk.getString("tool_choice"))
        assertEquals("medium", talk.getJSONObject("reasoning").getString("effort"))
        for (role in listOf(Role.PHONE, Role.SORT)) {
            val request = Plan(role).apply { ask() }.sent.single()
            assertFalse("web_search" in request.toString() || "external_web_access" in request.toString())
            assertEquals(role.tools.length(), tools(request).size)
        }
        // A server of the user's own is never asked for one. It knows that it has to say so.
        val own = ServerChat("https://example.com/v1", "", "some-model", "", Role.TALK).ask("Will it rain?", null).put("tools", Talk.TOOLS)
        assertFalse("web_search" in own.toString())
        assertTrue("If you can't search, call use_phone" in own.toString() && "While a task is going on" in own.toString())
        // The phone side hands over news only to someone who can look for it. Nothing else is different.
        val (without, with) = listOf(ServerChat.TOOLS, ServerChat.SEARCHING).map { all -> all.objects().map { it.getJSONObject("function") } }
        assertEquals(without.map { it.getString("name") }, with.map { it.getString("name") })
        assertEquals(listOf("discuss"), without.zip(with).filter { (a, b) -> a.getString("description") != b.getString("description") }.map { (a, _) -> a.getString("name") })
        assertEquals(listOf(false, true), listOf(without, with).map { all -> "news" in all.single { it.getString("name") == "discuss" }.getString("description") })
    }

    @Test fun aRefusedSearchIsAskedOnceMoreWithoutIt() {
        val plan = Plan(Role.TALK, 400)
        plan.ask()
        assertEquals(listOf(1, 0), plan.sent.map { all -> tools(all).count { it.getString("type") == "web_search" } })
        val (first, second) = plan.sent
        // Nothing else is different, but it has to know that it can't look. The prompt says what to do then.
        assertTrue(second.getString("instructions").startsWith(first.getString("instructions")))
        assertTrue("so you can't search" in second.getString("instructions") && "If you can't search, call use_phone" in second.getString("instructions") && "say that you couldn't look it up" in second.getString("instructions"))
        assertFalse("so you can't search" in first.toString())
        for (field in listOf("input", "model", "reasoning", "store", "stream", "tool_choice")) assertEquals(field, plain(first.get(field)), plain(second.get(field)))
        assertEquals(listOf("use_phone", "past_talks"), tools(second).map { it.getString("name") })
        // The next question may search again.
        plan.ask()
        assertEquals("web_search", tools(plan.sent.last()).last().getString("type"))
    }

    @Test fun nothingElseIsAskedAgain() {
        fun refused(plan: Plan) = assertThrows(ServerChat.Refused::class.java) { plan.ask() }.status
        for (status in listOf(403, 404, 422, 429, 500, 503)) Plan(Role.TALK, status).let {
            assertEquals(status, refused(it))
            assertEquals("$status", 1, it.sent.size)
        }
        Plan(Role.TALK, 400, 400).let {
            assertEquals(400, refused(it))
            assertEquals(2, it.sent.size)
        }
        // The other sides have nothing to leave out.
        for (role in listOf(Role.PHONE, Role.SORT)) Plan(role, 400).let {
            assertEquals(400, refused(it))
            assertEquals(1, it.sent.size)
        }
        // A new sign-in is still tried, with the search.
        Plan(Role.TALK, 401).let {
            it.ask()
            assertEquals(listOf("old", "new"), it.tokens)
            assertTrue(it.sent.all { request -> tools(request).last().getString("type") == "web_search" })
        }
    }

    private val searched = item("""{"id":"ws_1","type":"web_search_call","status":"completed","action":{"type":"search","queries":["secret words"]}}""")
    private fun note(title: String, url: String) = JSONObject().put("type", "url_citation").put("start_index", 0).put("end_index", 1).put("title", title).put("url", url)
    private fun said(text: String, vararg notes: Any?) = item(JSONObject().put("id", "msg_1").put("type", "message").put("role", "assistant").put("status", "completed")
        .put("content", JSONArray().put(JSONObject().put("type", "output_text").put("text", text).put("annotations", JSONArray(notes.toList())))).toString())
    private fun message(vararg lines: String) = PlanChat.answer(sequenceOf(*lines) + done).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
    private fun sources(message: JSONObject) = message.optJSONArray("annotations")?.objects().orEmpty().map { it.getJSONObject("url_citation") }.map { it.getString("title") to it.getString("url") }

    @Test fun anAnswerNamesWhereItComesFrom() {
        val a = "Weather" to "https://example.com/weather"
        val b = "Forecast" to "https://example.com/forecast"
        val one = message(searched, said("Yes, it will rain.", note(a.first, a.second), note(b.first, b.second)))
        assertTrue(one.getBoolean("searched"))
        assertEquals(listOf(a, b), sources(one))
        assertEquals("Yes, it will rain.", one.getString("content"))
        // Of the search itself, nothing is kept.
        assertFalse("secret words" in one.toString())
        val two = message(searched, said("Yes.", note(a.first, a.second)), searched, said("Take an umbrella.", note(b.first, b.second)))
        assertEquals(listOf(a, b), sources(two))
        assertEquals("Yes.\nTake an umbrella.", two.getString("content"))
    }

    @Test fun aSearchCountsWithoutASource() {
        for (lines in listOf(arrayOf(searched, said("Yes.")), arrayOf(searched, item("""{"type":"message","content":[{"type":"output_text","text":"Yes."}]}""")),
            arrayOf(item("""{"type":"web_search_call","status":"failed"}"""), said("I don't know.")), arrayOf(searched, tap))) message(*lines).let {
            assertTrue(it.getBoolean("searched"))
            assertFalse(it.has("annotations"))
        }
        message(said("Fine.")).let { assertFalse(it.has("searched") || it.has("annotations")) }
    }

    /** The answer is still good. What can't be read of its sources is left out. */
    @Test fun aBrokenNoteIsLeftOut() {
        val message = message(searched, said("Yes.", JSONObject(), "text", JSONObject.NULL, JSONObject().put("type", "url_citation"), note("Null", "").put("url", JSONObject.NULL),
            note("Number", "").put("url", 5), note("Empty", ""), JSONObject().put("type", "file_citation").put("url", "https://example.com/file"),
            JSONObject().put("type", "url_citation").put("title", JSONObject.NULL).put("url", "https://example.com/untitled"), note("Weather", "https://example.com/weather")))
        assertEquals("Yes.", message.getString("content"))
        assertEquals(listOf("" to "https://example.com/untitled", "Weather" to "https://example.com/weather"), sources(message))
        assertTrue(message(said("Yes.", JSONObject())).getBoolean("searched"))
        val odd = message(item("""{"type":"message","content":[{"type":"output_text","text":"Yes.","annotations":"none"}]}"""))
        assertEquals("Yes.", odd.getString("content"))
    }

    /**
     * What the service answered on 24 December 2026 to a question about mortgages. The order of the items, the text, the titles and the addresses are
     * recorded, without one tracking field. The events around them, the IDs and the positions weren't, so they follow OpenAI's documentation.
     */
    @Test fun aRecordedAnswerWithASearch() {
        val loans = "https://www.consumerfinance.gov/owning-a-home/explore/understand-the-different-kinds-of-loans-available/?utm_source=openai"
        val booklet = "https://files.consumerfinance.gov/f/documents/cfpb_charm-booklet-web.pdf_202610.pdf?utm_source=openai#page=3"
        val text = "I’d lean toward **fixed** if you plan to keep the mortgage for years or a higher payment would stretch your budget. It keeps your principal-and-interest " +
            "payment predictable, though taxes and insurance can still change, as the Consumer Financial Protection Bureau notes. ([consumerfinance.gov]($loans))\n\n" +
            "A **variable—or adjustable—rate** is worth considering if the initial savings are substantial and you could comfortably afford the maximum payment allowed " +
            "under the loan. It may also suit a shorter ownership period, but don’t depend on being able to sell or refinance before the rate rises. " +
            "([files.consumerfinance.gov]($booklet))\n\nWhat rates have you been offered, how long is the variable rate initially fixed, and how long do you expect to keep the home?"
        fun cited(title: String, url: String) = text.indexOf("([", text.indexOf(url) - 40).let { note(title, url).put("start_index", it).put("end_index", text.indexOf("))", it) + 2) }
        val message = message("event: response.output_item.done", item("""{"id":"ws_1","type":"web_search_call","status":"completed","action":{"type":"search","queries":["fixed or adjustable rate mortgage"]}}"""), "",
            said(text, cited("Understand the different kinds of loans available | Consumer Financial Protection Bureau", loans), cited("Adjustable-Rate Mortgages", booklet)), "")
        assertTrue(message.getBoolean("searched"))
        assertEquals(listOf("Understand the different kinds of loans available | Consumer Financial Protection Bureau" to loans, "Adjustable-Rate Mortgages" to booklet), sources(message))
        assertEquals(text, message.getString("content"))
        assertEquals("I’d lean toward fixed if you plan to keep the mortgage for years or a higher payment would stretch your budget. It keeps your principal-and-interest " +
            "payment predictable, though taxes and insurance can still change, as the Consumer Financial Protection Bureau notes.\n" +
            "A variable—or adjustable—rate is worth considering if the initial savings are substantial and you could comfortably afford the maximum payment allowed " +
            "under the loan. It may also suit a shorter ownership period, but don’t depend on being able to sell or refinance before the rate rises.\n" +
            "What rates have you been offered, how long is the variable rate initially fixed, and how long do you expect to keep the home?", Talk.clean(text))
    }
}
