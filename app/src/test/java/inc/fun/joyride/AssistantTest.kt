package inc.`fun`.joyride

import android.service.voice.VoiceInteractionSession.*
import org.junit.Assert.*
import org.junit.Test

class AssistantTest {
    @Test fun onlyTheUsersGestureOnAnUnlockedPhoneStartsASession() {
        val context = SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT
        assertTrue(startsSession(context or SHOW_SOURCE_ASSIST_GESTURE, locked = false))
        assertFalse(startsSession(context or SHOW_SOURCE_ASSIST_GESTURE, locked = true))
        // Activity.showAssist() from whichever app is on screen.
        assertFalse(startsSession(context or SHOW_SOURCE_APPLICATION, locked = false))
        assertFalse(startsSession(0, locked = false))
    }
}
