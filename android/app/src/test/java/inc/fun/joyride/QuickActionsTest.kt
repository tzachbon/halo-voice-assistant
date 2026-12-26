package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Phrases
import inc.`fun`.joyride.skydive.ServerChat
import inc.`fun`.joyride.skydive.ToolCall
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QuickActionsTest {
    private fun call(name: String, arguments: String) = ToolCall("", name, JSONObject(arguments))
    private fun hour(value: String) = QuickActions.whole(call("set_alarm", """{"hour":$value}"""), "hour", 0..23)

    @Test fun onlyAWholeNumberInRangeCounts() {
        assertEquals(listOf(0, 7, 23, 7, 7), listOf("0", "7", "23", "\"7\"", "7.0").map(::hour))
        for (wrong in listOf("24", "-1", "7.5", "\"seven\"", "null", "\"\"", "true", "1e99", "\"10d\"", "\"7f\"", "\"NaN\"")) assertNull(wrong, hour(wrong))
        assertNull(QuickActions.whole(call("volume", "{}"), "percent", 0..100))
    }

    @Test fun aDayThatIsNotUnderstoodIsNotLeftOut() {
        fun days(value: String) = QuickActions.days(call("set_alarm", """{"days":$value}"""))
        assertEquals(listOf(1, 2, 7), days("""["Saturday","monday"," sunday ","Monday"]"""))
        assertEquals(emptyList<Int>(), days("[]"))
        assertEquals(emptyList<Int>(), days("null"))
        for (wrong in listOf("""["monday","weekdays"]""", "\"monday\"", "[2]")) assertNull(wrong, days(wrong))
    }

    @Test fun theVolumeStaysInRange() {
        assertEquals(listOf(25, 0, 17, 13, 0), listOf(QuickActions.level("up", null, 24, 25), QuickActions.level("down", null, 1, 25),
            QuickActions.level("up", null, 14, 25), QuickActions.level("set", 50, 0, 25), QuickActions.level("mute", null, 9, 25)))
        assertEquals("One percent is not silent", 1, QuickActions.level("set", 1, 9, 25))
        assertEquals(0, QuickActions.level("set", 0, 9, 25))
        assertEquals("A phone with few steps", 3, QuickActions.level("up", null, 2, 5))
        assertNull(QuickActions.level("set", null, 9, 25))
        assertNull(QuickActions.level("louder", null, 9, 25))
    }

    @Test fun haloSaysWhatItIsSetting() {
        assertEquals("Setting an alarm for 12:05 AM.", Phrases.settingAlarm(0, 5, emptyList()).english)
        assertEquals("Setting an alarm for 12:00 PM every Sunday and Friday.", Phrases.settingAlarm(12, 0, listOf(1, 6)).english)
        assertEquals("מכוונים את השעון המעורר ל-19:30 בכל יום.", Phrases.settingAlarm(19, 30, (1..7).toList()).hebrew)
        assertEquals("Setting a timer for 1 hour, 1 minute and 30 seconds.", Phrases.settingTimer(3690).english)
        assertEquals("Setting a timer for 10 minutes.", Phrases.settingTimer(600).english)
        assertEquals("Setting a timer for 24 hours.", Phrases.settingTimer(86400).english)
    }

    @Test fun theModelIsOfferedEachOneAndMayLeaveOutTheRest() {
        val tools = List(ServerChat.TOOLS.length()) { ServerChat.TOOLS.getJSONObject(it).getJSONObject("function") }.associateBy { it.getString("name") }
        assertTrue(tools.keys.containsAll(QuickActions.NAMES))
        assertTrue(call("set_alarm", """{"hour":7,"minute":0}""").complete)
        assertFalse(call("set_alarm", """{"hour":7}""").complete)
        assertEquals("string", tools.getValue("set_alarm").getJSONObject("parameters").getJSONObject("properties").getJSONObject("days").getJSONObject("items").getString("type"))
    }
}
