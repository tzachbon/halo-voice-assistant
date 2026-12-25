package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Voiced
import org.junit.Assert.*
import org.junit.Test

class VoicedTest {
    private val voice = Voiced()

    @Test fun aVoiceIsReportedAtItsFirstSound() {
        assertNull(voice.hears(.01, 1_000))
        assertEquals(true, voice.hears(.2, 1_020))
        assertNull(voice.hears(.3, 1_040))
    }

    @Test fun aShortPauseIsStillTheSameVoice() {
        voice.hears(.2, 1_000)
        assertNull(voice.hears(.01, 1_600))
        assertNull(voice.hears(.2, 1_610))
        assertNull(voice.hears(.01, 2_210))
        assertEquals(false, voice.hears(.01, 2_211))
    }

    @Test fun theNextSentenceBeginsAgain() {
        voice.hears(.2, 1_000)
        voice.hears(.01, 1_700)
        assertEquals(true, voice.hears(.2, 1_720))
    }
}
