package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityServiceInfo.*
import org.junit.Assert.*
import org.junit.Test

class CaptureTierTest {
    private val all = CAPABILITY_CAN_PERFORM_GESTURES or CAPABILITY_CAN_TAKE_SCREENSHOT

    @Test fun screenshotsNeedTheCapabilityAndAWorkingDevice() {
        assertTrue(canCapture(all, broken = false))
        // Both of these fall back to Android's screen sharing prompt.
        assertFalse(canCapture(CAPABILITY_CAN_PERFORM_GESTURES, broken = false))
        assertFalse(canCapture(all, broken = true))
    }

    @Test fun onlyAPictureOfTheCurrentWindowIsSent() {
        assertTrue(currentPicture(7, 7, 1080, 2424, 540, 1212))
        assertFalse(currentPicture(7, 8, 1080, 2424, 540, 1212))
        assertFalse(currentPicture(-1, -1, 1080, 2424, 540, 1212))
        assertFalse(currentPicture(7, 7, 2424, 1080, 540, 1212))
    }

    @Test fun aRequestEndsOnceEvenWhenItsResultIsLateOrLost() {
        val ends = mutableListOf<Boolean>()
        val finish = Once { ends.add(it) }
        finish(false)
        finish(true)
        assertEquals(listOf(false), ends)
        assertTrue(finish.done)
    }
}
