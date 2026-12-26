package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.SharedSound
import org.junit.Assert.*
import org.junit.Test

/** What two calls do to the audio mode of the phone. [LivePeer] only carries out what is decided here. */
class LivePeerTest {
    private companion object {
        const val NORMAL = 0
        const val COMMUNICATION = 3
    }
    private var mode = NORMAL
    private val shared = SharedSound()
    private val first = Any()
    private val second = Any()
    private fun connects(call: Any) { shared.take(call, mode); mode = COMMUNICATION }
    private fun closes(call: Any) { shared.leave(call)?.let { mode = it } }

    @Test fun oneCallPutsTheModeBack() {
        connects(first)
        assertEquals(COMMUNICATION, mode)
        closes(first)
        assertEquals(NORMAL, mode)
    }

    /** At a lock, the new call starts before the old one closes. */
    @Test fun theNewCallKeepsTheSoundWhenTheOldOneCloses() {
        connects(first)
        connects(second)
        closes(first)
        assertEquals(COMMUNICATION, mode)
        closes(second)
        assertEquals(NORMAL, mode)
    }

    @Test fun aCallThatNeverConnectedTakesNothingAway() {
        connects(first)
        closes(second)
        assertEquals(COMMUNICATION, mode)
        closes(first)
        assertEquals(NORMAL, mode)
    }

    /** It can also break right after it connected. */
    @Test fun theOldCallGoesOnWhenTheNewOneClosesFirst() {
        connects(first)
        connects(second)
        closes(second)
        assertEquals(COMMUNICATION, mode)
        closes(first)
        assertEquals(NORMAL, mode)
    }

    /** Another app can have changed it between two sessions. */
    @Test fun theNextSessionLearnsTheModeAgain() {
        connects(first)
        closes(first)
        closes(first)
        mode = 1
        connects(second)
        closes(second)
        assertEquals(1, mode)
    }
}
