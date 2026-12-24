package inc.`fun`.joyride.skydive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StaleInputTest {
    @Test fun aServerNeedsAPictureOfThisWindowToo() {
        assertFalse(outdated(4, 4))
        for ((seen, now) in listOf(null to 4L, 3L to 4L, 4L to -1L, -1L to -1L, null to -1L)) assertTrue(outdated(seen, now))
    }

    @Test fun theLogHoldsOnlyWordsItKnows() {
        assertEquals("turn.created", Diary.kinds("""{"type":"turn.created","turn":{"role":"user"}}"""))
        assertEquals("other other", Diary.kinds("""{"type":"private_note","x":{"type":"dana.levi"}}"""))
    }

    @Test fun aTouchAimedAtAnotherPanelStateIsRefused() {
        val aimed = JSONObject().put("panel", 1)
        for (method in listOf("click", "drag")) {
            assertTrue(missesPanel(method, aimed, 2))
            assertFalse(missesPanel(method, aimed, 1))
            // My server checks this itself.
            assertFalse(missesPanel(method, JSONObject(), 2))
        }
        assertFalse(missesPanel("type_text", aimed, 2))
    }
}
