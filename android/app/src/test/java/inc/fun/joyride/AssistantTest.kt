package inc.`fun`.joyride

import android.service.voice.VoiceInteractionSession.*
import org.junit.Assert.*
import org.junit.Test

class AssistantTest {
    /** Anyone may end a talk there, and nobody may begin one. */
    @Test fun theGestureOnALockedPhoneOnlyEndsATalk() {
        val gesture = SHOW_WITH_ASSIST or SHOW_SOURCE_ASSIST_GESTURE
        assertTrue(stopsSession(gesture, locked = true, running = true))
        assertFalse(startsSession(gesture, locked = true))
        assertFalse(stopsSession(gesture, locked = true, running = false))
        // On an open phone it first cancels what is about to happen.
        assertFalse(stopsSession(gesture, locked = false, running = true))
        assertFalse(stopsSession(SHOW_WITH_ASSIST or SHOW_SOURCE_APPLICATION, locked = true, running = true))
    }

    @Test fun onlyTheUsersGestureOnAnUnlockedPhoneStartsASession() {
        val context = SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT
        assertTrue(startsSession(context or SHOW_SOURCE_ASSIST_GESTURE, locked = false))
        assertFalse(startsSession(context or SHOW_SOURCE_ASSIST_GESTURE, locked = true))
        // Activity.showAssist() from whichever app is on screen.
        assertFalse(startsSession(context or SHOW_SOURCE_APPLICATION, locked = false))
        assertFalse(startsSession(0, locked = false))
    }
}
