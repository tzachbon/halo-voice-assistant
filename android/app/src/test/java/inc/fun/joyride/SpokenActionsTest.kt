package inc.`fun`.joyride.skydive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SpokenActionsTest {
    private var now = 1_000L
    private var queue = listOf<Pair<Long, () -> Unit>>()
    private val log = mutableListOf<String>()
    private var told: (Boolean) -> Unit = {}
    private var speaking = false
    private val actions = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
        { line, done -> log.add("say ${line.english}"); told = done }, { speaking }, Line("refused", "refused"))
    private fun line(text: String) = Line(text, text)

    private fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = queue.filter { it.first <= end }.minByOrNull { it.first } ?: break
            queue = queue - next
            now = maxOf(now, next.first)
            next.second()
        }
        now = end
    }

    private fun read(ok: Boolean = true) = told.also { told = {} }(ok)

    @Test fun anActionWaitsUntilItWasReadAloudAndLeavesTimeToCancel() {
        actions.add("a", line("one")) { log.add("did one") }
        advance(60_000)
        assertEquals(listOf("say one"), log)
        assertTrue(actions.pending)
        read()
        advance(SpokenActions.CANCEL_MS - 1)
        assertEquals(listOf("say one"), log)
        advance(1)
        assertEquals("did one", log.last())
        assertFalse(actions.pending)
    }

    @Test fun theFirstAnnouncementAllowsForAudioExactlyOnce() {
        val live = LiveTurns({ false }, { actions.pending }, { false }, { _, _ -> }, {},
            { ms, run -> queue = queue + (now + ms to run) }, {}, { null }, {}, announcementText = actions::announcementText) {}
        val text = "Texting Dana"
        for (end in listOf("turn.done", "deadline", "tail")) {
            actions.add(end, line(text), agreed = true) { log.add(end) }
            live.read(text, told = told)
            if (end == "deadline") advance(8_000L + text.length * 100L - 100)
            live.event(JSONObject("""{"type":"output_transcript.added","item":{"text":"$text"}}"""))
            if (end == "turn.done") live.event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant"}}"""))
            advance(LiveTurns.TAIL_MS + SpokenActions.CANCEL_MS - 1)
            assertTrue(end, actions.pending)
            advance(1)
            assertEquals(end, log.last())
        }
    }

    /** The service reports a voice up to 2.4 seconds late. Until then only the microphone knows. */
    @Test fun nothingRunsBeforeAVoiceCouldBeReported() {
        val voice = Unreported { now }
        val texts = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
            { _, done -> told = done }, { false }, Line("refused", "refused"), voice::left)
        texts.add("a", line("one"), agreed = true) { log.add("did one") }
        read()
        advance(SpokenActions.CANCEL_MS - 100)
        voice.sounds()
        advance(2_400)
        voice.reported()
        texts.talking(true)
        assertTrue(log.isEmpty())
        assertTrue(texts.cancel())
        texts.talking(false)
        advance(60_000)
        assertTrue(log.isEmpty())
        // A noise is never reported.
        texts.add("b", line("two"), agreed = true) { log.add("did two") }
        read()
        advance(SpokenActions.CANCEL_MS - 100)
        voice.sounds()
        advance(Unreported.REPORT_MS - 1)
        assertTrue(log.isEmpty())
        advance(1)
        assertEquals(listOf("did two"), log)
    }

    /** "Yes" over Halo's own voice has no beginning. Its report comes while the user already says "no, wait", and must not end the wait for that. */
    @Test fun aReportEndsNoWait() {
        val voice = Unreported { now }
        assertEquals(0, voice.left(now))
        voice.sounds()
        advance(700)
        voice.reported()
        assertEquals(Unreported.REPORT_MS - 700, voice.left(now))
        advance(Unreported.REPORT_MS - 700)
        assertEquals(0, voice.left(now))
    }

    /** "Yes" and right after it "no". The last sound counts, and never less than a voice that began after it. */
    @Test fun aSentenceHoldsFromItsLastSound() {
        val voice = Unreported { now }
        val due = now - 1_000
        // One long sound, without a beginning in it.
        repeat(5) { voice.sounds(); advance(500) }
        assertEquals(500, voice.left(due))
        voice.ended()
        assertEquals(Unreported.REPORT_MS - 500, voice.left(due))
        advance(700)
        voice.sounds()
        voice.ended()
        assertEquals(Unreported.REPORT_MS, voice.left(due))
    }

    /** A tap, and right after Halo's own voice a "no". Without any sound nothing waits, and music doesn't hold it up for long. */
    @Test fun aSoundAroundThatTimeHoldsItUp() {
        val quiet = Unreported { now }
        assertEquals(0, quiet.left(now))
        val voice = Unreported { now }
        repeat(10) { voice.sounds(); advance(500) }
        val due = now
        advance(50)
        voice.sounds()
        advance(1)
        assertEquals(Unreported.REPORT_MS - 1, voice.left(due))
        while (now < due + Unreported.PAUSE_MS + Unreported.REPORT_MS) { voice.sounds(); assertTrue(voice.left(due) > 0); advance(100) }
        assertEquals(0, voice.left(due))
    }

    /** The voice said "Texting Dana", and a second later it goes on. The time to cancel begins after its last word, and it still goes out once. */
    @Test fun moreWordsGiveTheWholeTimeToCancelAgain() {
        actions.add("a", line("one"), agreed = true) { log.add("did one") }
        val more = told
        more(true)
        advance(1_200)
        more(false)
        advance(SpokenActions.CANCEL_MS - 1)
        assertEquals(listOf("say one"), log)
        // Also when it was due while the user talked.
        actions.talking(true)
        advance(1)
        more(false)
        actions.talking(false)
        assertEquals(listOf("say one"), log)
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("say one"), log)
        advance(LiveTurns.TAIL_MS - 1)
        assertEquals(listOf("say one"), log)
        advance(1)
        assertEquals(listOf("say one", "did one"), log)
        more(false)
        advance(60_000)
        assertEquals(listOf("say one", "did one"), log)
    }

    /** What was due long ago can't wait for a new voice any more, unless the user was heard in between. */
    @Test fun aReportGivesTheNextVoiceItsWholeTime() {
        val voice = Unreported { now }
        val due = now
        advance(Unreported.LONGEST_MS)
        assertFalse(voice.lost(due))
        voice.sounds()
        assertTrue(voice.lost(due))
        assertTrue("It never goes out just because the time is over", voice.left(due) > 0)
        voice.reported()
        assertFalse(voice.lost(due))
        assertEquals(Unreported.REPORT_MS, voice.left(due))
    }

    private fun texts(voice: Unreported) = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
        { line, done -> log.add("say ${line.english}"); told = done }, { false }, Line("refused", "refused"), voice::left, voice::lost)
    private val noisy = "say " + Phrases.tooNoisy.english

    /** One noise after another, and any of them could be a "no" that nobody reported. After ten seconds the text is off, and the user hears it. Noises before it was due use up none of that. */
    @Test fun noiseAfterNoiseCancelsATextAfterTenSeconds() {
        val voice = Unreported { now }
        val texts = texts(voice)
        repeat(20) { voice.sounds(); advance(1_000) }
        texts.add("a", line("one"), agreed = true) { log.add("did one") }
        read()
        val due = now + SpokenActions.CANCEL_MS
        while (now < due + Unreported.LONGEST_MS - 1_000) { voice.sounds(); advance(700) }
        assertEquals(listOf("say one"), log)
        repeat(3) { voice.sounds(); advance(700) }
        assertEquals(listOf("say one", noisy), log)
        read()
        advance(60_000)
        assertEquals(listOf("say one", noisy), log)
        assertFalse(texts.pending)
        // After those noises, a "no" still has its own time.
        texts.add("b", line("two"), agreed = true) { log.add("did two") }
        read()
        advance(SpokenActions.CANCEL_MS - 100)
        voice.sounds()
        advance(2_400)
        voice.reported()
        texts.talking(true)
        assertTrue(texts.cancel())
        texts.talking(false)
        advance(60_000)
        assertEquals(listOf("say one", noisy, "say two"), log)
    }

    /** The service reports it 2.4 seconds later, and by then the ten seconds are over. */
    @Test fun aNoRightBeforeTheEndOfTheTenSecondsStillCounts() {
        for (watch in listOf(false, true)) {
            log.clear()
            val voice = Unreported { now }
            val texts = texts(voice)
            fun sound(on: Boolean) { if (watch) voice.voice(on) else if (on) voice.sounds() }
            texts.add("a", line("one"), agreed = true) { log.add("did one") }
            read()
            val due = now + SpokenActions.CANCEL_MS
            advance(SpokenActions.CANCEL_MS - 100)
            while (now < due + Unreported.LONGEST_MS - 2_600) { sound(true); advance(100); sound(false); advance(700) }
            advance(due + Unreported.LONGEST_MS - 100 - now)
            assertEquals("watch $watch", listOf("say one"), log)
            sound(true)
            advance(100)
            assertEquals("watch $watch", listOf("say one", noisy), log)
            advance(60_000)
            assertFalse("watch $watch", "did one" in log)
        }
    }

    /** Music without a pause has no new beginning, so it can't be a "no" that just began. */
    @Test fun oneLongSoundOnlyDelaysAText() {
        val voice = Unreported { now }
        val texts = texts(voice)
        voice.voice(true)
        advance(5_000)
        texts.add("a", line("one"), agreed = true) { log.add("did one") }
        read()
        advance(SpokenActions.CANCEL_MS + Unreported.LONGEST_MS)
        assertEquals(listOf("say one", "did one"), log)
    }

    /** The words can come after the time is over, and could be a no. */
    @Test fun nothingRunsWhileTheUserTalks() {
        actions.add("a", line("one")) { log.add("did one") }
        read()
        advance(SpokenActions.CANCEL_MS - 100)
        actions.talking(true)
        advance(5_000)
        assertEquals(listOf("say one"), log)
        actions.talking(false)
        assertEquals("did one", log.last())
        actions.add("b", line("two")) { log.add("did two") }
        read()
        actions.talking(true)
        advance(5_000)
        actions.cancel()
        actions.talking(false)
        advance(60_000)
        assertFalse("did two" in log)
    }

    /** The user said yes to a text. The voice can add words to "Texting Dana", and that changes nothing about it. */
    @Test fun whatTheUserAgreedToRunsAlsoWhenItWasNotReadAsWritten() {
        actions.add("a", line("one"), agreed = true) { log.add("did one") }
        read(false)
        advance(SpokenActions.CANCEL_MS - 1)
        assertEquals(listOf("say one"), log)
        advance(1)
        assertEquals(listOf("say one", "did one"), log)
        actions.add("b", line("two"), agreed = true) { log.add("did two") }
        read(false)
        assertTrue(actions.cancel())
        advance(60_000)
        assertFalse("did two" in log)
    }

    @Test fun anActionThatCouldNotBeReadNeverRuns() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        read(false)
        // The next announcement waits until the user heard about the first.
        assertEquals(listOf("say one", "say refused"), log)
        assertTrue(actions.pending)
        read()
        read()
        advance(60_000)
        assertEquals(listOf("say one", "say refused", "say two", "did two"), log)
        // It never ran, so the user can ask again.
        actions.add("a", line("one")) { log.add("did one") }
        assertEquals("say one", log.last())
    }

    @Test fun theSecondActionNeverTalksOverTheFirst() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        read()
        advance(30_000)
        read()
        advance(30_000)
        assertEquals(listOf("say one", "did one", "say two", "did two"), log)
    }

    @Test fun cancelDropsEverythingThatHasNotRun() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.add("b", line("two")) { log.add("did two") }
        val late = told
        read()
        advance(100)
        assertTrue(actions.cancel())
        late(true)
        advance(30_000)
        assertEquals(listOf("say one"), log)
        assertFalse(actions.cancel())
        // The user can ask for the same thing again right away.
        actions.add("a", line("one")) { log.add("did one") }
        read()
        advance(30_000)
        assertEquals("did one", log.last())
    }

    @Test fun aGoodbyeWaitsForTheTextAndItsResult() {
        lateinit var known: () -> Unit
        val before = actions.sending()
        actions.add("a", line("one")) { log.add("did one"); known = actions.sending() }
        read()
        actions.afterwards { log.add("bye") }
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("say one", "did one"), log)
        actions.result { log.add("sent"); speaking = true }
        // An earlier text says nothing about this one.
        before()
        before()
        speaking = false
        actions.idle()
        assertEquals("sent", log.last())
        known()
        assertEquals("bye", log.last())
        actions.idle()
        assertEquals(1, log.count { it == "bye" })
    }

    @Test fun aGoodbyeIsForgottenWhenTheUserGoesOnAndFollowsACancel() {
        actions.add("a", line("one")) { log.add("did one") }
        actions.afterwards { log.add("bye") }
        actions.stay()
        read()
        advance(30_000)
        assertEquals(listOf("say one", "did one"), log)
        actions.add("b", line("two")) { log.add("did two") }
        actions.afterwards { log.add("bye") }
        assertTrue(actions.cancel())
        actions.urgent { log.add("cancelled"); speaking = true }
        assertEquals("cancelled", log.last())
        speaking = false
        actions.idle()
        assertEquals(listOf("cancelled", "bye"), log.takeLast(2))
        actions.afterwards { log.add("at once") }
        assertEquals("at once", log.last())
        // "Stop" does not wait for the result of a message that already left.
        actions.sending()
        actions.afterwards { log.add("later") }
        assertEquals("at once", log.last())
        actions.afterwards(sent = false) { log.add("now") }
        assertEquals("now", log.last())
    }

    @Test fun answersAndResultsWaitForTheAnnouncementAndForEachOther() {
        actions.add("a", line("one")) { log.add("did one") }
        read()
        actions.reply("text") { log.add("old answer") }
        actions.reply("text") { log.add("answer"); speaking = true }
        actions.result { log.add("result") }
        // A pen stroke or a clear is not an answer.
        actions.reply(" ") { log.add("blank") }
        assertEquals(listOf("say one"), log)
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("say one", "did one", "answer"), log)
        speaking = false
        actions.idle()
        assertEquals("result", log.last())
        actions.reply("text") { log.add("next") }
        assertEquals("next", log.last())
    }

    @Test fun anAnswerWaitsForAResultButReplacesAnOlderAnswer() {
        actions.result { log.add("not sent"); speaking = true }
        actions.reply("text") { log.add("answer") }
        assertEquals(listOf("not sent"), log)
        speaking = false
        actions.idle()
        assertEquals("answer", log.last())
        speaking = true
        actions.reply("text") { log.add("newer") }
        assertEquals("newer", log.last())
    }

    @Test fun anAnnouncementWaitsForAResultAndCanBeCancelledMeanwhile() {
        actions.result { log.add("not sent"); speaking = true }
        actions.add("a", line("one")) { log.add("did one") }
        assertEquals(listOf("not sent"), log)
        assertTrue(actions.cancel())
        actions.urgent { log.add("cancelled") }
        assertEquals(listOf("not sent"), log)
        actions.add("b", line("two")) { log.add("did two") }
        speaking = false
        actions.idle()
        assertEquals("say two", log.last())
        read()
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("not sent", "say two", "did two", "cancelled"), log)
    }

    @Test fun aProgressNoteAfterAResultDoesNotDelayAnAnswer() {
        actions.result { log.add("opening"); speaking = true }
        speaking = false
        actions.idle()
        speaking = true
        actions.reply("text") { log.add("answer") }
        assertEquals(listOf("opening", "answer"), log)
    }

    @Test fun aRefusalCanBeCancelledAndCannotLoop() {
        actions.add("a", line("one")) { log.add("did one") }
        read(false)
        assertTrue(actions.cancel())
        read()
        actions.add("b", line("two")) { log.add("did two") }
        read(false)
        read(false)
        assertFalse(actions.pending)
        assertEquals(listOf("say one", "say refused", "say two", "say refused"), log)
    }

    @Test fun aRepeatedRequestRunsOnceEvenWithAnotherInBetween() {
        for (key in listOf("a", "a", "b", "a")) actions.add(key, line(key)) { log.add("did $key") }
        repeat(2) { read(); advance(SpokenActions.CANCEL_MS) }
        actions.add("a", line("a")) { log.add("did a") }
        assertEquals(listOf("say a", "did a", "say b", "did b"), log)
        advance(30_000)
        actions.add("a", line("a")) { log.add("did a") }
        assertEquals("say a", log.last())
    }

    /** The last check for a user whose words can still be on their way. */
    private var checks = listOf<Pair<() -> Boolean, (Boolean) -> Unit>>()
    private val careful = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
        { line, done -> log.add("say ${line.english}"); told = done }, { speaking }, Line("refused", "refused")) { _, wanted, done -> checks = checks + (wanted to done) }
    private fun announced() {
        careful.add("a", line("one")) { log.add("did one") }
        read()
        advance(SpokenActions.CANCEL_MS)
    }

    @Test fun theLastCheckComesAfterTheTimeToCancel() {
        announced()
        advance(60_000)
        assertEquals(listOf("say one"), log)
        val (wanted, done) = checks.single()
        assertTrue(wanted())
        done(true)
        assertEquals(listOf("say one", "did one"), log)
    }

    @Test fun aNoDuringTheLastCheckCancels() {
        announced()
        val (wanted, done) = checks.single()
        assertTrue(careful.pending)
        assertTrue(careful.cancel())
        assertFalse(wanted())
        done(true)
        advance(60_000)
        assertEquals(listOf("say one"), log)
    }

    @Test fun withoutTheLastCheckNothingRunsAndTheUserHearsIt() {
        announced()
        checks.single().second(false)
        assertEquals(listOf("say one", "say " + Phrases.watchSilent.english), log)
        read()
        advance(60_000)
        assertFalse(careful.pending)
        assertFalse("did one" in log)
    }

    /** What was checked can wait again while the user talks, and then it isn't checked by an old answer. */
    @Test fun talkingDuringTheLastCheckIsHeardOut() {
        announced()
        careful.talking(true)
        checks.single().second(true)
        assertEquals(listOf("say one"), log)
        careful.talking(false)
        // Those words came after that answer, so the watch is asked once more.
        assertEquals(listOf("say one"), log)
        assertEquals(2, checks.size)
        checks.last().second(true)
        assertEquals("did one", log.last())
    }

    /** The watch was asked, and then Halo's voice went on. The answer from before says nothing about the new time to cancel. */
    @Test fun moreWordsMakeTheLastCheckStartAgain() {
        careful.add("a", line("one")) { log.add("did one") }
        val more = told
        read()
        advance(SpokenActions.CANCEL_MS)
        val old = checks.single()
        more(true)
        assertFalse(old.first())
        old.second(true)
        assertEquals(listOf("say one"), log)
        // Those words still have to be heard, and then the user has the whole time again.
        advance(LiveTurns.TAIL_MS + SpokenActions.CANCEL_MS - 1)
        assertEquals(1, checks.size)
        advance(1)
        assertEquals(2, checks.size)
        checks.last().second(true)
        assertEquals(listOf("say one", "did one"), log)
    }

    /** A watch says only when a voice begins and when it has been over for a while. */
    @Test fun aVoiceOnTheWatchCountsLikeOneOnThePhone() {
        val voice = Unreported { now }
        assertEquals(0, voice.left(now))
        voice.voice(true)
        assertEquals(Unreported.REPORT_MS, voice.left(now))
        advance(2_000)
        // The user says "yes" and right after it "no", in one sound.
        voice.reported()
        voice.ended()
        assertEquals(Unreported.REPORT_MS, voice.left(now))
        advance(600)
        voice.voice(false)
        assertEquals(Unreported.REPORT_MS - 600, voice.left(now))
        advance(Unreported.REPORT_MS)
        assertEquals(0, voice.left(now))
        // It is Halo's own voice at first, and a "no" follows without a pause, after the text was due.
        voice.voice(true)
        advance(5_000)
        val due = now
        advance(2_400)
        assertTrue(voice.left(due) > 0)
        advance(Unreported.PAUSE_MS + Unreported.REPORT_MS)
        assertEquals(0, voice.left(due))
    }
}
