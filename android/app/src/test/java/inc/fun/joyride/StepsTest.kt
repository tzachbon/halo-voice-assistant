package inc.`fun`.joyride.skydive

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StepsTest {
    /** 1 is a button, 2 a field and 3 a list. */
    private val list = ScreenList(7, listOf(ScreenList.FIELD to "Search", "button" to "Open", ScreenList.LIST to "").mapIndexed { i, (role, name) ->
        Item(role, name, "", true, Spot(0, listOf(50, 0, 100)[i], 100, listOf(90, 40, 900)[i]), i) }, emptyList(), emptyList()) { it.x to it.y }
    private fun read(vararg steps: String, list: ScreenList? = this.list) = Steps.read(JSONArray("[${steps.joinToString(",")}]"), list)
    private fun wrong(vararg steps: String, list: ScreenList? = this.list) =
        assertThrows(steps.joinToString(), IllegalArgumentException::class.java) { read(*steps, list = list) }.message
    private val open = """{"do":"tap","find":"Open"}"""

    @Test fun aGoodPlanIsRead() {
        val steps = read("""{"do":"tap","item":1,"critical":true}""", """{"do":"type","item":2,"text":"pizza","find":null}""", """{"do":"type","find":"Note","text":" x "}""",
            """{"do":"type","text":"${"a".repeat(8_192)}"}""", """{"do":"scroll_down","item":3}""", """{"do":"scroll_up","find":"Rows"}""", """{"do":"scroll_down"}""", """{"do":"back"}""")
        assertEquals(listOf("tap", "type", "type", "type", "scroll_down", "scroll_up", "scroll_down", "back"), steps.map { it.act })
        assertEquals(listOf("Open", "Search", null, null, "", null, null, null), steps.map { it.item?.label })
        assertEquals(listOf(null, null, "Note", null, null, "Rows", null, null), steps.map { it.find })
        assertEquals(listOf("", "pizza", " x "), steps.take(3).map { it.text })
        assertEquals(listOf(true, false), steps.take(2).map { it.critical })
    }

    /** The good first step must not run either, so the whole plan is refused. */
    @Test fun aWrongStepIsNamed() {
        for ((step, why) in listOf(
            "5" to "it needs do",
            "{}" to "it needs do",
            """{"do":null,"item":1}""" to "it needs do",
            """{"do":"wiggle","find":"Open"}""" to "do is one of tap, type, scroll_down, scroll_up, back",
            """{"do":5,"find":"Open"}""" to "do is one of tap, type, scroll_down, scroll_up, back",
            """{"do":"tap"}""" to "tap needs item or find",
            """{"do":"tap","item":1,"find":"Open"}""" to "use item or find, not both",
            """{"do":"type","item":2,"find":"Search","text":"x"}""" to "use item or find, not both",
            """{"do":"tap","find":"Open","text":"x"}""" to "tap takes no text",
            """{"do":"tap","x":5,"y":5}""" to "tap takes no x",
            """{"do":"type","text":"x","critical":true}""" to "type takes no critical",
            """{"do":"scroll_down","text":"x"}""" to "scroll_down takes no text",
            """{"do":"back","item":1}""" to "back takes no item",
            """{"do":"tap","item":4}""" to "there is no number 4 in the list you got",
            """{"do":"tap","item":0}""" to "there is no number 0 in the list you got",
            """{"do":"tap","item":"1"}""" to "item is a whole number",
            """{"do":"tap","item":1.5}""" to "item is a whole number",
            """{"do":"type","item":1,"text":"x"}""" to "number 1 is no field",
            """{"do":"scroll_up","item":2}""" to "number 2 is no list",
            """{"do":"tap","find":" "}""" to "find is the name of a thing",
            """{"do":"tap","find":7}""" to "find is the name of a thing",
            """{"do":"tap","find":"Open","critical":"yes"}""" to "critical is true or false",
            """{"do":"type"}""" to "text has 1 to 8192 characters",
            """{"do":"type","text":""}""" to "text has 1 to 8192 characters",
            """{"do":"type","text":7}""" to "text has 1 to 8192 characters",
            """{"do":"type","text":"${"a".repeat(8_193)}"}""" to "text has 1 to 8192 characters"))
            assertEquals("step 2: $why", wrong(open, step))
    }

    /** Such as an app that allows no screenshots. */
    @Test fun withoutAListOnlyNamesWork() {
        assertEquals("step 2: there is no number 1 in the list you got", wrong(open, """{"do":"tap","item":1}""", list = null))
        assertEquals("Open", read(open, list = null).single().find)
    }

    @Test fun aPlanHasOneToEightSteps() {
        assertEquals(8, read(*Array(8) { open }).size)
        for (steps in listOf(emptyArray(), Array(9) { open })) assertEquals("steps is a list of 1 to 8 steps", wrong(*steps))
        assertThrows(IllegalArgumentException::class.java) { Steps.read(null, list) }
    }

    @Test fun someButtonsNeedAPageThatWasSeen() {
        for (label in listOf("OK", "ok", "Okay", "Yes", "Yes, I'm in", "Continue", "Continue as Dana", "Allow", "Don't allow", "Allow only while using the app", "Allow\nall", "I agree", "Accept all", "Turn on", "Enable", "Got it", "Proceed", "I agree to the Terms of Service and the rest", "הפעלה", "לאשר הכול", "הסכמה", "אני מסכים", "הפעל",
            "כן", "אישור", "אוקיי", "אוקי", "בסדר", "המשך", "המשיכי", "המשיכו", "להמשיך", "אפשר", "אפשרי", "לאפשר", "לא לאפשר", "אִישׁוּר",
            // Nobody knows what it does.
            "", " \n", "\u200f")) assertTrue(label, Steps.confirms(label))
        for (label in listOf("Book", "Tokyo", "Open", "Search", "+", "Allowance", "Discontinue", "Turn off", "Agreement", "ביטול", "חיפוש", "Read how we continue to improve your maps"))
            assertFalse(label, Steps.confirms(label))
    }

    @Test fun onlyAPlanThatTypesCountsAsTyping() {
        fun call(name: String, arguments: String) = ToolCall("a", name, JSONObject(arguments))
        assertTrue(Steps.types(call("steps", """{"steps":[$open,{"do":"type","text":"x"}]}""")))
        for (other in listOf(call("steps", """{"steps":[$open]}"""), call("steps", """{"steps":[5,"type"]}"""), call("steps", """{"steps":"type"}"""), call("steps", "{}"),
            call("tap", """{"steps":[{"do":"type"}]}"""))) assertFalse(Steps.types(other))
    }

    /** What counts as another way to do a task, or as a page that was left, goes by these. */
    @Test fun aPlanCountsAsTheToolsItStandsFor() {
        fun tools(steps: String) = Steps.tools(ToolCall("a", "steps", JSONObject("""{"steps":$steps}""")))
        assertEquals(listOf("tap", "type_text", "swipe", "swipe", "go_back"), tools("""[$open,{"do":"type","text":"x"},{"do":"scroll_down"},{"do":"scroll_up"},{"do":"back"}]"""))
        assertEquals(emptyList<String>(), tools("""[5,{"do":"wiggle"}]""") + tools("\"tap\""))
    }

    private var field: Any? = "Title"
    private var inputs = 3
    private var connected = true
    private fun keyboard() = Keyboard({ field }, { inputs }, { connected }).apply { looked() }

    /** A slow app connects a field long after the tap. */
    @Test fun aTextWaitsUntilTheKeyboardHasTheField() {
        val keyboard = keyboard()
        assertTrue("Nothing moved", keyboard.ready)
        keyboard.acting()
        assertTrue("The tap moved nothing", keyboard.ready)
        field = "Note"
        assertFalse(keyboard.ready)
        keyboard.looked()
        assertFalse("A new picture connects nothing", keyboard.ready)
        inputs++
        assertTrue(keyboard.ready)
        // After the text, such as in the fields of a code.
        keyboard.acting()
        field = "Address"
        assertFalse(keyboard.ready)
        connected = false
        assertTrue("The text goes straight to the field", keyboard.ready)
    }

    /** The first field that connects can be the one before. */
    @Test fun twoTapsInARowAreNotClear() {
        for (last in listOf("Address", "Title")) {
            field = "Title"
            val keyboard = keyboard()
            keyboard.acting()
            field = "Note"
            keyboard.acting()
            field = last
            inputs++
            assertFalse(last, keyboard.ready)
            // The next picture comes seconds later.
            keyboard.looked()
            assertTrue(last, keyboard.ready)
        }
    }

    /** Back closes a dialog with a field in it. */
    @Test fun aFieldBehindADialogWaitsToo() {
        val keyboard = keyboard()
        keyboard.acting()
        field = null
        assertTrue("There is no field", keyboard.ready)
        keyboard.acting()
        field = "Note"
        assertFalse(keyboard.ready)
        inputs++
        assertTrue(keyboard.ready)
    }

    /** It has no field, and the app does not connect the one below it again. */
    @Test fun aMenuDoesNotStopTyping() {
        val keyboard = keyboard()
        keyboard.acting()
        field = null
        keyboard.acting()
        field = "Title"
        assertTrue(keyboard.ready)
        // Over several answers.
        field = null
        keyboard.looked()
        keyboard.acting()
        field = "Title"
        assertTrue(keyboard.ready)
        field = "Note"
        assertFalse(keyboard.ready)
        // It was open before Halo saw any field.
        field = null
        val late = keyboard()
        late.acting()
        field = "Title"
        late.looked()
        assertTrue(late.ready)
    }

    /** Behind a menu, the field of the page is on no list, and it gets the focus back when the menu closes. */
    @Test fun aFieldThatHadTheFocusIsNoNewOne() {
        val keyboard = keyboard()
        keyboard.acting()
        field = null
        keyboard.looked()
        keyboard.acting()
        // A dialog connects its own field, and then the count changes.
        inputs++
        keyboard.looked()
        assertTrue(keyboard.knows("Title"))
        assertFalse(keyboard.knows("Label"))
        keyboard.forget()
        assertFalse(keyboard.knows("Title"))
    }

    /** Letters that no phone shows could hide a text for someone else. */
    @Test fun hiddenLettersAreNotTyped() = assertEquals("pizza", read("""{"do":"type","text":"piz\u200bza"}""").single().text)

    @Test fun theToolLeavesTheRulesToHalo() {
        val tools = ServerChat.ALL.let { all -> List(all.length()) { all.getJSONObject(it).getJSONObject("function") } }
        val steps = tools.single { it.getString("name") == "steps" }.getJSONObject("parameters")
        assertEquals(listOf("steps"), ServerChat.fields("steps"))
        val step = steps.getJSONObject("properties").getJSONObject("steps").also { assertEquals("array", it.getString("type")) }.getJSONObject("items")
        assertEquals("""["do"]""", step.getJSONArray("required").toString())
        val fields = step.getJSONObject("properties")
        assertEquals(mapOf("do" to "string", "item" to "integer", "find" to "string", "text" to "string", "critical" to "boolean"),
            fields.keys().asSequence().associateWith { fields.getJSONObject(it).getString("type") })
        assertEquals("""["tap","type","scroll_down","scroll_up","back"]""", fields.getJSONObject("do").getJSONArray("enum").toString())
        assertFalse("anyOf" in steps.toString())
        assertEquals("steps", ServerChat.known("steps"))
    }

    @Test fun thePromptExplainsStepsOnce() {
        val chat = ServerChat("https://example.com/v1", "", "some-model", "\n- Battery: 80%")
        val system = chat.ask("The screen now.", null, steps = true).getJSONArray("messages").getJSONObject(0).getString("content")
        assertEquals(2, system.split("Prefer steps with these numbers to tapping points.").size)
        assertTrue("\n- Battery: 80%" in system)
    }
}
