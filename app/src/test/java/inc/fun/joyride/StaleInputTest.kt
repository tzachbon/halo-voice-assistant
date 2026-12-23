package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.PhoneCommand
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StaleInputTest {
    @Test fun noCallOrMessageStartsWithoutACurrentPicture() {
        // Direction marks do not hide a command.
        for (text in listOf("@call Dana", "@\u200fcall Dana", "@s\u200ems/he Dana | hi", "@whatsapp Dana | hi")) assertTrue(text, needsPicture(PhoneCommand.parse(text)))
        for (text in listOf("@open Clock", "It is ten.")) assertFalse(text, needsPicture(PhoneCommand.parse(text)))
    }

    @Test fun aServerNeedsAPictureOfThisWindowToo() {
        assertFalse(outdated(4, 4))
        for ((seen, now) in listOf(null to 4L, 3L to 4L, 4L to -1L, -1L to -1L, null to -1L)) assertTrue(outdated(seen, now))
    }

    @Test fun theLogHoldsOnlyWordsItKnows() {
        assertEquals("computer.commands ready computer.click", Diary.kinds(
            """{"type":"computer.commands","updates":[{"op":"ready","command":{"type":"computer.click"}}]}"""))
        assertEquals("computer.commands other other", Diary.kinds(
            """{"type":"computer.commands","status":"private_note","x":{"type":"dana.levi"}}"""))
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
