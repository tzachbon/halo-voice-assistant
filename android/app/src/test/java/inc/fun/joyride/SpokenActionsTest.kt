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

    /** The phone was locked. Not even what has to be heard comes later, because a name can be in it. */
    @Test fun nothingFromBeforeALockRunsOrIsSaid() {
        actions.add("a", line("one")) { log.add("did one") }
        read()
        val sentence = actions.talking()
        advance(SpokenActions.CANCEL_MS)
        actions.result(keep = true) { log.add("sent") }
        actions.reply("An answer.") { log.add(it) }
        actions.clear()
        assertFalse(actions.pending || actions.unsettled)
        sentence()
        actions.idle()
        advance(60_000)
        assertEquals(listOf("say one"), log)
        // What comes after it is said.
        actions.reply("Another.") { log.add(it) }
        assertEquals("Another.", log.last())
    }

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
        val live = LiveTurns({ Turn(it, 0, false, null, null) }, { null }, { actions.pending }, { false }, {}, {}, {}, { false }, Said(), {}, {},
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
            { _, done -> told = done }, { false }, Line("refused", "refused"), unknown = voice::left)
        texts.add("a", line("one"), agreed = true) { log.add("did one") }
        read()
        advance(SpokenActions.CANCEL_MS - 100)
        voice.sounds()
        advance(2_400)
        voice.reported()
        val sentence = texts.talking()
        assertTrue(log.isEmpty())
        assertTrue(texts.cancel())
        sentence()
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
        val sentence = actions.talking()
        advance(1)
        more(false)
        sentence()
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

    /** The same with the voice's own events, after a piece of a long answer: "Texting Dana", then more words, then the end of what it says. */
    @Test fun theTimeToCancelBeginsAfterTheLastWordOfTheVoice() {
        for (talks in listOf(false, true)) {
            queue = emptyList()
            log.clear()
            val live = Live()
            live.answer("$one $two $three")
            val piece = live.says(live.lines.single())
            live.actions.add("a", line("Texting Dana"), agreed = true) { log.add("did one") }
            live.actions.add("a", line("Texting Dana"), agreed = true) { log.add("did one") }
            // One line at a time.
            assertEquals(1, live.lines.size)
            live.done(piece, live.lines.single())
            assertEquals("Texting Dana", live.lines.last())
            val id = live.says("Texting Dana")
            // It counts as read a second after its last word, and then the time begins.
            advance(2_500)
            live.more("that you are")
            advance(1_500)
            live.more("late.")
            advance(500)
            // Also when the user says something meanwhile.
            val sentence = if (talks) live.actions.talking() else ({})
            live.done(id, "Texting Dana that you are late.")
            // These words can still be playing.
            advance(LiveTurns.TAIL_MS + SpokenActions.CANCEL_MS - 1)
            assertTrue("$talks", log.isEmpty())
            advance(1)
            assertEquals("$talks", !talks, log.isNotEmpty())
            sentence()
            assertEquals("$talks", listOf("did one"), log)
            advance(60_000)
            assertEquals("$talks", listOf("did one"), log)
            assertFalse(live.actions.pending)
        }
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
        { line, done -> log.add("say ${line.english}"); told = done }, { false }, Line("refused", "refused"), unknown = voice::left, lost = voice::lost)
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
        val sentence = texts.talking()
        assertTrue(texts.cancel())
        sentence()
        advance(60_000)
        assertEquals(listOf("say one", noisy, "say two"), log)
    }

    /**
     * A sentence that is still being sorted, and a voice that nobody reported yet. Each can hold a text back. It goes out once, as soon as both
     * are over, in whatever order they begin and end.
     */
    @Test fun aSentenceAndAVoiceHoldATextBackTogether() {
        for (begins in listOf(0L, 1_000L, 2_400L)) for (sorted in listOf(1_500L, 2_500L, 4_000L, 7_400L)) for (voices in listOf(500L, 2_400L, 3_000L, 5_000L)) {
            if (begins >= sorted) continue
            val case = "a sentence from $begins to $sorted, a voice at $voices"
            queue = emptyList()
            log.clear()
            val voice = Unreported { now }
            val texts = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, { queue = emptyList() },
                { _, done -> told = done }, { false }, Line("refused", "refused"), unknown = voice::left)
            texts.add("a", line("one"), agreed = true) { log.add("did one") }
            read()
            val start = now
            lateinit var sentence: () -> Unit
            val events = listOf(begins to { sentence = texts.talking() }, sorted to { sentence() }, voices to { voice.sounds() })
            for ((at, run) in events.sortedBy { it.first }) { advance(start + at - now); run() }
            // A voice that begins after the text is out holds nothing.
            val free = maxOf(SpokenActions.CANCEL_MS, sorted)
            val out = if (voices < free) maxOf(free, voices + Unreported.REPORT_MS) else free
            if (now < start + out) {
                advance(start + out - 1 - now)
                assertTrue(case, log.isEmpty())
            }
            advance(60_000)
            assertEquals(case, listOf("did one"), log)
            assertFalse(case, texts.pending)
        }
    }

    /** Noises all the time, and one sentence after the other to sort. Neither wait begins the other one anew, so the text is off after ten seconds, like after noises alone. */
    @Test fun twoWaitsNeverHoldATextForever() {
        val voice = Unreported { now }
        val texts = texts(voice)
        texts.add("a", line("one"), agreed = true) { log.add("did one") }
        read()
        val due = now + SpokenActions.CANCEL_MS
        repeat(4) {
            val sentence = texts.talking()
            repeat(3) { voice.sounds(); advance(700) }
            sentence()
        }
        assertEquals(listOf("say one"), log)
        while (now < due + Unreported.LONGEST_MS) { voice.sounds(); advance(700) }
        assertEquals(listOf("say one", noisy), log)
        read()
        assertFalse(texts.pending)
        // A no ends both waits.
        texts.add("b", line("two"), agreed = true) { log.add("did two") }
        read()
        val sentence = texts.talking()
        advance(SpokenActions.CANCEL_MS)
        voice.sounds()
        assertTrue(texts.cancel())
        sentence()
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
        val first = actions.talking()
        advance(5_000)
        assertEquals(listOf("say one"), log)
        first()
        assertEquals("did one", log.last())
        actions.add("b", line("two")) { log.add("did two") }
        read()
        val second = actions.talking()
        advance(5_000)
        actions.cancel()
        second()
        advance(60_000)
        assertFalse("did two" in log)
    }

    /** The end of sorting "okay" releases nothing while "no, wait" is being said. */
    @Test fun everySentenceHoldsBackACallAndLeavesOnce() {
        actions.add("a", line("one")) { log.add("did one") }
        read()
        val okay = actions.talking()
        val wait = actions.talking()
        advance(10_000)
        okay()
        // It can be given up and sorted, but it counts once.
        okay()
        okay()
        assertTrue(actions.unsettled)
        assertEquals(listOf("say one"), log)
        wait()
        assertFalse(actions.unsettled)
        assertEquals(listOf("say one", "did one"), log)
        // Nothing is left over for the next one.
        actions.add("b", line("two")) { log.add("did two") }
        read()
        val next = actions.talking()
        okay()
        wait()
        advance(10_000)
        assertFalse("did two" in log)
        next()
        assertEquals("did two", log.last())
    }

    /** What is announced while a sentence is still being sorted waits for it too. */
    @Test fun anActionThatIsAnnouncedMeanwhileWaitsAsWell() {
        val sorting = actions.talking()
        actions.add("a", line("one")) { log.add("did one") }
        read()
        advance(10_000)
        assertEquals(listOf("say one"), log)
        sorting()
        assertEquals("did one", log.last())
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

    /** "Bye", and right after it something else. Halo must not end before it knows what that was. */
    @Test fun aGoodbyeWaitsForWhatIsSaidAfterIt() {
        val more = actions.talking()
        actions.afterwards { log.add("bye") }
        assertTrue(log.isEmpty())
        // It was only "take care".
        more()
        assertEquals(listOf("bye"), log)
        val request = actions.talking()
        actions.afterwards { log.add("again") }
        actions.stay()
        request()
        assertEquals(listOf("bye"), log)
    }

    @Test fun afterAStopNothingThatWaitedIsSaid() {
        actions.result { log.add("opening"); speaking = true }
        actions.reply("text") { log.add("answer") }
        actions.result { log.add("result") }
        actions.hush()
        actions.urgent { log.add("cancelled") }
        speaking = false
        actions.idle()
        assertEquals(listOf("opening", "cancelled"), log)
    }

    /** The text went out before the stop, so "Cancelled" alone would be wrong. */
    @Test fun whatHasHappenedIsSaidAlsoAfterAStop() {
        actions.result { log.add("opening"); speaking = true }
        actions.result(keep = true) { log.add("sent") }
        actions.result { log.add("other") }
        actions.hush()
        speaking = false
        actions.idle()
        assertEquals(listOf("opening", "sent"), log)
    }

    @Test fun answersAndResultsWaitForTheAnnouncementAndForEachOther() {
        actions.add("a", line("one")) { log.add("did one") }
        read()
        actions.reply("text") { log.add("old answer"); speaking = true }
        actions.reply("text") { log.add("answer"); speaking = true }
        actions.result { log.add("result") }
        // A pen stroke or a clear is not an answer.
        actions.reply(" ") { log.add("blank") }
        assertEquals(listOf("say one"), log)
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("say one", "did one", "old answer"), log)
        speaking = false
        actions.idle()
        // Neither answer is lost.
        assertEquals("answer", log.last())
        speaking = false
        actions.idle()
        assertEquals("result", log.last())
        actions.reply("text") { log.add("next") }
        assertEquals("next", log.last())
    }

    @Test fun answersWaitForAResultAndForEachOther() {
        actions.result { log.add("not sent"); speaking = true }
        actions.reply("text") { log.add("answer") }
        assertEquals(listOf("not sent"), log)
        speaking = false
        actions.idle()
        assertEquals("answer", log.last())
        speaking = true
        actions.reply("text") { log.add("newer") }
        assertEquals("answer", log.last())
        speaking = false
        actions.idle()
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
        speaking = false
        actions.idle()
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

    /** ChatGPT's voice with its events, in the order in which a recording has them. */
    private inner class Live {
        val said = Said()
        val sent = mutableListOf<String>()
        val sorted = mutableListOf<String>()
        val worked = mutableListOf<String>()
        var card: Any? = null
        private var count = 0
        lateinit var turns: LiveTurns
        lateinit var actions: SpokenActions
        private fun at(ms: Long, run: () -> Unit) { queue = queue + (now + ms to run) }
        private val timers = mutableListOf<() -> Unit>()
        private var talks: (() -> Unit)? = null

        init {
            actions = SpokenActions({ now }, { time, run -> val mine = Any().also { due.add(it) }; queue = queue + (time to { if (due.remove(mine)) run() }) }, { due.clear() },
                { line, told -> turns.read(line.english, told = told) }, { turns.talking }, Line("refused", "refused"), { false }, { card != null })
            turns = LiveTurns({ id -> Turn(id, 0, false, card, null, null, actions.talking()) }, { card }, { actions.pending }, { it == "stop" },
                { worked.add(it.said); if (it.said == "stop") stop() else if (it.said.isEmpty()) actions.cancel(); it.turn.leave() }, { sorted.add(it.said); it.turn.leave() }, {}, { false }, said, {},
                { event -> if (event.getString("type") == "session.context.append") sent.add(event.getJSONArray("content").getJSONObject(0).getString("text")) }, ::at,
                { on -> if (on) { if (talks == null) talks = actions.talking() } else talks.also { talks = null }?.invoke() }, { null }, {}, { actions.goOn(it) }, { actions.heard(it) }) { actions.idle() }
        }
        private val due = mutableSetOf<Any>()

        fun stop() { actions.hush(); actions.cancel(); actions.urgent { turns.read("Cancelled.") } }
        fun answer(text: String, vararg sources: Said.Source) {
            val pieces = SpokenActions.pieces(text)
            var first = true
            actions.reply(text, pieces) { if (first) said.cite(pieces, sources.toList()); first = false; turns.read(it) }
        }
        fun line(text: String, own: Boolean = false) = actions.result(own = own) { turns.read(text) }

        /** The lines that went out, without the order around them. */
        val lines get() = sent.map { it.substringAfter("add nothing: \"").removeSuffix("\"") }
        val spoken get() = said.since(0, 100_000).map { it.toString() }

        private fun event(type: String, id: String, role: String, text: String) =
            turns.event(JSONObject().put("type", type).put("turn", JSONObject().put("id", id).put("role", role).put("transcript", text)))
        private fun words(who: String, text: String) = turns.event(JSONObject().put("type", who + "_transcript.added").put("item", JSONObject().put("text", text)))

        /** The voice begins to say [text]. Its first words come before its turn. */
        fun says(text: String): String { val id = "h${++count}"; words("output", " $text"); event("turn.created", id, "assistant", " $text"); return id }
        fun more(text: String) = words("output", " $text")
        fun done(id: String, text: String) = event("turn.done", id, "assistant", text)
        fun reads(text: String) = done(says(text), text)

        fun word(text: String) = words("input", " $text")
        fun begins(text: String): String { val id = "y${++count}"; event("turn.created", id, "user", " $text"); return id }
        fun ends(id: String, text: String) = event("turn.done", id, "user", text)
        fun user(text: String) { val first = text.substringBefore(' '); word(first); ends(begins(first), text) }

        /** The user begins to talk while the voice is reading, as it was recorded: first word, the voice's end, the user's turn. */
        fun interrupts(reading: String, soFar: String, text: String) {
            word(text.substringBefore(' '))
            done(reading, "$soFar\u2014")
            ends(begins(text.substringBefore(' ')), text)
        }
    }

    private val one = "The first lamp was small and green."
    private val two = "The second lamp stood by the river. " + "It was lit on every evening of the long winter by the same old man. ".repeat(5).trim()
    private val three = "The third lamp is still there. Do you want to hear more about it?"

    @Test fun aLongAnswerIsSplitIntoWholeSentences() {
        val text = "$one $two $three"
        val pieces = SpokenActions.pieces(text)
        assertTrue("$pieces", pieces.size > 1 && pieces.all { it.toByteArray().size <= 400 && it.last() in ".?" })
        assertEquals(text, pieces.joinToString(" "))
        // It stays whole, and nothing is added to it.
        val long = "This one goes " + "on and ".repeat(80) + "ends."
        assertEquals(listOf(one, long, three), SpokenActions.pieces("$one $long $three"))
        val hebrew = List(20) { "זה המשפט הבא של התשובה הארוכה." }.joinToString(" ")
        val parts = SpokenActions.pieces(hebrew)
        assertTrue("$parts", parts.size > 1 && parts.all { it.toByteArray().size <= 400 && it.endsWith(".") })
        assertEquals(hebrew, parts.joinToString(" "))
        assertEquals(1, SpokenActions.pieces("Be there at 3 p.m. on Friday.").size)
        assertEquals(listOf("Short."), SpokenActions.pieces(" Short. "))
    }

    @Test fun theNextPieceGoesOutWhenTheLastOneIsOver() {
        val live = Live()
        val pieces = SpokenActions.pieces("$one $two $three")
        live.answer("$one $two $three")
        for (i in pieces.indices) {
            assertEquals(pieces.take(i + 1), live.lines)
            val id = live.says(pieces[i].take(20))
            advance(4_000)
            live.more(pieces[i].drop(20))
            assertEquals(i + 1, live.lines.size)
            live.done(id, pieces[i])
        }
        assertEquals(pieces, live.lines)
        // Each one is an order, also inside of an answer.
        assertTrue(live.sent.all { it.startsWith("Read this to the user now, word for word") })
        assertFalse(live.turns.talking)
    }

    /** The voice's end arrives before the user's turn begins, so waiting for that would be too late. */
    @Test fun noPieceGoesOutAfterTheUsersFirstWord() {
        val live = Live()
        live.answer("$one $two $three")
        val id = live.says("The first lamp was")
        live.word("Okay")
        live.done(id, "The first lamp was\u2014")
        assertEquals(1, live.lines.size)
        val mine = live.begins("Okay")
        advance(3_000)
        assertEquals(1, live.lines.size)
        live.ends(mine, "Okay, enough. Tell me a joke.")
        assertEquals(listOf("Okay, enough. Tell me a joke."), live.sorted)
        advance(60_000)
        assertEquals(1, live.lines.size)
    }

    private val rest = SpokenActions.pieces("$one $two $three").drop(1)
    private val first = SpokenActions.pieces("$one $two $three").first()

    /** The voice reads the rest of the cut piece by itself. */
    @Test fun goOnWaitsForTheVoiceAndRepeatsNothing() {
        val live = Live()
        live.answer("$one $two $three")
        live.interrupts(live.says("The first lamp was"), "The first lamp was", "Mm-hm. Go on.")
        assertTrue(live.sorted.isEmpty())
        advance(2_000)
        assertEquals(1, live.lines.size)
        val id = live.says(first.removePrefix("The first lamp was "))
        advance(4_000)
        assertEquals(1, live.lines.size)
        live.done(id, first.removePrefix("The first lamp was "))
        assertEquals(listOf(first, rest.first()), live.lines)
    }

    /** It says nothing by itself, so Halo sends what is missing, from the sentence that was cut. */
    @Test fun goOnSendsWhatTheVoiceDidNotRead() {
        val live = Live()
        live.answer("$one $two $three")
        val before = "$one The second lamp"
        live.interrupts(live.says(before), before, "go on")
        advance(2_999)
        assertEquals(1, live.lines.size)
        advance(1)
        assertEquals(first.removePrefix("$one "), live.lines.last())
        live.reads(live.lines.last())
        assertEquals(rest.first(), live.lines.last())
        assertTrue(live.sorted.isEmpty())
    }

    @Test fun aTurnWithoutWordsLetsTheAnswerGoOn() {
        val live = Live()
        live.answer("$one $two $three")
        live.interrupts(live.says("The first"), "The first", "")
        advance(3_000)
        assertEquals(listOf(first, first), live.lines)
        // A first word that no sentence follows is the same.
        live.word("Hm")
        live.reads(first)
        assertEquals(2, live.lines.size)
        advance(13_000)
        assertEquals(rest.first(), live.lines.last())
    }

    /** Nothing is left to go on with, so this answers the voice's own question. */
    @Test fun aYesToTheLastSentenceIsSorted() {
        for (during in listOf(true, false)) {
            val live = Live()
            live.answer(three)
            val id = live.says(if (during) "The third lamp is still there. Do you want to" else three)
            if (during) live.interrupts(id, "The third lamp is still there. Do you want to", "yes, please") else {
                live.done(id, three)
                live.user("yes, please")
            }
            assertEquals("during $during", listOf("yes, please"), live.sorted)
            advance(60_000)
            assertEquals(1, live.lines.size)
        }
    }

    @Test fun sourcesGoWithTheFirstPiece() {
        val live = Live()
        live.answer("$one $two $three", Said.Source("Lamps", "https://example.com/lamps"))
        for (piece in listOf(first) + rest) live.reads(piece)
        assertEquals(listOf(1) + rest.map { 0 }, live.said.since(0, 100_000).map { it.sources.size })
    }

    @Test fun twoLinesAreSaidOneAfterTheOther() {
        val live = Live()
        live.line("Opening Clock")
        live.line("Got it.")
        live.answer(one)
        assertEquals(listOf("Opening Clock"), live.lines)
        val id = live.says("Opening Clock")
        advance(2_000)
        assertEquals(1, live.lines.size)
        live.done(id, "Opening Clock")
        assertEquals(listOf("Opening Clock", "Got it."), live.lines)
        // This one never begins.
        advance(2_999)
        assertEquals(2, live.lines.size)
        advance(1)
        assertEquals(listOf("Opening Clock", "Got it.", one), live.lines)
    }

    /** The voice talks by itself, and nothing cuts it off as long as words come. */
    @Test fun aLongStoryIsNotCutOff() {
        val live = Live()
        val id = live.says("Once")
        live.line("Sent.")
        repeat(10) { advance(4_000); live.more("and then") }
        assertTrue(live.lines.isEmpty())
        live.done(id, "Once and so on.")
        assertEquals(listOf("Sent."), live.lines)
    }

    /** The end of a line got lost. It arrives while the next one is read, and must not end that. */
    @Test fun aLostEndBlocksNothing() {
        val live = Live()
        live.line("Opening Clock")
        live.line("Got it.")
        live.answer(one)
        val lost = live.says("Opening Clock")
        advance(4_999)
        assertEquals(1, live.lines.size)
        advance(1)
        assertEquals(listOf("Opening Clock", "Got it."), live.lines)
        val next = live.says("Got")
        live.done(lost, "Opening Clock now")
        assertEquals(2, live.lines.size)
        live.done(next, "Got it.")
        assertEquals(one, live.lines.last())
        live.reads(one)
        assertEquals(listOf("Halo: Opening Clock", "Halo: Got it.", "Halo: $one"), live.spoken)
    }

    /** It can also arrive after the next line was sent and before the voice begins with that. */
    @Test fun aLateEndDoesNotEndALineThatHasNotBegun() {
        val live = Live()
        live.line("Opening Clock")
        live.line("Got it.")
        live.answer(one)
        val lost = live.says("Opening Clock")
        advance(5_000)
        assertEquals(listOf("Opening Clock", "Got it."), live.lines)
        live.done(lost, "Opening Clock")
        assertEquals(2, live.lines.size)
        live.reads("Got it.")
        assertEquals(one, live.lines.last())
    }

    /** Whoever asks, it keeps nothing going while a call is announced or a card is open. */
    @Test fun goOnNeverCountsWhileSomethingNeedsItsOwnAnswer() {
        for (what in listOf("nothing", "call", "card")) {
            val live = Live()
            live.answer("$one $two $three")
            live.says("The first")
            if (what == "call") live.actions.add("a", line("Calling Dana")) { log.add("called") }
            live.word("go")
            if (what == "card") live.card = Any()
            assertEquals(what, what == "nothing", live.actions.goOn("go on"))
        }
    }

    /** Then nobody understood it. A call that waits for it must not go out, and nothing waits for ever. */
    @Test fun aSentenceWithoutAnEndIsGivenUp() {
        val live = Live()
        live.actions.add("a", line("Calling Dana")) { log.add("called") }
        live.reads("Calling Dana")
        live.word("No")
        val id = live.begins("No")
        advance(9_999)
        live.word(" wait")
        advance(9_999)
        assertTrue(live.worked.isEmpty())
        assertTrue(live.actions.unsettled)
        advance(1)
        assertEquals(listOf(""), live.worked)
        assertFalse(live.actions.unsettled)
        // Its end comes after all, and so does a handover for it.
        live.ends(id, "No wait, call Robert")
        live.turns.event(JSONObject().put("type", "delegation.created").put("item", JSONObject().put("id", "d1").put("user_bidi_turn_id", id)))
        assertEquals(listOf(""), live.worked)
        assertTrue("You: No wait" in live.spoken)
        advance(60_000)
        assertTrue("$log", log.isEmpty())
        assertTrue(live.sorted.isEmpty())
    }

    @Test fun onlyTheCardsOwnLinesAreSaidWhileItIsOpen() {
        val live = Live()
        live.answer("$one $two $three")
        val id = live.says(one)
        live.card = Any()
        live.line("Should I call Dana?", own = true)
        live.answer("It is ten.")
        live.line("Sent.")
        live.done(id, first)
        assertEquals(listOf(first, "Should I call Dana?"), live.lines)
        live.reads("Should I call Dana?")
        advance(20_000)
        assertEquals(2, live.lines.size)
        // It closes. The rest of the older answer is gone.
        live.card = null
        live.actions.idle()
        assertEquals("It is ten.", live.lines.last())
        live.reads("It is ten.")
        assertEquals("Sent.", live.lines.last())
        live.reads("Sent.")
        advance(20_000)
        assertEquals(4, live.lines.size)
    }

    /** "Go on" is no yes, and it is not used up there either. */
    @Test fun goOnIsNoAnswerToACardAndKeepsNoCall() {
        val live = Live()
        live.answer("$one $two $three")
        val id = live.says("The first")
        live.actions.add("a", line("Calling Dana")) { log.add("called") }
        live.interrupts(id, "The first", "go on")
        assertEquals(listOf("go on"), live.worked)
        assertTrue(live.sorted.isEmpty())
        val other = Live()
        other.answer("$one $two $three")
        val reading = other.says("The first")
        other.word("go")
        other.card = Any()
        other.done(reading, "The first\u2014")
        assertFalse(other.actions.goOn("go on"))
        other.card = null
        advance(60_000)
        assertEquals(1, other.lines.size)
    }

    /** It waits for the piece that is being read, not for the whole answer, and then nothing is said over it. */
    @Test fun anAnnouncementComesAfterOnePieceAndBeforeTheRest() {
        val live = Live()
        live.answer("$one $two $three")
        val id = live.says(first)
        live.actions.add("a", line("Calling Dana")) { log.add("called") }
        live.line("Got it.")
        assertEquals(1, live.lines.size)
        live.done(id, first)
        assertEquals(listOf(first, "Calling Dana"), live.lines)
        live.reads("Calling Dana")
        advance(SpokenActions.CANCEL_MS - 1)
        assertEquals(2, live.lines.size)
        assertTrue(log.isEmpty())
        advance(1_001)
        assertEquals(listOf("called"), log)
        assertEquals("Got it.", live.lines[2])
        live.reads("Got it.")
        assertEquals(rest.first(), live.lines.last())
    }

    @Test fun aStopEndsTheWholeAnswer() {
        val live = Live()
        live.answer("$one $two $three")
        live.answer("It is ten.")
        live.interrupts(live.says("The first"), "The first", "stop")
        assertEquals(listOf(first, "Cancelled."), live.lines)
        live.reads("Cancelled.")
        advance(60_000)
        assertEquals(2, live.lines.size)
        // By touch, in the middle of a piece.
        val other = Live()
        other.answer("$one $two $three")
        val id = other.says("The first")
        other.stop()
        assertEquals(1, other.lines.size)
        other.done(id, first)
        assertEquals(listOf(first, "Cancelled."), other.lines)
        other.reads("Cancelled.")
        advance(60_000)
        assertEquals(2, other.lines.size)
    }

    @Test fun theNextAnswerEndsAnInterruptedOne() {
        val live = Live()
        live.answer("$one $two $three")
        val id = live.says("The first")
        live.word("Hm")
        live.answer("It is ten.")
        live.done(id, "The first\u2014")
        assertEquals(1, live.lines.size)
        live.ends(live.begins("Hm"), "and what time is it")
        assertEquals(listOf(first, "It is ten."), live.lines)
        live.reads("It is ten.")
        advance(60_000)
        assertEquals(2, live.lines.size)
    }

    /** Halo asks instead at the last moment. After a yes, the same call has to go out, and only once. */
    @Test fun anActionThatDidNotGoOutIsNoRepeat() {
        var asks = true
        fun call() = actions.add("a", line("one"), { !asks.also { if (it) log.add("asked") } }) { log.add("did one") }
        call()
        read()
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("say one", "asked"), log)
        assertFalse(actions.pending)
        asks = false
        call()
        read()
        advance(SpokenActions.CANCEL_MS)
        assertEquals(listOf("say one", "asked", "say one", "did one"), log)
        call()
        advance(1_000)
        assertEquals(4, log.size)
    }

    @Test fun aVeryLongAnswerHasParts() {
        assertEquals(listOf("Short.\nAnd two."), SpokenActions.parts("Short.\nAnd two."))
        val text = List(160) { "This is sentence number $it of a long answer." }.joinToString(" ")
        val parts = SpokenActions.parts(text)
        assertEquals(3, parts.size)
        assertTrue(parts.all { it.length <= 3_000 && it.endsWith(".") })
        assertEquals(text, parts.joinToString(" "))
    }

    /** Halo asked whether to go on, and only the next thing the user says can be the answer. */
    @Test fun theNextPartWaitsForAYes() {
        fun asked(live: Live) = live.actions.reply("text", listOf("One.", "Should I go on?"), { live.answer("Two.") }) { live.turns.read(it) }
        fun read(live: Live) { asked(live); live.reads("One."); live.reads("Should I go on?"); advance(5_000) }
        for (yes in listOf("yes", "Yes, go on.", "כן, תמשיכי")) {
            val live = Live()
            read(live)
            live.user(yes)
            assertTrue(yes, live.sorted.isEmpty())
            advance(3_000)
            assertEquals(yes, listOf("One.", "Should I go on?", "Two."), live.lines)
            // It counts once.
            live.reads("Two.")
            live.user(yes)
            assertEquals(listOf(yes), live.sorted)
        }
        // The user is faster than the end of the question.
        val early = Live()
        asked(early)
        early.reads("One.")
        early.interrupts(early.says("Should I go"), "Should I go", "yes")
        advance(3_000)
        assertEquals("Two.", early.lines.last())
        // Words that nobody understood leave it open.
        val unheard = Live()
        read(unheard)
        unheard.user("")
        unheard.user("yes")
        advance(3_000)
        assertEquals("Two.", unheard.lines.last())
        val ends = mapOf<String, (Live) -> Unit>("other words" to { it.user("what about Paris") }, "a stop" to { it.user("stop"); it.reads("Cancelled.") },
            "a card" to { it.card = Any(); it.line("Should I send it?", own = true); it.reads("Should I send it?"); it.card = null; it.actions.idle() },
            "the next answer" to { it.answer("It is ten."); it.reads("It is ten.") })
        for ((what, end) in ends) {
            val live = Live()
            read(live)
            end(live)
            val before = live.lines.size
            live.user("yes")
            advance(10_000)
            assertEquals(what, before, live.lines.size)
            assertEquals(what, "yes", live.sorted.last())
        }
        // An open card needs its own answer.
        val card = Live()
        read(card)
        card.card = Any()
        assertFalse(card.actions.goOn("yes"))
    }

    /** "That's done." is no part of an answer, and never cuts into what the user says. A message that was sent is still heard in between. */
    @Test fun aLineForLaterWaitsForTheWholeAnswerAndTheUser() {
        val texts = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, {}, { _, _ -> }, { speaking }, Line("refused", "refused"), { false })
        texts.reply("One. Two.", listOf("One.", "Two.")) { log.add(it); speaking = true }
        texts.result(after = true) { log.add("done"); speaking = true }
        texts.result { log.add("sent"); speaking = true }
        fun over() { speaking = false; texts.idle() }
        over()
        assertEquals(listOf("One.", "sent"), log)
        over()
        assertEquals("Two.", log.last())
        val sentence = texts.talking()
        over()
        assertEquals("Two.", log.last())
        sentence()
        assertEquals(listOf("One.", "sent", "Two.", "done"), log)
        over()
        // Once, and a stop forgets it.
        val next = texts.talking()
        texts.result(after = true) { log.add("late") }
        texts.hush()
        next()
        assertEquals(4, log.size)
    }

    /** Halo asked "Should I go on?", and the yes still counts. */
    @Test fun aLineForLaterClosesNoQuestion() {
        for (after in listOf(true, false)) {
            log.clear()
            val texts = SpokenActions({ now }, { time, run -> queue = queue + (time to run) }, {}, { _, _ -> }, { speaking }, Line("refused", "refused"), { false })
            texts.reply("One.", listOf("One."), then = { log.add("the rest") }) { speaking = true }
            texts.result(after = after) { log.add("line"); speaking = true }
            speaking = false
            texts.idle()
            speaking = false
            texts.idle()
            assertEquals(after, texts.goOn("yes"))
            assertEquals(if (after) listOf("line", "the rest") else listOf("line"), log)
        }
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
        val sentence = careful.talking()
        checks.single().second(true)
        assertEquals(listOf("say one"), log)
        sentence()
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
