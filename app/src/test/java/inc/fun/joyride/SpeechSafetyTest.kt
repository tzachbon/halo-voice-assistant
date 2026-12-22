package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Random sessions with an unreliable speech engine. The rules must hold in every one of them. */
class SpeechSafetyTest {
    private class Session(seed: Int) {
        val random = Random(seed)
        var now = 0L
        private var order = 0
        private val timers = mutableListOf<Triple<Long, Int, () -> Unit>>()
        private val cancellable = mutableSetOf<Int>()
        var held = false
        private var playing: Words? = null
        private var playingId = ""
        private var stalled = false
        private val readAt = mutableMapOf<String, Long>()
        val asked = mutableSetOf<String>()
        val ended = mutableSetOf<String>()
        val ran = mutableListOf<String>()
        var cancelledAt = -1L

        private fun at(time: Long, run: () -> Unit) = order++.also { timers.add(Triple(time, it, run)) }

        private fun interrupt() {
            val text = playing?.text ?: return
            assertTrue("$text was cut off", stalled || !text.startsWith("result"))
            val id = playingId
            playing = null
            at(now + random.nextLong(20)) { speech.failed(id) }
        }

        private val speech: LabelSpeech = LabelSpeech(object : LabelSpeech.Speaker {
            override fun detect(text: String, done: (Guess?) -> Unit) {
                if (random.nextInt(4) > 0) at(now + random.nextLong(1_500)) { done(null) }
            }
            override fun speak(words: Words, id: String, online: Boolean): Boolean {
                interrupt()
                val fate = random.nextInt(10)
                if (fate == 0) {
                    if (!online) ended.add(words.text)
                    return false
                }
                playing = words
                playingId = id
                stalled = fate <= 3
                val length = random.nextLong(100, 6_000)
                if (fate != 1) at(now + 50) { speech.started(id) }
                if (fate == 3) at(now + length) { if (playingId == id && playing != null) { playing = null; speech.failed(id) } }
                if (fate > 3) at(now + length) {
                    if (playingId == id && playing != null) {
                        playing = null
                        readAt[words.text] = now
                        ended.add(words.text)
                        speech.finished(id)
                    }
                }
                if (stalled && !online) ended.add(words.text)
                return true
            }
            override fun stop() = interrupt()
            override fun shutdown() {}
        }, { ms, run -> at(now + ms, run) }, object : LabelSpeech.Microphone {
            override fun hold(ready: () -> Unit) { held = true; ready() }
            override fun release() { held = false }
        }, "en") {}

        val actions: SpokenActions = SpokenActions({ now }, { time, run -> cancellable.add(at(time, run)) },
            { timers.removeAll { it.second in cancellable } },
            { line, told -> speech.say(line, told) }, { speech.speaking }, Line("refused", "refused"))

        init { speech.idle = { actions.idle() } }

        private fun result(text: String) {
            asked.add(text)
            actions.result { speech.say(Line(text, text)) }
        }

        fun event(n: Int) {
            when (random.nextInt(6)) {
                0, 1 -> {
                    val text = "calling $n"
                    val from = now
                    actions.add(text, Line(text, text)) {
                        val read = readAt[text]
                        assertNotNull("$text was never read", read)
                        assertTrue("$text left no time to cancel", now >= read!! + SpokenActions.CANCEL_MS)
                        assertTrue("$text ran after a cancel", cancelledAt < from)
                        ran.add(text)
                        if (random.nextBoolean()) at(now + random.nextLong(3_000)) { result("result $n") }
                    }
                }
                2 -> actions.reply("answer") { speech.reply("answer $n") }
                3 -> if (!actions.pending) speech.status("status $n")
                4 -> result("result $n")
                else -> if (actions.cancel()) {
                    cancelledAt = now
                    now++
                    actions.urgent { speech.say(Phrases.cancelled) }
                }
            }
        }

        fun advance(until: Long) {
            while (true) {
                val next = timers.filter { it.first <= until }.minWithOrNull(compareBy({ it.first }, { it.second })) ?: break
                timers.remove(next)
                now = maxOf(now, next.first)
                next.third()
            }
            now = maxOf(now, until)
        }
    }

    @Test fun noActionRunsUnreadAndNothingIsLostOrStuck() {
        var ran = 0
        for (seed in 0 until 5_000) try {
            val session = Session(seed)
            repeat(12) {
                session.event(it)
                session.advance(session.now + session.random.nextLong(5_000))
            }
            session.advance(session.now + 1_000_000)
            assertFalse("The microphone stayed closed", session.held)
            assertFalse("An action never ended", session.actions.pending)
            assertEquals("Results were lost", emptySet<String>(), session.asked - session.ended)
            assertEquals("An action ran twice", session.ran.distinct(), session.ran)
            ran += session.ran.size
        } catch (e: AssertionError) {
            throw AssertionError("Seed $seed: ${e.message}", e)
        }
        assertTrue("Only $ran actions ran", ran > 5_000)
    }
}
