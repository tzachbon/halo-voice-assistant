package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class LabelSpeechTest {
    private val spoken = mutableListOf<String>()
    private val ids = mutableListOf<String>()
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val states = mutableListOf<Boolean>()
    private var accepts = true
    private var stops = 0
    private var shutdowns = 0
    private var quiet = true
    private var ready: () -> Unit = {}
    private val speech = LabelSpeech(object : LabelSpeech.Speaker {
        override fun speak(text: String, id: String): Boolean {
            spoken.add(text)
            ids.add(id)
            return accepts
        }
        override fun stop() { stops++ }
        override fun shutdown() { shutdowns++ }
    }, { ms, run -> timers.add(ms to run) }, object : LabelSpeech.Microphone {
        override fun hold(ready: () -> Unit) {
            if (states.lastOrNull() != true) states.add(true)
            if (quiet) ready() else this@LabelSpeechTest.ready = ready
        }
        override fun release() { states.add(false) }
    })

    @Test fun newReplyReplacesTheLastWithoutReopeningTheMicrophone() {
        speech.reply("It is\n 9:41")
        speech.reply("Anything else?")
        assertEquals(listOf("It is 9:41", "Anything else?"), spoken)
        assertEquals(listOf(true), states)
        // The engine reports the flushed utterance as done. The new one still owns the speaker.
        speech.finished(ids[0])
        timers.forEach { it.second() }
        assertEquals(listOf(true, false), states)
    }

    @Test fun statusNeverCutsOffAReply() {
        speech.status("Opening Clock")
        speech.reply("It is 9:41")
        speech.status("Waiting")
        assertEquals(listOf("Opening Clock", "It is 9:41"), spoken)
        speech.finished(ids.last())
        timers.last().second()
        speech.status("Waiting")
        assertEquals("Waiting", spoken.last())
    }

    @Test fun silentEngineCannotHoldTheMicrophoneForever() {
        speech.reply("Hello")
        timers.single().second()
        assertEquals(1, stops)
        assertEquals(listOf(true, false), states)
        accepts = false
        speech.reply("Again")
        assertEquals(listOf(true, false, true, false), states)
        assertEquals(2, stops)
    }

    @Test fun aReplyWaitsForTheMicrophoneAndIsDroppedAfterShutdown() {
        quiet = false
        speech.reply("Hello")
        assertTrue(spoken.isEmpty())
        ready()
        assertEquals(listOf("Hello"), spoken)
        speech.reply("Late")
        speech.shutdown()
        ready()
        assertEquals(listOf("Hello"), spoken)
    }

    @Test fun nothingIsSpokenAfterShutdown() {
        speech.reply("Hello")
        speech.shutdown()
        speech.shutdown()
        speech.reply("Late")
        speech.status("Late")
        assertEquals(listOf("Hello"), spoken)
        assertEquals(1, shutdowns)
    }
}
