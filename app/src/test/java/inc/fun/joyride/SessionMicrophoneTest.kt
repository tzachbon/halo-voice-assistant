package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.R
import org.junit.Assert.*
import org.junit.Test

class SessionMicrophoneTest {
    private val requests = mutableListOf<Boolean>()
    private val callbacks = mutableListOf<() -> Unit>()
    private val messages = mutableListOf<Int>()
    private val mic = SessionMicrophone({ enabled, applied ->
        requests.add(enabled)
        callbacks.add(applied)
    }, { messages.add(it) })

    @Test fun mutedStartNeverEnablesCaptureUntilUnmute() {
        mic.mute(true)
        assertEquals(R.string.connecting_muted, messages.last())
        mic.connect()
        mic.connect()
        assertTrue(requests.isEmpty())
        assertEquals(R.string.microphone_muted, messages.last())
        mic.mute(false)
        assertEquals(listOf(true), requests)
        assertEquals(R.string.microphone_muted, messages.last())
        callbacks.single()()
        assertEquals(R.string.listening, messages.last())
    }

    @Test fun unmuteDuringSetupWaitsForConnection() {
        mic.mute(true)
        mic.mute(false)
        assertEquals(R.string.connecting, messages.last())
        assertTrue(requests.isEmpty())
        mic.connect()
        assertEquals(listOf(true), requests)
    }

    @Test fun lateStartCallbackCannotOverrideMute() {
        mic.connect()
        mic.mute(true)
        assertEquals(listOf(true, false), requests)
        callbacks.first()()
        assertTrue(messages.isEmpty())
        callbacks.last()()
        assertEquals(R.string.microphone_muted, messages.last())
    }

    @Test fun speechPausesRecordingButNeverOverridesMute() {
        mic.hold {}
        mic.connect()
        // The WebRTC track rejects a change to the state it already has.
        assertTrue(requests.isEmpty())
        mic.release()
        assertEquals(listOf(true), requests)
        mic.mute(true)
        mic.hold {}
        mic.release()
        assertEquals(listOf(true, false), requests)
        mic.hold {}
        mic.mute(false)
        assertEquals(listOf(true, false), requests)
        assertEquals(R.string.listening, messages.last())
        mic.release()
        assertEquals(listOf(true, false, true), requests)
    }

    @Test fun speechWaitsUntilRecordingHasStopped() {
        var spoken = ""
        mic.hold { spoken += "before " }
        assertEquals("before ", spoken)
        mic.release()
        mic.connect()
        callbacks.removeAt(0)()
        mic.hold { spoken += "stale " }
        mic.hold { spoken += "reply" }
        assertEquals("before ", spoken)
        callbacks.removeAt(0)()
        assertEquals("before reply", spoken)
        // An old acknowledgement says nothing about a newer request.
        mic.release()
        mic.hold { spoken += " again" }
        callbacks.removeAt(0)()
        assertEquals("before reply", spoken)
        callbacks.removeAt(0)()
        assertEquals("before reply again", spoken)
    }
}
