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
        mic.hold(true)
        mic.connect()
        // The WebRTC track rejects a change to the state it already has.
        assertTrue(requests.isEmpty())
        mic.hold(false)
        assertEquals(listOf(true), requests)
        mic.mute(true)
        mic.hold(true)
        mic.hold(false)
        assertEquals(listOf(true, false), requests)
        mic.hold(true)
        mic.mute(false)
        assertEquals(listOf(true, false), requests)
        assertEquals(R.string.listening, messages.last())
        mic.hold(false)
        assertEquals(listOf(true, false, true), requests)
    }
}
