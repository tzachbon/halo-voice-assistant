package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.PhoneCommand
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StaleInputTest {
    @Test fun noCallOrMessageFromBeforeAStopStarts() {
        // Direction marks do not hide a command.
        for (text in listOf("@call Dana", "@\u200fcall Dana", "@s\u200ems/he Dana | hi", "@whatsapp Dana | hi")) {
            assertTrue(text, tooLate(PhoneCommand.parse(text), true))
            assertFalse(text, tooLate(PhoneCommand.parse(text), false))
        }
        for (text in listOf("@open Clock", "It is ten.")) assertFalse(text, tooLate(PhoneCommand.parse(text), true))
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
