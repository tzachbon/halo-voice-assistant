package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class LabelSpeechTest {
    private val spoken = mutableListOf<String>()
    private val ids = mutableListOf<String>()
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val states = mutableListOf<Boolean>()
    private var accepts = true
    /** What the voice has read so far of its newest text. */
    private var reached = ""
    private var stops = 0
    private var shutdowns = 0
    private var quiet = true
    private var ready: () -> Unit = {}
    private val voices = mutableListOf<String>()
    private val exact = mutableListOf<Boolean>()
    private val online = mutableListOf<Boolean>()
    private val languages = mutableListOf<String>()
    private var detects = true
    private val guesses = mutableListOf<(Guess?) -> Unit>()
    private val speech = LabelSpeech(object : LabelSpeech.Speaker {
        override fun detect(text: String, done: (Guess?) -> Unit) {
            if (detects) done(null) else guesses.add(done)
        }
        override fun speak(words: Words, id: String, online: Boolean): Boolean {
            spoken.add(words.text)
            voices.add(words.language)
            exact.add(words.exact)
            this@LabelSpeechTest.online.add(online)
            ids.add(id)
            return accepts
        }
        override fun stop() { stops++ }
        override fun read(id: String) = if (id == ids.lastOrNull()) reached else ""
        override fun shutdown() { shutdowns++ }
    }, { ms, run -> timers.add(ms to run) }, object : LabelSpeech.Microphone {
        override fun hold(ready: () -> Unit) {
            if (states.lastOrNull() != true) states.add(true)
            if (quiet) ready() else this@LabelSpeechTest.ready = ready
        }
        override fun release() { states.add(false) }
    }, "en") { languages.add(it) }

    /** Runs the timers set so far, but not the ones they set. */
    private fun fire(ms: Long) = timers.filter { it.first == ms }.also { timers.removeAll(it) }.forEach { it.second() }

    @Test fun newReplyReplacesTheLastWithoutReopeningTheMicrophone() {
        speech.reply("It is\n 9:41")
        speech.reply("Anything else?")
        assertEquals(listOf("It is 9:41", "Anything else?"), spoken)
        assertEquals(listOf(true), states)
        // The engine reports the flushed utterance as done. The new one still owns the speaker.
        speech.finished(ids[0])
        assertEquals(listOf(true), states)
        speech.started(ids[1])
        speech.finished(ids[1])
        fire(250L)
        assertEquals(listOf(true, false), states)
    }

    @Test fun silentEngineCannotHoldTheMicrophoneForever() {
        speech.reply("Hello")
        speech.started(ids[0])
        // A network voice can start and then stall, so a voice on the phone gets a try.
        fire(5_000L + 5 * 150L)
        assertEquals(listOf(true, false), online)
        assertEquals(listOf(true), states)
        speech.started(ids[1])
        fire(5_000L + 5 * 150L)
        assertEquals(1, stops)
        assertEquals(listOf(true, false), states)
        accepts = false
        speech.reply("Again")
        assertEquals(listOf("Hello", "Hello", "Again", "Again"), spoken)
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

    private val hebrew = "\u05d4\u05e9\u05e2\u05d4 \u05e2\u05db\u05e9\u05d9\u05d5 \u05e2\u05e9\u05e8 \u05d5\u05d7\u05e6\u05d9"

    @Test fun aSlowDetectionNeverLetsAnOldReplySpeakAfterANewerOne() {
        detects = false
        speech.reply(hebrew)
        speech.reply("The time is half past ten")
        guesses[1](Guess("en", 1f))
        guesses[0](Guess("he", 1f))
        assertEquals(listOf("The time is half past ten"), spoken)
        assertTrue(languages.isEmpty())
        // Halo's own line also replaces a reply that is still being detected.
        speech.reply(hebrew)
        speech.say(Phrases.sent)
        guesses[2](Guess("he", 1f))
        assertEquals("Sent.", spoken.last())
        assertEquals(2, spoken.size)
    }

    @Test fun aMissingDetectionOnlyDelaysTheReply() {
        detects = false
        speech.reply("The time is half past ten")
        assertTrue(spoken.isEmpty())
        fire(1_000L)
        guesses[0](Guess("fr", 1f))
        assertEquals(listOf("The time is half past ten"), spoken)
        assertEquals(listOf("en"), voices)
    }

    @Test fun detectionDuringShutdownIsIgnored() {
        detects = false
        speech.reply(hebrew)
        speech.shutdown()
        guesses[0](Guess("he", 1f))
        assertTrue(spoken.isEmpty())
        assertTrue(languages.isEmpty())
    }

    @Test fun halosOwnLinesFollowTheConversation() {
        detects = false
        speech.reply(hebrew)
        guesses[0](Guess("he", 1f))
        assertEquals(listOf("he"), languages)
        speech.say(Phrases.calling("Dana"))
        assertEquals(Phrases.calling("Dana").hebrew, spoken.last())
        assertEquals("he", voices.last())
    }

    @Test fun aFailedVoiceIsReplacedByAnOfflineOneAndThenGivesUp() {
        speech.reply("Hello")
        speech.failed(ids[0])
        assertEquals(listOf("Hello", "Hello"), spoken)
        assertEquals(listOf(true, false), online)
        assertEquals(listOf(true), states)
        // The first try is over, whatever the engine still says about it.
        speech.failed(ids[0])
        speech.finished(ids[0])
        assertTrue(speech.speaking)
        speech.failed(ids[1])
        assertEquals(2, spoken.size)
        assertEquals(listOf(true, false), states)
        assertFalse(speech.speaking)
    }

    @Test fun aNewReplySilencesTheOldOneBeforeItsLanguageIsKnown() {
        speech.reply("Hello")
        detects = false
        speech.reply("The time is half past ten")
        assertEquals(1, stops)
        // Without words of its own yet, a timeout must not bring the old reply back.
        speech.failed("joyride-2")
        assertEquals(listOf("Hello"), spoken)
    }

    @Test fun aLineTellsWhetherAllOfItWasRead() {
        val told = mutableListOf<Boolean>()
        speech.say(Phrases.sent) { told.add(it) }
        speech.failed(ids[0])
        assertTrue(told.isEmpty())
        speech.finished(ids[1])
        fire(250L)
        assertEquals(listOf(true), told)
        accepts = false
        speech.say(Phrases.sent) { told.add(it) }
        assertEquals(listOf(true, false), told)
        accepts = true
        speech.say(Phrases.sent) { told.add(it) }
        speech.reply("Hello")
        assertEquals(listOf(true, false, false), told)
    }

    /** What is kept of a line is what the user could hear, however it ended. */
    @Test fun aLineTellsHowMuchOfItWasRead() {
        val heard = mutableListOf<String?>()
        fun reply() = speech.reply("One. Two.") { heard.add(it) }
        reply()
        speech.finished(ids.last())
        // Late reports about the same line say nothing new.
        speech.failed(ids.last())
        speech.finished(ids.last())
        fire(250L)
        speech.hush()
        assertEquals(listOf<String?>(null), heard)
        reached = "One. "
        for (end in listOf({ speech.hush() }, { speech.reply("Hello") }, { speech.say(Phrases.sent) }, { speech.shutdown() })) {
            heard.clear()
            reply()
            assertTrue(heard.isEmpty())
            end()
            assertEquals(listOf<String?>("One. "), heard)
        }
    }

    @Test fun aLineThatWasNotReadSaysSo() {
        val heard = mutableListOf<String?>()
        accepts = false
        speech.say(Phrases.sent, { heard.add(it) })
        accepts = true
        speech.say(Phrases.texting("Dana", "x".repeat(4_000)), { heard.add(it) }) {}
        assertEquals(listOf<String?>("", ""), heard)
    }

    @Test fun aFinishedLineIsNeverReadAgain() {
        val told = mutableListOf<Boolean>()
        speech.say(Phrases.sent) { told.add(it) }
        speech.finished(ids[0])
        // The watchdog can fire while the last word leaves the room.
        speech.failed(ids[0])
        speech.finished(ids[0])
        assertEquals(1, spoken.size)
        var idle = 0
        speech.idle = { idle++ }
        fire(250L)
        assertEquals(listOf(true, false), states)
        assertEquals(listOf(true), told)
        assertEquals(1, idle)
    }

    @Test fun onlyAnAnnouncementInsistsOnAVoiceInItsLanguage() {
        speech.reply("Hello")
        speech.say(Phrases.sent)
        speech.say(Phrases.calling("Dana")) {}
        speech.failed(ids.last())
        assertEquals(listOf(false, false, true, true), exact)
    }

    @Test fun anAnnouncementTooLongToReadIsRefused() {
        val told = mutableListOf<Boolean>()
        speech.say(Phrases.texting("Dana", "x".repeat(4_000))) { told.add(it) }
        assertEquals(listOf(false), told)
        assertTrue(spoken.isEmpty())
        assertTrue(states.isEmpty())
    }

    @Test fun aCommandCanSwitchTheLanguage() {
        speech.follow("iw")
        speech.follow("he")
        speech.follow("zz")
        assertEquals(listOf("he"), languages)
        speech.say(Phrases.sent)
        assertEquals("he", voices.last())
    }

    @Test fun aVoiceThatNeverStartsIsReplaced() {
        speech.reply("Hello")
        fire(4_000L)
        assertEquals(listOf(true, false), online)
        speech.finished(ids[1])
        fire(250L)
        speech.reply("Again")
        speech.started(ids[2])
        fire(4_000L)
        assertEquals(3, spoken.size)
    }

    @Test fun nothingIsSpokenAfterShutdown() {
        speech.reply("Hello")
        speech.shutdown()
        speech.shutdown()
        speech.reply("Late")
        assertEquals(listOf("Hello"), spoken)
        assertEquals(1, shutdowns)
    }
}
