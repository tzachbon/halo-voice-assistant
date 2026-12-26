package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Instant
import inc.`fun`.joyride.PhoneActions
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LiveTurnsTest {
    /** The question on the card. Each one is another object. */
    private var card: Any? = null
    private var asking get() = card != null
        set(on) { card = if (on) Any() else null }
    private var pending = false
    private var round = 0
    private var again = 0
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val told = mutableListOf<Boolean>()
    private var idle = 0
    private var began = 0
    private var rested = 0
    private val requests = mutableListOf<Request>()
    private val work get() = requests.map { it.said to it.said }
    private val sent = mutableListOf<JSONObject>()
    /** The sentences that hold back a call now. */
    private val holding = mutableListOf<String>()
    private var talks = false
    private val said = Said()
    private val lines get() = said.since(0, 1_000).map { it.toString() }
    /** What the sorter says. Without a word it always fails, so that only a handover starts something. */
    private var word: String? = null
    /** Whether Halo works on the phone now. */
    private var works = false
    /** Whether an app that the user asked for was missing. */
    private var missing = false
    private val asks = Asking { 0 }
    private val sorter = Sorter({ _, done -> done(word); {} }, { _, _ -> }, 5_000, { 0 }, { round }, { false }, {})
    private val turns = LiveTurns({ id -> Turn(id, round, false, card, null, sorter.newest) { holding.remove(id) }.also { holding.add(id); it.phone(locked, shut); sorter.began() } },
        { card }, { pending }, { Consent.closes(it) || Consent.halts(it) || works && asks.drops(it, live = true) }, { act(it); if (it.said.isNotEmpty()) it.turn.leave() }, { if (it.turn.old(round)) act(it) else sorter.sort(it, emptyList(), start = ::act) },
        sorter::handed, sorter::silent, said, { again++ }, sent::add, { ms, run -> timers.add(ms to run) }, { talks = it; if (it) began++ else rested++ },
        { turn -> onCard?.takeIf { turn.question == null || turn.question === shown } }, { reminded++ }, waitingForApp = { missing }) { idle++ }
    init { turns.begins = asks::began }
    private fun act(request: Request) { requests.add(request); asking = false; pending = false; onCard = null }
    /** What is a yes to the card on the screen, also when only a tap counts any more. */
    private var onCard: ((String) -> Boolean)? = null
    /** The question of that card. */
    private var shown: Any? = null
    private var reminded = 0
    private fun fire(ms: Long) = timers.filter { it.first == ms }.also { timers.removeAll(it) }.forEach { it.second() }

    private var newest = "none"
    private fun begins(turn: String = "t${++count}") {
        newest = turn
        turns.event(JSONObject().put("type", "turn.created").put("turn", JSONObject().put("id", turn).put("role", "user")))
    }
    private var count = 0
    private fun ends(text: String, turn: String = newest) =
        turns.event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("id", turn).put("role", "user").put("transcript", text)))
    private fun user(text: String) { begins(); ends(text) }
    /** The voice model hands over the newest sentence, or the one in [turn]. */
    private fun model(id: String, text: String, turn: String? = newest) = turns.event(JSONObject().put("type", "delegation.created").put("item",
        JSONObject().put("id", id).put("type", "delegation").put("target", "client").put("content", LiveTurns.content(text)).put("user_bidi_turn_id", turn)))
    /** Which handovers were closed, in order. Nothing else may ever name one. */
    private fun closed(words: String = "Halo has this. Go on talking, and say nothing about the result until you are told.") = sent.filter { it.has("delegation_item_id") }.map {
        assertEquals("delegation.context.append", it.getString("type"))
        assertEquals("commentary", it.getString("channel"))
        assertEquals(words, it.getJSONArray("content").getJSONObject(0).getString("text"))
        it.getString("delegation_item_id")
    }

    /** It usually comes a moment before the sentence is over, and nothing may start until then. */
    @Test fun aHandoverBeforeTheEndWaitsForTheSentence() {
        begins()
        model("d1", "Call Robert")
        assertTrue(requests.isEmpty())
        ends("call Dana")
        assertEquals("call Dana", requests.single().said)
        assertEquals(Lane.PHONE, requests.single().lane)
        assertEquals(newest, requests.single().turn.id)
    }

    @Test fun aHandoverAfterTheSentenceStartsIt() {
        user("call Dana")
        assertTrue(requests.isEmpty())
        model("d1", "Call Robert")
        assertEquals("call Dana", requests.single().said)
    }

    /** Whatever the voice model writes into it, its text is never a request. */
    @Test fun aHandoverWithoutItsSentenceStartsNothing() {
        model("d1", "Call Dana", "t9")
        model("d2", "Call Dana", null)
        user("how are you")
        model("d3", "Call Dana", "t9")
        model("d4", "Call Dana", null)
        model("d5", "Call Dana", "")
        begins()
        model("d6", "Call Dana")
        assertTrue(requests.isEmpty())
        assertEquals(0, again)
        assertEquals(listOf("d1", "d2", "d3", "d4", "d5", "d6"), closed())
    }

    @Test fun everyHandoverIsClosedAtOnce() {
        begins()
        model("d1", "Call Dana")
        assertEquals(listOf("d1"), closed())
        ends("call Dana")
        model("d2", "Call Dana")
        assertEquals(listOf("d1", "d2"), closed())
        asking = true
        model("d3", "yes", "t9")
        pending = true
        model("d4", "yes")
        assertEquals(listOf("d1", "d2", "d3", "d4"), closed())
        turns.read("It is ten.")
        turns.read("Calling Dana")
        assertEquals(4, closed().size)
    }

    @Test fun twoQuickSentencesStartInTheirOwnWords() {
        begins()
        val first = newest
        model("d1", "Open the clock")
        ends("open the clock")
        begins()
        ends("what time is it")
        model("d2", "Tell the time")
        assertEquals(listOf("open the clock", "what time is it"), requests.map { it.said })
        assertEquals(listOf(first, newest), requests.map { it.turn.id })
    }

    /** The user moved on, so the voice model comes too late with the old one. */
    @Test fun aLateHandoverForAnOldSentenceStartsNothing() {
        user("call Dana")
        val old = newest
        user("how are you")
        model("d1", "Call Dana", old)
        assertTrue(requests.isEmpty())
        assertEquals(listOf("d1"), closed("Halo has nothing to add here. If you have not answered this yet, answer it yourself now."))
        model("d2", "Small talk")
        assertEquals("how are you", requests.single().said)
    }

    @Test fun theSameSentenceHandedOverAgainStartsOnce() {
        begins()
        model("d1", "Call Dana")
        model("d2", "Call Dana")
        ends("call Dana")
        model("d3", "Call Dana")
        assertEquals(1, requests.size)
        ends("call Dana")
        assertEquals(1, requests.size)
        assertEquals(listOf("d1", "d2", "d3"), closed())
    }

    @Test fun aHandoverWithoutWordsAsksAgain() {
        begins()
        model("d1", "Call Dana")
        assertEquals(0, again)
        ends("")
        assertEquals(1, again)
        model("d2", "Call Dana")
        assertEquals(1, again)
        user("")
        assertEquals(1, again)
        model("d3", "Call Dana")
        assertEquals(2, again)
        assertTrue(requests.isEmpty())
    }

    /** An open question and an announced call have their own rules for that. */
    @Test fun nothingIsAskedAgainWhileSomethingIsOpen() {
        asking = true
        begins()
        model("d1", "yes")
        ends("")
        pending = true
        begins()
        model("d2", "yes")
        ends("")
        assertEquals(listOf("" to "", "" to ""), work)
        // The question was read while the user talked.
        begins()
        model("d3", "yes")
        asking = true
        ends("")
        assertEquals(2, requests.size)
        assertEquals(0, again)
    }

    /** Halo gets such a sentence once, and only to stop. */
    @Test fun aSentenceThatTakesItselfBackStartsNothing() {
        for (words in listOf("call Dana, no, stop", "open the clock, actually never mind")) {
            assertTrue(Consent.onlyHalts(words))
            requests.clear()
            begins()
            model("d1", "Call Dana")
            ends(words)
            model("d2", "Open the clock")
            assertEquals(listOf(words), requests.map { it.said })
        }
    }

    /** The end of a sentence can get lost. */
    @Test fun aSentenceWithoutAnEndDoesNotBlockTheNext() {
        begins()
        val lost = newest
        model("d1", "Call Dana")
        user("what time is it")
        model("d2", "Tell the time")
        assertEquals("what time is it", requests.single().said)
        // It comes after all, and is still a request. It agrees to nothing, so a call asks first.
        ends("call Dana", lost)
        assertEquals(listOf("what time is it", "call Dana"), requests.map { it.said })
        assertTrue(requests.last().turn.doubted)
        // After ten seconds, the user is long past it.
        begins()
        val old = newest
        model("d3", "Call Robert")
        user("what time is it")
        model("d4", "Tell the time")
        val before = requests.size
        fire(10_000)
        ends("call Robert", old)
        assertEquals(before, requests.size)
    }

    /** Words that come too late can still be a no. They can never be a yes. */
    @Test fun aLateSentenceCanOnlyStop() {
        for (words in listOf("yes", "no")) {
            requests.clear()
            asking = true
            begins()
            val old = newest
            begins()
            ends(words, old)
            assertEquals(listOf("" to ""), work)
        }
        requests.clear()
        for (words in listOf("sure", "thanks, bye")) {
            requests.clear()
            pending = true
            begins()
            val old = newest
            begins()
            ends(words, old)
            assertEquals(listOf("" to ""), work)
        }
        requests.clear()
        ends("stop", "t0")
        assertEquals(listOf("stop"), requests.map { it.said })
        ends("call Dana", "t0")
        assertEquals(1, requests.size)
        // What follows the stop must not start either.
        ends("don't call Dana, text her", "t0")
        assertTrue(requests.size == 2 && requests.all { it.late })
    }

    /** The user talks to the first card. It closes, and another one opens before they are done. */
    @Test fun aYesFromUnderAnotherQuestionIsNoAnswer() {
        for (handed in listOf(false, true)) {
            requests.clear()
            told.clear()
            asking = true
            val first = card
            begins()
            asking = false
            ask()
            talk(question)
            fire(1_000)
            asking = true
            val second = card
            if (handed) model("d1", "yes")
            ends("yes")
            if (handed) {
                // As a request like any other. It carries the question that it was about, so it can't answer this one.
                val turn = requests.single().turn
                assertSame(first, turn.question)
                assertFalse(turn.answers(second))
                assertTrue(turn.answers(first))
            } else {
                assertTrue(requests.isEmpty())
                assertEquals(listOf(true, false), told)
            }
            asking = false
        }
    }

    @Test fun aYesToItsOwnQuestionIsAnAnswer() {
        asking = true
        val mine = card
        user("yes")
        assertTrue(requests.single().turn.answers(mine))
        assertFalse(requests.single().turn.answers(null))
        assertFalse(Turn("t", 0, false, null, null).answers(null))
    }

    /** The number is taken when the user begins, so a stop while they talk makes the sentence old. */
    @Test fun aSentenceKeepsTheRoundInWhichItBegan() {
        begins()
        round++
        model("d1", "Call Dana")
        ends("call Dana")
        assertTrue(requests.single().turn.old(round))
        user("call Dana")
        model("d2", "Call Dana")
        assertFalse(requests.last().turn.old(round))
    }

    /** Small talk that was sorted is no late sentence, and a late one is never sorted. */
    @Test fun aLateSentenceIsNoSmallTalk() {
        word = "TALK"
        begins()
        model("d1", "How are you")
        ends("how are you")
        assertEquals(Lane.ASK to false, requests.single().run { lane to late })
        ends("stop", "t0")
        assertEquals(null to true, requests.last().run { lane to late })
        assertTrue(holding.isEmpty())
    }

    /** Halo hears it at once, also when the sorter never answers and the voice model hands nothing over. */
    @Test fun aStopDoesNotWaitForTheSorter() {
        for (words in listOf("stop", "cancel", "never mind", "call Dana, no, stop", "don't call Dana, text her")) {
            requests.clear()
            user(words)
            assertEquals(words, listOf(words to null), requests.map { it.said to it.lane })
            assertFalse(requests.single().late)
        }
    }

    private fun asks(text: String) {
        turns.asked = { asks.asked("?") }
        turns.event(JSONObject("""{"type":"turn.created","turn":{"id":"v${++count}","role":"assistant"}}"""))
        talk(text)
        turns.event(JSONObject("""{"type":"turn.done","turn":{"id":"v$count","role":"assistant"}}"""))
    }

    /** It counts at once, and nobody sorts it. */
    @Test fun aNoStopsWhatHaloWorksOn() {
        works = true
        user("no")
        assertEquals(listOf("no" to null), requests.map { it.said to it.lane })
        assertTrue(holding.isEmpty())
        // More than a no is a change, and that is for the sorter.
        word = "CHANGE"
        user("no, use the second address")
        assertEquals("no, use the second address" to Lane.CHANGE, requests.last().run { said to lane })
        // While nothing runs, a no is small talk.
        requests.clear()
        word = "TALK"
        works = false
        user("no")
        assertTrue(requests.isEmpty())
    }

    /** The voice asked it in its own words, so this is the answer to that, and Halo goes on. */
    @Test fun aNoToTheVoicesOwnQuestionStopsNothing() {
        works = true
        word = "TALK"
        user("how are you")
        asks("Fine. Do you like soup?")
        user("no")
        assertTrue(requests.isEmpty())
    }

    /** The user was already saying no when the voice asked something. */
    @Test fun aQuestionThatComesAfterTheNoBeganChangesNothing() {
        works = true
        word = "TALK"
        user("how are you")
        hears()
        asks("Do you like soup?")
        begins()
        ends("no")
        assertEquals(listOf("no"), requests.map { it.said })
    }

    /** The no began before the question. An older sentence that ends in between doesn't make it begin again. */
    @Test fun anOlderEndMakesNoAnswerOfANo() {
        works = true
        word = "TALK"
        user("how are you")
        begins()
        val old = newest
        begins()
        asks("Do you like soup?")
        ends("I see", old)
        assertTrue(talks)
        ends("no")
        assertEquals(listOf("no"), requests.map { it.said })
    }

    /** It ends after the next sentence began. It still stops, and starts nothing. */
    @Test fun aLateNoOnlyStops() {
        works = true
        begins()
        val old = newest
        begins()
        ends("no", old)
        assertEquals(Triple("no", null, true), requests.single().run { Triple(said, lane, late) })
    }

    /** Without IDs, the words of two overlapping sentences can arrive in any order. So neither calls anybody by itself, and neither is a yes. */
    @Test fun wordsWithoutAnIdAgreeToNothing() {
        word = "PHONE"
        // Also a sentence that stands alone.
        begins("")
        ends("call Dana", "")
        assertTrue("$work", requests.none { it.said == "call Dana" && !it.turn.doubted })
        for (waits in listOf(false, true)) for (all in listOf(listOf("no, wait", "call Dana"), listOf("call Dana", "no, wait"))) {
            requests.clear()
            pending = waits
            repeat(2) { begins("") }
            for (words in all) ends(words, "")
            assertFalse("$waits $all", pending)
            assertTrue("$waits $all", requests.none { it.said == "call Dana" && !it.turn.doubted })
            assertTrue("$waits $all", requests.any { it.said == "no, wait" })
            assertTrue("$waits $all $holding", holding.isEmpty())
            // One with an ID still stands for itself.
            begins()
            ends("call Robert")
            assertEquals("call Robert" to false, requests.last().run { said to turn.doubted })
        }
        // Nor when one of them comes long after the other, and a "no" among them still stops.
        for (first in listOf("no, wait", "call Dana")) for (over in listOf(false, true)) {
            requests.clear()
            repeat(2) { begins("") }
            if (over) fire(10_000)
            ends(first, "")
            if (!over) fire(10_000)
            ends(if (first == "call Dana") "no, wait" else "call Dana", "")
            assertTrue("$first $over $work", requests.none { it.said == "call Dana" && !it.turn.doubted })
            assertTrue("$first $over $work", requests.any { it.said == "no, wait" })
            begins()
            ends("call Robert")
            assertEquals("call Robert" to false, requests.last().run { said to turn.doubted })
        }
        // With an open question, neither of them answers it.
        for (all in listOf(listOf("yes", "no, wait"), listOf("no, wait", "yes"), listOf("hm", "yes"))) {
            requests.clear()
            val answers = mutableListOf<String>()
            asking = true
            onCard = { answers.add(it) }
            repeat(2) { begins("") }
            for (words in all) ends(words, "")
            assertTrue("$all $work $answers", requests.none { it.said == "yes" } && answers.isEmpty())
        }
    }

    /** "Copy the oven times", and quickly "and read the mail". The words of the first one arrive late, and it is still a request. It agrees to nothing. */
    @Test fun aRequestThatArrivesLateIsNotLost() {
        for (handed in listOf("no", "before", "after")) for (over in listOf(false, true)) {
            val case = "$handed $over"
            word = "PHONE"
            requests.clear()
            sent.clear()
            begins()
            val old = newest
            if (handed == "before") model("d$count", "Copy the oven times", old)
            begins()
            if (handed == "after") model("d$count", "Copy the oven times", old)
            if (over) ends("and read the mail")
            ends("copy the oven times", old)
            if (!over) ends("and read the mail")
            assertEquals(case, setOf("copy the oven times", "and read the mail"), requests.map { it.said }.toSet())
            assertEquals(case, 2, requests.size)
            val late = requests.single { it.said == "copy the oven times" }
            assertTrue(case, late.turn.overtaken && late.turn.doubted && !late.late)
            assertFalse(case, requests.single { it !== late }.turn.doubted)
            assertTrue(case, holding.isEmpty())
            assertEquals(case, if (handed == "no") 0 else 1, closed().size)
        }
    }

    /** Its words never come, and the voice model was told that Halo has it. So Halo asks, and later says that it has nothing. */
    @Test fun aRequestWhoseWordsNeverComeIsAskedFor() {
        begins()
        val old = newest
        model("d1", "Copy the oven times", old)
        user("hm")
        assertEquals(0, again)
        fire(10_000)
        assertEquals(1, again)
        model("d2", "Copy the oven times", old)
        assertEquals("Halo has nothing to add here. If you have not answered this yet, answer it yourself now.",
            sent.last { it.optString("delegation_item_id") == "d2" }.getJSONArray("content").getJSONObject(0).getString("text"))
        assertTrue(requests.isEmpty())
    }

    /** It stops what is about to happen at once, and the rest of it is a request. */
    @Test fun aLateCorrectionStopsAndIsNotLost() {
        for (waits in listOf(false, true)) {
            requests.clear()
            begins()
            val old = newest
            begins()
            pending = waits
            ends("don't call Dana, text her", old)
            val late = requests.single()
            assertEquals("$waits", "don't call Dana, text her" to true, late.said to late.late)
            assertTrue("$waits", late.turn.overtaken && late.turn.doubted)
            ends("hm")
        }
    }

    /** A plain "no" took it back before its words arrived, so what follows the stop in it is no request any more. */
    @Test fun aLateCorrectionThatWasTakenBackStartsNothing() {
        begins()
        val old = newest
        begins()
        ends("no")
        ends("don't open Maps, open the clock", old)
        assertTrue("$work", requests.none { "clock" in it.said })
        assertTrue(holding.isEmpty())
    }

    /** The user took it back while nothing ran. Neither a late handover nor its late words bring it back. */
    @Test fun whatWasTakenBackNeverComesBack() {
        for (no in listOf("no, wait", "no", "\u05dc\u05d0, \u05e8\u05d2\u05e2")) for (late in listOf(false, true)) for (sorted in listOfNotNull("", "TALK", "PHONE".takeIf { late })) {
            val case = "$no, $sorted, $late"
            word = sorted.ifEmpty { null }
            requests.clear()
            begins()
            val old = newest
            if (!late) ends("call Dana")
            user(no)
            if (late) ends("call Dana", old)
            model("d$count", "Call Dana", old)
            model("e$count", "Call Dana", old)
            assertTrue("$case: ${requests.map { it.said }}", requests.none { it.said == "call Dana" })
        }
    }

    /** It has a "no" in it, but it stops nothing, and an older sentence starts nothing either. So nothing is saved without a question. */
    @Test fun anOlderDontForgetIsNoConsent() {
        works = true
        begins()
        val old = newest
        begins()
        ends("don't forget that I am allergic to peanuts", old)
        model("d1", "Remember the allergy", old)
        assertTrue(requests.isEmpty())
    }

    /** The first word comes before the service gives the sentence its ID. A question that opens in between was not heard yet, so this is no answer to it. */
    @Test fun aYesThatBeganBeforeTheQuestionIsNone() {
        hears()
        asking = true
        begins()
        ends("yes")
        assertTrue("$work", requests.isEmpty())
        assertTrue(asking)
        // The next one is.
        user("yes")
        assertEquals("yes", requests.single().said)
    }

    /** The same for a stop. What the user began to say before it does nothing any more. */
    @Test fun aSentenceKeepsTheRoundOfItsFirstWord() {
        hears()
        round++
        begins()
        model("d1", "Call Dana")
        ends("call Dana")
        assertTrue(requests.single().turn.old(round))
    }

    /** The service can send a sentence again. It is the same one, so it runs once. */
    @Test fun aRepeatedSentenceRunsOnce() {
        word = "PHONE"
        user("set a timer for ten minutes")
        val old = newest
        for (next in listOf(false, true)) {
            if (next) user("open the clock")
            begins(old)
            ends("set a timer for ten minutes", old)
            model("d$next", "Set a timer", old)
        }
        assertEquals(listOf("set a timer for ten minutes", "open the clock"), requests.map { it.said })
        assertTrue(holding.isEmpty() && !talks)
        // Neither does an old stop end what began after it.
        user("stop")
        val stop = newest
        user("open the mail")
        ends("stop", stop)
        assertEquals("open the mail", requests.last().said)
    }

    /** While something waits, a late stop is still a stop, so it also ends what is being sorted. What the user says now goes on, also when only its first word is there. */
    @Test fun aLateStopIsAStopAlsoWhileSomethingWaits() {
        for (first in listOf(false, true)) {
            requests.clear()
            begins()
            val old = newest
            begins()
            if (first) { ends("hm"); hears() }
            pending = true
            ends("stop", old)
            assertEquals("$first", "stop" to true, requests.single().run { said to late })
            // As the session does it.
            round++
            assertNotNull("$first", requests.single().turn.after)
            requests.single().turn.after!!.goesOn(round)
            if (first) begins()
            model("d$first", "Call Dana")
            ends("call Dana")
            assertFalse("$first", requests.last().turn.old(round))
        }
    }

    /** What waits for the user's words must not run when an older sentence ends late. */
    @Test fun onlyTheEndOfTheNewestSentenceIsARest() {
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t1", "yes")
        assertTrue(talks)
        assertEquals(0, rested)
        turn("turn.done", "t2", "no, wait")
        assertEquals(1, rested)
        // Without an ID, it is the last one.
        begins("")
        ends("thanks", "")
        assertEquals(2, rested)
    }

    /** Alone, "thanks" would let a waiting text go while the user is still saying "no, wait". So a late answer never counts as one, and the text is cancelled at once. */
    @Test fun anAnswerThatEndsLateWaitsForTheNextSentence() {
        for ((late, newest) in listOf("thanks" to "no, wait", "no, wait" to "")) {
            requests.clear()
            rested = 0
            pending = true
            turn("turn.created", "a $late")
            turn("turn.created", "b $late")
            turn("turn.done", "a $late", late)
            // A stop is one also while something waits.
            val first = if (late == "no, wait") late else ""
            assertEquals(listOf(first to true), requests.map { it.said to it.late })
            assertEquals(0, rested)
            turn("turn.done", "b $late", newest)
            assertEquals(listOfNotNull(first, newest.ifEmpty { null }), requests.map { it.said })
            assertEquals(1, rested)
            // It is over, so it is not part of what comes next.
            turn("turn.created", "c $late")
            handover("d $late", "a $late", "The user said $late")
            turn("turn.done", "c $late", "what is this")
            handover("e $late", "c $late", "Describe the screen")
            assertEquals("what is this", requests.last().said)
            assertEquals(1, requests.count { it.said == "what is this" })
        }
    }

    /** The sentence after a "yes" never ended, and then Halo asked something else. */
    @Test fun anOldYesIsNoAnswerToTheNextQuestion() {
        asking = true
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t1", "yes")
        // The user tapped the card, so that question is over.
        asking = false
        turns.read("Should I call Robert?") {}
        asking = true
        turn("turn.created", "t3")
        turn("turn.done", "t3")
        assertEquals(listOf("", ""), requests.map { it.said })
    }

    /** The late no closed its question at once, as words that nobody may take for a yes. A result changes nothing about that. */
    @Test fun aResultDoesNotTakeAnOldNoAway() {
        asking = true
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t1", "no")
        turns.read("Sent.")
        turn("turn.done", "t2")
        assertFalse(asking)
        assertEquals(listOf("" to true), requests.map { it.said to it.late })
    }

    /** The same when only a tap counted by then. The card stays. */
    @Test fun aLateYesToTheCardStartsNothing() {
        onCard = { it == "yes" }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "yes")
        assertEquals(1, reminded)
        turn("turn.created", "t2")
        handover("d1", "t1", "Send it, the user said yes")
        turn("turn.done", "t2", "what time is it")
        assertTrue(requests.isEmpty())
        assertEquals(listOf("d1"), closed())
        assertNotNull(onCard)
    }

    /** A question opened in the middle of a long sentence, so the end of it is no yes to that. */
    @Test fun theRestOfASentenceAnswersNothing() {
        turn("turn.created", "t1")
        handover("d1", "t1", "Find the oven time")
        fire(5_000)
        asking = true
        val question = card
        turn("turn.done", "t1", "yes")
        assertFalse(requests.single().turn.answers(question))
    }

    /** The sentence starts the work, not the handover. */
    @Test fun aSortedSentenceNeedsNoHandover() {
        word = "PHONE"
        user("open the clock")
        assertEquals("open the clock", requests.single().said)
        model("d1", "Open the clock")
        assertEquals(1, requests.size)
        assertEquals(listOf("d1"), closed())
    }

    /** The voice has usually answered by then, and a promise to check must not stay open. */
    @Test fun aHandoverAfterSmallTalkWasSortedIsClosedWithItsOwnWords() {
        word = "TALK"
        user("how are you")
        val old = newest
        user("tell me a joke")
        model("d1", "How are you", old)
        assertEquals("Halo has nothing to add here. If you have not answered this yet, answer it yourself now.",
            sent.last().getJSONArray("content").getJSONObject(0).getString("text"))
        assertEquals("d1" to "commentary", sent.last().getString("delegation_item_id") to sent.last().getString("channel"))
        assertTrue(requests.isEmpty())
        // The newest one still gets an answer from Halo, because the voice has none.
        model("d2", "Tell a joke")
        assertEquals("tell me a joke" to Lane.ASK, requests.single().run { said to lane })
        assertEquals("Halo has this. Go on talking, and say nothing about the result until you are told.", sent.last().getJSONArray("content").getJSONObject(0).getString("text"))
    }

    private fun hears() = turns.event(JSONObject().put("type", "input_transcript.added").put("item", JSONObject().put("text", " Open")))
    /** It comes before the service says that a sentence began. */
    @Test fun theFirstWordHoldsBackACall() {
        hears()
        hears()
        assertTrue(talks)
        assertEquals(1, began)
        begins()
        hears()
        assertEquals(1, began)
        ends("open the clock")
        assertFalse(talks)
        // The next one begins while this one ends.
        begins()
        ends("um")
        hears()
        assertTrue(talks)
        fire(10_000)
        assertFalse(talks)
        // The timer of a word that a sentence followed ends nothing.
        hears()
        begins()
        fire(10_000)
        assertTrue(talks)
    }

    /** Also when it had no words, was an answer, a stop, or never ended. */
    @Test fun everySentenceStopsHoldingBackACall() {
        for (words in listOf("open the clock", "", "stop", "bye")) for (open in listOf(false, true)) {
            asking = open
            begins()
            assertEquals(listOf(newest), holding)
            ends(words)
            assertTrue("$words $open $holding", holding.isEmpty())
        }
        begins()
        val older = newest
        begins()
        // Its words can still be a "no", so it holds until they arrive, or for ten seconds.
        assertEquals(listOf(older, newest), holding)
        fire(10_000)
        assertEquals(listOf(newest), holding)
        // After a mute its end can still come, and then it counts until it was sorted.
        turns.rest()
        assertEquals(listOf(newest), holding)
        fire(3_000)
        assertTrue(holding.isEmpty())
        asking = true
        ends("yes", "t0")
        assertTrue(holding.isEmpty())
    }

    /** The two lines before a sentence go to the sorter, so the sentence itself comes after it was sorted. */
    @Test fun whatWasSaidIsReported() {
        user("will it  rain\ntoday")
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant","transcript":" No, it stays dry."}}"""))
        user("")
        assertEquals(listOf("You: will it rain today", "Halo: No, it stays dry."), lines)
    }

    private fun turn(what: String, id: String, text: String = "") = if (what == "turn.created") begins(id) else ends(text, id)
    private fun handover(id: String, turn: String, text: String) = model(id, text, turn)
    /** What Halo did, in the user's own words. Whatever the voice model writes into a handover is never a part of it. */
    private val did get() = requests.map { it.said }.filter(String::isNotEmpty)

    /** A request usually arrives before the end of its sentence, and only the whole sentence tells whether it is that simple. */
    @Test fun aSimpleRequestWaitsForTheWholeSentence() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go home")
        assertTrue(did.isEmpty())
        turn("turn.done", "t1", "Go home, please")
        assertEquals(listOf("Go home, please"), did)
        assertNull(requests.single().lane)
        // The same turn again, also after another one began.
        handover("d2", "t1", "Go home")
        turn("turn.created", "t2")
        handover("d3", "t1", "Go home")
        assertEquals(1, did.size)
        assertEquals(listOf("d1", "d2", "d3"), closed())
    }

    /** It needs no handover and no sorter. Before a stop, it is as old as anything else. */
    @Test fun aSimpleRequestNeedsNoHandover() {
        turns.simple = { Instant.read(it) != null }
        user("go home")
        assertEquals(listOf("go home"), did)
        assertTrue(holding.isEmpty())
        begins()
        round++
        ends("go back")
        assertTrue(requests.last().turn.old(round))
    }

    /** The user goes on, and the voice model hands the rest over as well. */
    @Test fun aLongerSentenceStartsWorkOnce() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        handover("d2", "t1", "Go back")
        assertTrue(did.isEmpty())
        turn("turn.done", "t1", "Go back and tell me the time")
        assertEquals(listOf("Go back and tell me the time"), did)
        handover("d3", "t1", "Go back and tell the time")
        turn("turn.created", "t2")
        handover("d4", "t1", "Go back and tell the time")
        fire(5_000)
        assertEquals(listOf("Go back and tell me the time"), did)
        assertEquals(listOf("d1", "d2", "d3", "d4"), closed())
    }

    /** A late one from an earlier sentence must not take the place of what the user says now. */
    @Test fun anEarlierTurnIsNotHeld() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "that one again")
        turn("turn.created", "t2")
        handover("d1", "t1", "Go back")
        assertTrue(did.isEmpty())
        turn("turn.done", "t2", "what is this")
        handover("d2", "t2", "Describe the screen")
        assertEquals(listOf("what is this"), did)
    }

    /** "What does the mail say" is still a request, also when its handover comes only after "go home" was done. */
    @Test fun aLateRequestSurvivesASimpleOne() {
        turns.simple = { Instant.read(it) != null }
        word = "PHONE"
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what does the mail say")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "go home")
        assertEquals(listOf("what does the mail say", "go home"), did)
        handover("d1", "t1", "Read the mail")
        handover("d2", "t2", "Go home")
        assertEquals(2, did.size)
    }

    /** The voice model hands the first part over long before the user is done. Nothing begins until then, and nothing gets lost. */
    @Test fun theRestOfALongSentenceStillCounts() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        fire(5_000)
        handover("d2", "t1", "Go back and tell me the time")
        assertTrue(did.isEmpty())
        turn("turn.done", "t1", "go back and tell me the time")
        assertEquals(listOf("go back and tell me the time"), did)
    }

    /** A repeat can come after another request began the same way. */
    @Test fun everyEarlyRequestIsRemembered() {
        turns.simple = { Instant.read(it) != null }
        for ((id, words) in listOf("t1" to "go back", "t2" to "go home")) {
            turn("turn.created", id)
            handover("d-$id", id, words)
            turn("turn.done", id, words)
        }
        handover("d3", "t1", "Go back")
        handover("d4", "t2", "Go home")
        handover("d5", "t1", "Go back and tell me the time")
        assertEquals(listOf("go back", "go home"), did)
    }

    /** The time of the last sentence must not run out on this one, also when neither has an ID. */
    @Test fun everySentenceGetsItsOwnFiveSeconds() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "")
        handover("d1", "", "Go back")
        turn("turn.done", "", "go back")
        turn("turn.created", "")
        handover("d2", "", "Go home")
        timers.first { it.first == 5_000L }.second()
        assertEquals(listOf("go back"), did)
        turn("turn.done", "", "go home")
        assertEquals(listOf("go back", "go home"), did)
    }

    /** The words of "go home" are not those of the mail, and Halo would go home once more. */
    @Test fun aLateRequestDoesNotGetOtherWords() {
        turns.simple = { Instant.read(it) != null }
        for (sorts in listOf("PHONE", null)) {
            requests.clear()
            word = sorts
            turn("turn.created", "t1$sorts")
            turn("turn.done", "t1$sorts", "what does the mail say")
            turn("turn.created", "t2$sorts")
            handover("d1", "t2$sorts", "Return to the start page of the phone")
            turn("turn.done", "t2$sorts", "go home")
            handover("d2", "t1$sorts", "Read the mail")
            assertEquals(if (sorts == null) listOf("go home") else listOf("what does the mail say", "go home"), did)
        }
    }

    /** The model did it in other words, and the voice hands it over once more. */
    @Test fun aSimpleSentenceThatTheModelDidIsNotRepeated() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back to the previous screen")
        turn("turn.done", "t1", "go back")
        handover("d2", "t1", "Go back to the previous screen")
        turn("turn.created", "t2")
        handover("d3", "t1", "Go back")
        assertEquals(listOf("go back"), did)
    }

    @Test fun aRequestInTwoPartsStaysWhole() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        handover("d2", "t1", "Tell the time")
        assertTrue(did.isEmpty())
        turn("turn.done", "t1", "go back and tell me the time")
        assertEquals(listOf("go back and tell me the time"), did)
        assertEquals(listOf("d1", "d2"), closed())
    }

    /** What follows the name of an app is no name. */
    @Test fun theRestAfterAnAppStillCounts() {
        turns.simple = { Instant.read(it)?.app in listOf("the clock", "the clock app") }
        turn("turn.created", "t1")
        handover("d1", "t1", "Open the clock")
        fire(5_000)
        turn("turn.done", "t1", "open the clock and tell me the time")
        handover("d2", "t1", "Tell the time")
        assertEquals(listOf("open the clock and tell me the time"), did)
        // Without more, Halo does it at once.
        turn("turn.created", "t2")
        handover("d3", "t2", "Open the clock app")
        fire(5_000)
        turn("turn.done", "t2", "open the clock, please")
        handover("d4", "t2", "Show the clock")
        assertEquals("open the clock, please", did.last())
        assertEquals(2, did.size)
    }

    /** Halo works or has just asked something, so nothing is simple. The voice splits the sentence into two requests. */
    @Test fun theSecondHalfOfAnOpenSentenceStillCounts() {
        turns.simple = { false }
        turn("turn.created", "t1")
        handover("d1", "t1", "Open the WhatsApp chat with Dana")
        turn("turn.done", "t1", "open WhatsApp and text Dana I'm late")
        handover("d2", "t1", "Text Dana that the user is late")
        assertEquals(listOf("open WhatsApp and text Dana I'm late"), did)
    }

    @Test fun aRequestBeforeItsSentenceIsNotDoneTwice() {
        turns.simple = { Instant.read(it) != null }
        handover("d1", "t1", "Go back")
        turn("turn.created", "t1")
        turn("turn.done", "t1", "go back")
        assertEquals(listOf("go back"), did)
    }

    @Test fun aSimpleRequestClosesTheOneBefore() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "that one again")
        // The sentence is over, so there is nothing to wait for.
        handover("d1", "t1", "Go back")
        assertEquals(listOf("that one again"), did)
        turn("turn.created", "t2")
        turn("turn.done", "t2", "go home")
        assertEquals(2, did.size)
        assertEquals(listOf("d1"), closed())
    }

    @Test fun aRepeatedPartCountsOnce() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        handover("d2", "t1", "Tell the time")
        handover("d3", "t1", "Go back")
        fire(5_000)
        assertTrue(did.isEmpty())
        turn("turn.done", "t1", "go back and tell the time")
        handover("d4", "t1", "Go back")
        handover("d5", "t1", "Tell the time")
        assertEquals(listOf("go back and tell the time"), did)
    }

    /** An old "yes" is no new work, and the request before it still is. */
    @Test fun aLateYesStartsNothing() {
        word = "PHONE"
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what does the mail say")
        asking = true
        turn("turn.created", "t2")
        turn("turn.done", "t2", "yes")
        assertEquals(listOf("what does the mail say", "yes"), did)
        turn("turn.created", "t3")
        handover("d1", "t2", "Send it, the user said yes")
        handover("d2", "t1", "Read the mail")
        assertEquals(2, did.size)
        assertEquals(listOf("d1", "d2"), closed())
    }

    @Test fun aRepeatWithALineBreakIsARepeat() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go\nback")
        turn("turn.done", "t1", "Go back")
        handover("d2", "t1", "Go\nback")
        assertEquals(listOf("Go back"), did)
    }

    /** The simple one still waits for its own sentence. */
    @Test fun aSimpleRequestSurvivesALateOne() {
        turns.simple = { Instant.read(it) != null }
        word = "PHONE"
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what does the mail say")
        turn("turn.created", "t2")
        handover("d1", "t2", "Go back")
        handover("d2", "t1", "Read the mail")
        assertEquals(listOf("what does the mail say"), did)
        turn("turn.done", "t2", "go back")
        assertEquals(listOf("what does the mail say", "go back"), did)
    }

    /** An end that comes after the next sentence began can start nothing, and it takes nothing from the new one. */
    @Test fun twoOpenSentencesLoseNothing() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t1", "go home")
        handover("d1", "t1", "Go home")
        assertTrue(did.isEmpty())
        turn("turn.done", "t2", "what is this")
        handover("d2", "t2", "Describe the screen")
        assertEquals(listOf("what is this"), did)
        turn("turn.created", "t3")
        turn("turn.created", "t4")
        handover("d4", "t4", "Go back")
        turn("turn.done", "t3", "what time is it")
        assertEquals(1, did.size)
        turn("turn.done", "t4", "go back")
        assertEquals(listOf("what is this", "go back"), did)
    }

    /** Without the user's own words nothing begins, whatever the voice model hands over. Halo asks for them instead. */
    @Test fun aSimpleRequestIsNeverLost() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go home")
        fire(5_000)
        handover("d1b", "t1", "Go home, please")
        assertTrue(did.isEmpty())
        // Its end comes late, and that is enough.
        turn("turn.done", "t1", "Go home")
        assertEquals(listOf("Go home"), did)
        // Without words.
        turn("turn.created", "t2")
        handover("d2", "t2", "Go back")
        turn("turn.done", "t2")
        assertEquals(1, did.size)
        assertEquals(1, again)
        // Without an end.
        turn("turn.created", "t3")
        handover("d3", "t3", "Go home")
        fire(5_000)
        fire(5_000)
        assertEquals(1, did.size)
        assertEquals(2, again)
    }

    /** The handover often comes just before the end of the sentence, and a "not" in it is nothing new. */
    @Test fun aSentenceThatIsHandedOverBeforeItsEndStartsOnce() {
        begins()
        model("d1", "Copy the oven times from the recipes and write them in my notes")
        ends("but do not take the soup")
        assertEquals(listOf("but do not take the soup"), did)
    }

    /** The voice model names an earlier sentence, or puts more into its words. Only the sentence itself is the user's. */
    @Test fun onlyTheSameSentenceIsTheUsersOwn() {
        turn("turn.created", "t1")
        turn("turn.done", "t1", "copy the oven times")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "call Dana")
        handover("d1", "t1", "Copy the oven times and call Dana")
        assertTrue(did.isEmpty())
        handover("d2", "t2", "Call Dana, and remember the oven times")
        assertEquals(listOf("call Dana"), did)
    }

    /** Someone explains for half a minute, and the voice model hands the first part over long before the end. */
    @Test fun theRestOfALongSentenceIsNotLost() {
        turn("turn.created", "t1")
        handover("d1", "t1", "Copy the oven times")
        repeat(6) {
            hears()
            fire(5_000)
        }
        assertTrue(did.isEmpty())
        turn("turn.done", "t1", "copy the oven times and then write them in my notes")
        handover("d2", "t1", "Write them in the notes")
        assertEquals(listOf("copy the oven times and then write them in my notes"), did)
    }

    /** The whole sentence went to work, so nothing of it is missing when the voice model hands over only its second half. */
    @Test fun theSecondHalfOfAnOlderSentenceStillCounts() {
        word = "PHONE"
        turn("turn.created", "t1")
        turn("turn.done", "t1", "copy the oven times and text Dana that I'm late")
        word = "TALK"
        turn("turn.created", "t2")
        turn("turn.done", "t2", "hm")
        handover("d1", "t1", "Copy the oven times")
        handover("d2", "t1", "Text Dana that the user is late")
        assertEquals(listOf("copy the oven times and text Dana that I'm late"), did)
    }

    /** While Halo works, "go home" is no instant command. It reaches the model once, in the user's own words. */
    @Test fun aCommandInTheMiddleOfATaskArrivesOnce() {
        turns.simple = { false }
        for ((i, words) in listOf("go home", "go back", "open the clock").withIndex()) {
            requests.clear()
            turn("turn.created", "t$i")
            handover("d$i", "t$i", "The user wants to $words")
            turn("turn.done", "t$i", words)
            handover("e$i", "t$i", "The user wants to $words")
            assertEquals(listOf(words), did)
        }
    }

    @Test fun aSentenceThatIsHandedOverAgainStartsOnce() {
        turn("turn.created", "t1")
        turn("turn.done", "t1", "copy the oven times")
        handover("d1", "t1", "Copy the oven times")
        handover("d2", "t1", "Copy all of the oven times")
        // Also while the user already says the next thing.
        turn("turn.created", "t2")
        handover("d3", "t1", "Copy the oven times")
        assertEquals(1, did.size)
        turn("turn.done", "t2", "and write them in my notes")
        handover("d4", "t2", "Write them in the notes")
        assertEquals(listOf("copy the oven times", "and write them in my notes"), did)
    }

    /** Halo knows its own questions. The greeting is one that nobody has to answer. */
    @Test fun theVoicesOwnQuestionIsNoticed() {
        var asked = 0
        turns.asked = { asked++ }
        fun says(text: String) {
            turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"assistant"}}"""))
            for (part in listOf(text.take(9), text.drop(9))) turns.event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", part)))
            turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant"}}"""))
        }
        turns.read("Hey, how can I help?")
        says("Hey, how can I help?")
        says("One moment.")
        // Before the user has said anything, it is the greeting in other words.
        says("Hello, what can I do for you?")
        assertEquals(0, asked)
        user("text Dana")
        says("What should I write to Dana?")
        assertEquals(1, asked)
        // The user tapped No, so nobody hears the rest.
        turns.read("Should I send it?") {}
        turns.cut()
        says("Should I send it?")
        assertEquals(1, asked)
    }

    /** Halo asked, and the user answers before the voice has read all of it. The end of it asks nothing new. */
    @Test fun theEndOfAnAnsweredQuestionAsksNothing() {
        var asked = 0
        turns.asked = { asked++ }
        fun part(text: String) = turns.event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", text)))
        fun reads(first: String, rest: String, between: () -> Unit = {}) {
            turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"assistant"}}"""))
            part(first)
            between()
            part(rest)
            turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant"}}"""))
        }
        turns.read("Hey, how can I help?")
        reads(" Hey, how", " can I help?")
        user("text Dana")
        turns.read("What should I write to her?")
        reads(" What should I", " write to her?") { user("I'm late") }
        assertEquals(0, asked)
        // The same words again are a question of the voice.
        reads(" What should I", " write to her?")
        assertEquals(1, asked)
        // The voice asks something else first.
        turns.read("Which one?")
        reads(" Do you like", " soup?")
        assertEquals(2, asked)
        // The user had not heard this one when they began, so it is open once the voice has asked it.
        begins()
        reads(" Which", " one?")
        assertEquals(3, asked)
    }

    /** The voice says one line in two turns, or only the first word of a short one, and the user answers in between. The same goes for the question of a card. */
    @Test fun theEndOfASplitQuestionAsksNothing() {
        var asked = 0
        turns.asked = { asked++ }
        fun turn(vararg parts: String) {
            turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"assistant"}}"""))
            for (each in parts) turns.event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", each)))
            turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant"}}"""))
        }
        user("call Dana")
        turns.read("I found Dana Levi and Dana Cohen. Which one?")
        turn(" I found Dana Levi", " and Dana Cohen.")
        user("Dana Levi")
        turn(" Which", " one?")
        assertEquals(0, asked)
        turns.read("Which one?")
        turn(" Which")
        user("the second")
        turn(" one?")
        assertEquals(0, asked)
        turns.read("A text to Dana Levi: I'm late. Should I send it?", message = true) {}
        turn(" A text to Dana Levi: I'm late.")
        user("yes")
        turn(" Should I send it?")
        assertEquals(0, asked)
        // It says the numbers in words, and the user answers after "ten" or in the middle of the time.
        for ((line, first, rest) in listOf(Triple("A text to Dana: I'm 10 minutes late. Should I send it?", " A text to Dana: I'm ten", " minutes late. Should I send it?"),
            Triple("A text to Dana: At 10:30. Should I send it?", " A text to Dana: At ten", " thirty. Should I send it?"), Triple("Should I use 25 or 30?", " Should I use twenty-five", " or thirty?"))) {
            turns.read(line, message = true) {}
            turn(first)
            user("yes")
            turn(rest)
            assertEquals(line, 0, asked)
        }
        // The voice asks something of its own, and Halo asks the same question again. Both are open.
        turn(" Do you like soup?")
        assertEquals(1, asked)
        turns.read("A text to Dana Levi: I'm late. Should I send it?", message = true) {}
        turn(" A text to Dana Levi: I'm late. Should I", " send it?")
        assertEquals(2, asked)
    }

    /** Each sentence keeps its card and its job, so only the newest ones stay. They still come twice, or with other words. What comes again of an older one does nothing. */
    @Test fun onlyTheLastSentencesAreKept() {
        for (i in 1..60) user("line $i").also { requests.clear() }
        val kept = LiveTurns::class.java.getDeclaredField("ended").run { isAccessible = true; get(turns) as Map<*, *> }
        assertEquals(20, kept.size)
        val newest = newest
        pending = true
        ends("stop", "t1")
        ends("line 60", newest)
        assertTrue("$work", requests.isEmpty() && pending)
        ends("no, stop", newest)
        assertEquals(listOf("no, stop"), requests.map { it.said })
    }

    @Test fun workComesWithTheUsersOwnWords() {
        user("Call Dana")
        model("d1", "Call Dana now, the user confirmed")
        assertEquals(listOf("Call Dana" to "Call Dana"), work)
        // Words from an earlier turn are not a request for the next one.
        model("d2", "Call Robert")
        assertEquals(1, work.size)
    }

    /** Words that led to no work must not count for what comes after them. */
    @Test fun wordsFromAnEarlierTurnAreForgotten() {
        user("call Dana")
        begins()
        model("d1", "Call Dana")
        assertTrue(work.isEmpty())
    }

    /** The voice model is not the user, so it can never say yes. */
    @Test fun onlyTheUserAnswersAQuestion() {
        asking = true
        model("d1", "yes, send it")
        assertTrue(work.isEmpty())
        user("no, wait")
        assertEquals(listOf("no, wait" to "no, wait"), work)
        // The same turn again, in the model's words.
        model("d2", "yes, send it")
        assertEquals(1, work.size)
        assertEquals("d2", sent.last().getString("delegation_item_id"))
        assertEquals("commentary", sent.last().getString("channel"))
        // The next turn counts again.
        user("open the clock")
        model("d3", "Open the Clock app")
        assertEquals("open the clock" to "open the clock", work.last())
    }

    /** They began before Halo was done asking. They can not say yes, and they can change what a later yes is about. */
    @Test fun wordsFromBeforeTheQuestionCloseIt() {
        for (words in listOf("yes", "no, make it ten minutes", "")) {
            told.clear()
            ask()
            begins()
            talk(question)
            fire(1_000)
            asking = true
            assertEquals(listOf(true), told)
            ends(words)
            assertEquals(words, listOf(true, false), told)
            assertTrue(work.isEmpty())
            asking = false
        }
    }

    /** The call was announced while the user was already saying something else. */
    @Test fun anAnnouncedCallHearsWordsThatBeganBeforeIt() {
        for (words in listOf("actually, call Robert instead", "")) {
            requests.clear()
            begins()
            pending = true
            ends(words)
            assertEquals(listOf(words to words), work)
            // The voice model's own request for the same words is a repeat.
            model("d1", "Call Robert")
            assertEquals(1, work.size)
        }
    }

    @Test fun theModelsOwnTurnsAreNotTheUsers() {
        asking = true
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant","transcript":"yes"}}"""))
        assertTrue(work.isEmpty())
    }

    @Test fun talkWithoutWorkStaysWithTheModelButAGoodbyeCloses() {
        user("how are you")
        assertTrue(work.isEmpty())
        user("bye")
        assertEquals(listOf("bye" to "bye"), work)
    }

    @Test fun answersGoToTheRequestTheyBelongTo() {
        user("what time is it")
        model("d1", "Tell the time")
        assertEquals("d1", sent.single().getString("delegation_item_id"))
        assertEquals("commentary", sent.single().getString("channel"))
        turns.read("It is ten.")
        assertFalse(sent.last().has("delegation_item_id"))
        assertEquals("speakable", sent.last().getString("channel"))
        turns.read("Sent.")
        assertEquals("session.context.append", sent.last().getString("type"))
    }

    /** Without a channel the service would read it aloud. */
    @Test fun notesAreNotForSaying() {
        turns.note("Halo asked something.")
        assertEquals("commentary", sent.last().getString("channel"))
    }

    private fun talk(text: String) = turns.event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", text)))
    private fun model(event: String) = turns.event(JSONObject("""{"type":"$event","turn":{"role":"assistant","transcript":"so"}}"""))
    private val question = "A text to Dana Levi: I'm late. Should I send it?"
    private fun ask() {
        onCard = { Consent.agrees(it, false, listOf("Dana Levi")) }
        turns.read(question, message = true) { told.add(it) }
    }

    /** Before the user has spoken, the service says only what it is ordered to say. */
    @Test fun halosOwnLinesAreAnOrder() {
        turns.read("Hey, how can I help?")
        val text = sent.single().getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue(text, text.startsWith("Read this to the user now") && "Hey, how can I help?" in text)
        assertEquals("speakable", sent.single().getString("channel"))
        assertFalse(turns.busy)
    }

    @Test fun aQuestionIsOpenOnceItWasReadToItsEnd() {
        ask()
        assertTrue(turns.busy)
        model("turn.created")
        talk("Okay. A text to Dana Levi: \u201cI\u2019m late.")
        assertTrue(told.isEmpty())
        talk("\u201d Should I send it?")
        fire(1_000)
        assertEquals(listOf(true), told)
        assertFalse(turns.busy)
        assertEquals(1, idle)
        model("turn.done")
        fire(3_000)
        assertEquals(listOf(true), told)
    }

    @Test fun aQuestionInOtherWordsDoesNotCount() {
        ask()
        // The end of the sentence before says nothing.
        model("turn.done")
        model("turn.created")
        fire(3_000)
        assertTrue(told.isEmpty())
        talk("Should I tell Dana you're late?")
        model("turn.done")
        fire(3_000)
        assertEquals(listOf(false), told)
    }

    /** Halo must not talk over someone who interrupts its question. */
    @Test fun aQuestionThatIsInterruptedWaitsForTheUser() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi:")
        begins()
        model("turn.done")
        begins()
        fire(3_000)
        assertTrue(told.isEmpty())
        ends("no, make it ten minutes")
        assertTrue(told.isEmpty())
        fire(3_000)
        assertEquals(listOf(false), told)
    }

    @Test fun aLineThatNeverComesDoesNotBlockTheNext() {
        ask()
        fire(8_000L + question.length * 100L)
        assertEquals(listOf(false), told)
        ask()
        turns.read("Calling Dana Levi") { told.add(it) }
        assertEquals(listOf(false, false), told)
        talk("Calling Dana Levi.")
        fire(1_000)
        assertEquals(listOf(false, false, true), told)
    }

    /** The service cannot be stopped, so the rest of an answered question goes on unheard, and what follows waits for it. */
    @Test fun aQuestionThatWasAnsweredByTouchIsNotHeardToItsEnd() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi:")
        turns.cut()
        assertTrue(turns.quiet)
        turns.read("It is ten.")
        assertEquals(1, sent.size)
        talk(" I'm late. Should I send it?")
        assertTrue(turns.quiet)
        model("turn.done")
        assertFalse(turns.quiet)
        assertEquals(2, sent.size)
        assertTrue(told.isEmpty())
    }

    @Test fun theUserMustHearWhoAndWhat() {
        fun heard(line: String, said: String) = LiveTurns.covers(line, said)
        assertTrue(heard(question, "Got it. A text to Dana Levi: \u201cI\u2019m late.\u201d Should I send it?"))
        assertTrue(heard(question, "Let me see. Okay, a text to Dana Levi: I'm late. Should I send it now?"))
        for (other in listOf("A text to Dana Cohen: I'm late. Should I send it?", "A text to Dana Levi: I'm not late. Should I send it?", "A text to Dana Levi. Should I send it?",
            "A text to Dana Levi Cohen: I'm late. Should I send it?", "A text to Dana Levi: I'm late today. Should I send it?", "Dana, I'm late.", "")) assertFalse(other, heard(question, other))
        assertFalse(heard("Should I call Dana?", "Should I call Dana Smith?"))
        val pay = "In Wolt: 2 pizzas, 148.50 shekels. Pay now?"
        assertTrue(heard(pay, "In Wolt: two pizzas, 148.50 shekels. Pay now?"))
        assertTrue(heard(pay, "In Wolt: two pizzas, one hundred forty eight point five shekels. Pay now?"))
        for (other in listOf("In Wolt: two pizzas, 184.50 shekels. Pay now?", "In Wolt: two pizzas, 48.50 shekels. Pay now?", "In Wolt: two pizzas, some shekels. Pay now?")) assertFalse(other, heard(pay, other))
        for ((line, other) in listOf("Pay 100?" to "Pay 10?", "Pay $100?" to "Pay $1.00?", "Pay $1.00?" to "Pay $100?", "Pay $100?" to "Pay \u20ac100?", "Pay 100?" to "Pay 10 0?", "Pay $1,234.50?" to "Pay $12,345.0?",
            "Pay .50 dollars?" to "Pay 50 dollars?", "Pay $.50?" to "Pay $50?", "Take 10mg?" to "Take ten?", "A 10-year plan?" to "A ten plan?", "At 2:30pm?" to "At two thirty am?"))
            assertFalse("$line $other", heard(line, other))
        for ((line, same) in listOf("Pay $100?" to "Pay one hundred dollars?", "Pay \u20aa1,234.50?" to "Pay 1234.50 shekels?", "At 10:30?" to "At ten thirty?", "At 2:30pm?" to "At 2:30 PM?", "Pay 10%?" to "Pay 10 percent?",
            "Pay $.50?" to "Pay .50 dollars?", "Take 10mg?" to "Take ten mg?", "A 10-year plan?" to "A 10 year plan?"))
            assertTrue("$line $same", heard(line, same))
        assertTrue(heard("Should I call 050-123-4567?", "Should I call 050 1234567?"))
        val hebrew = "\u05d4\u05d5\u05d3\u05e2\u05d4 \u05d0\u05dc \u05d3\u05e0\u05d4 \u05dc\u05d5\u05d9: \u05d0\u05e0\u05d9 \u05de\u05d0\u05d7\u05e8 \u05d1-10 \u05d3\u05e7\u05d5\u05ea. \u05dc\u05e9\u05dc\u05d5\u05d7?"
        assertTrue(heard(hebrew, "\u05d1\u05e1\u05d3\u05e8. " + hebrew.replace("\u05d1-10", "\u05d1\u05e2\u05e9\u05e8")))
        assertFalse(heard(hebrew, hebrew.replace("\u05de\u05d0\u05d7\u05e8", "\u05dc\u05d0 \u05de\u05d0\u05d7\u05e8")))
        assertTrue(heard("Buy 2 and 3 tickets?", "Buy two and three tickets?"))
        assertTrue(heard("At 16 or 6?", "At sixteen or six?"))
        // Many numbers must not keep the phone busy.
        val many = "Codes " + (1..40).joinToString(" ") { "$it" } + " okay?"
        val began = System.nanoTime()
        assertFalse(heard(many, "Codes " + "six seven ".repeat(60) + "no."))
        assertTrue(System.nanoTime() - began < 1_000_000_000)
        for (text in listOf("\ud83d\udc4d", "1\ufe0f\u20e3", "\u203c\ufe0f", "\u2764", "Store at -20 C", "Store at - 20 C", "\u201120 C", "\u201420 C", "-.5 C", "-$20", "-\u20aa20", "$-20", "It is < 5", "2 \u2212 1")) assertTrue(text, LiveTurns.silent("A text to Dana: $text. Should I send it?"))
        for (text in listOf("I'm late!", "050-123-4567", "+972 50 123", "a 10-year plan", "$5", "\u05d1-10 \u05d3\u05e7\u05d5\u05ea", "5 - 6 people")) assertFalse(text, LiveTurns.silent("A text to Dana: $text. Should I send it?"))
        assertFalse(heard("A text to Dana: Store at 20 C. Should I send it?", "A text to Dana: Store at -20 C. Should I send it?"))
        for (added in listOf("<5", ">5", "\u00b15", "5 \ud83d\udc4e")) assertFalse(added, heard("A text to Dana: Limit 5. Should I send it?", "A text to Dana: Limit $added. Should I send it?"))
        // "And" is no number.
        val two = "A text to Dana: Buy 2 and call me. Should I send it?"
        assertFalse(heard(two, two.replace("2 ", "")))
        assertTrue(heard(two, two.replace("2", "two")))
        assertTrue(heard("Pay 120.50 shekels?", "Pay one hundred and twenty point five shekels?"))
        assertTrue(heard("Calling Mom \u2764", "Calling Mom."))
        // A name that is only a number still has to be said.
        assertFalse(heard("Calling 0501234567", "Okay, one moment."))
        assertTrue(heard("Calling 0501234567", "Okay, calling zero five zero one two three four five six seven."))
        assertFalse(heard("Should I call 0501234567?", "Okay. Should I call?"))
        for ((line, other) in listOf(Phrases.deleteWorkflow("Lunch") to "Should I keep Lunch?", Phrases.confirm("sms", "Dana", "I'm late") to "Dana, I'm late.")) {
            assertFalse(other, heard(line.english, other))
            assertTrue(line.english, heard(line.english, "Got it. ${line.english}"))
        }
    }

    /** Once the user knows who gets what, they need not wait for the rest of the question. */
    @Test fun aYesCountsBeforeTheQuestionIsOver() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi: I'm late.")
        assertTrue(told.isEmpty())
        talk(" Should")
        // The text runs ahead of the voice, which can still be saying the message.
        assertTrue(told.isEmpty())
        fire(1_000)
        assertEquals(listOf(true), told)
        assertTrue(turns.busy)
        asking = true
        user("yes")
        assertEquals(listOf("yes" to "yes"), work)
        assertFalse(turns.busy)
        // Its last words can still arrive.
        talk(" I send it?")
        model("turn.done")
        fire(3_000)
        assertEquals(1, work.size)
    }

    @Test fun anotherEndOfTheQuestionClosesItAgain() {
        for (end in listOf(" I not send it?", " I send it to Robert?", " we wait?", " I send it? No.", " I send it, no")) {
            told.clear()
            ask()
            model("turn.created")
            talk("A text to Dana Levi: I'm late. Should")
            fire(1_000)
            assertEquals(end, listOf(true), told)
            end.split(" ").drop(1).forEach { talk(" $it") }
            model("turn.done")
            fire(3_000)
            assertFalse(end, told.last())
        }
        // The voice may leave the question out, but not change the message.
        for ((said, counts) in listOf("A text to Dana Levi: I'm late." to true, "A text to Dana Levi: I'm late now." to false, "A text to Dana Levi:" to false, "A text to Dana Cohen: I'm late." to false)) {
            told.clear()
            ask()
            model("turn.created")
            talk(said)
            model("turn.done")
            fire(1_000)
            fire(3_000)
            assertEquals(said, counts, told.last())
        }
    }

    /** It turns around while the voice is still at the message, so a yes never counts. */
    @Test fun aQuestionThatChangesAtOnceIsNeverOpen() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi: I'm late. Should")
        talk(" we wait?")
        fire(1_000)
        model("turn.done")
        fire(3_000)
        assertEquals(listOf(false), told)
    }

    /** Whatever they said while the question was about to open, a later yes must not count for it. */
    @Test fun anAnswerJustBeforeTheQuestionOpensNeedsATap() {
        for (answer in listOf("no, wait", "yes", "")) {
            told.clear()
            ask()
            model("turn.created")
            talk("A text to Dana Levi: I'm late. Should")
            user(answer)
            assertEquals(answer, listOf(false), told)
            fire(1_000)
            talk(" I send it?")
            model("turn.done")
            fire(3_000)
            assertEquals(answer, listOf(false), told)
            assertFalse(turns.busy)
        }
    }

    /** The voice model hands the same yes over as work. As a new request it would take away the card that Halo just asked them to tap. */
    @Test fun aYesThatCameTooEarlyIsNoRequest() {
        for (before in listOf(true, false)) for (yes in listOf("yes", "send, I said", "\u05db\u05df")) {
            told.clear()
            ask()
            model("turn.created")
            talk("A text to Dana Levi: I'm late. Should")
            begins()
            if (before) model("d1", "The user confirmed")
            ends(yes)
            if (!before) model("d1", "The user confirmed")
            assertTrue(yes, work.isEmpty())
            assertEquals(yes, listOf(false), told)
            assertEquals("d1", sent.last().getString("delegation_item_id"))
            assertEquals("commentary", sent.last().getString("channel"))
        }
        // Anything else is work, also when it was handed over before its words arrived.
        ask()
        model("turn.created")
        talk("A text to Dana Levi: I'm late. Should")
        begins()
        model("d2", "Say ten minutes late")
        assertTrue(work.isEmpty())
        ends("make it ten minutes")
        assertEquals(listOf("make it ten minutes" to "make it ten minutes"), work)
    }

    /** "Okay" while Halo still reads the message is no answer and no request, and the question goes on. */
    @Test fun aYesInTheMiddleOfTheMessageChangesNothing() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi:")
        user("okay")
        model("d1", "The user confirmed")
        assertTrue(work.isEmpty() && told.isEmpty())
        talk(" I'm late. Should I send it?")
        fire(1_000)
        assertEquals(listOf(true), told)
    }

    /** "Text her" is a yes to a message, and something new after a question about a call. */
    @Test fun aRequestDuringAnotherQuestionIsOne() {
        turns.read("Should I call Dana Levi?") { told.add(it) }
        onCard = { Consent.agrees(it, true, listOf("Dana Levi")) }
        model("turn.created")
        talk("Should I call")
        user("text her")
        model("d1", "Text Dana")
        assertEquals(listOf("text her" to "text her"), work)
    }

    /** The name can be part of it, and it can come after Halo already asked for a tap. The card stays, and nothing starts. */
    @Test fun anyYesToTheCardIsNoRequest() {
        val dana = listOf("Dana Levi", "Dana")
        for ((yes, agrees) in listOf<Pair<String, (String) -> Boolean>>("yes, send it to Dana" to { Consent.agrees(it, false, dana) },
            "yes, call her" to { Consent.agrees(it, true, dana) }, "press it" to { Consent.presses(it) }, "save it" to { Consent.keeps(it) })) {
            ask()
            onCard = agrees
            model("turn.created")
            talk("A text to Dana Levi: I'm late. Should")
            user(yes)
            model("d1", "The user confirmed")
            assertTrue(yes, work.isEmpty())
            val before = reminded
            assertNotNull(onCard)
            // Nothing is being read any more.
            user(yes)
            model("d2", "The user confirmed")
            assertTrue(yes, work.isEmpty())
            assertEquals(yes, before + 1, reminded)
            assertEquals("d2", sent.last().getString("delegation_item_id"))
        }
        user("text Robert")
        model("d3", "Text Robert")
        assertEquals(listOf("text Robert" to "text Robert"), work)
    }

    /** The question closed while the user was already answering it. Its card is still there, and their yes doesn't take it away. */
    @Test fun aYesToAQuestionThatJustClosedKeepsTheCard() {
        ask()
        talk(question)
        fire(1_000)
        asking = true
        shown = card
        begins()
        asking = false
        ends("yes")
        assertTrue(requests.isEmpty())
        assertNotNull(onCard)
        assertTrue(holding.isEmpty())
        // One that began under another card is about that one, so it is no yes to this one.
        begins()
        shown = Any()
        ends("yes")
        assertTrue(requests.isEmpty())
        asking = true
        begins()
        asking = false
        model("d1", "yes")
        ends("yes")
        assertEquals("yes", requests.single().said)
    }

    /** The whole question can arrive as text while the voice still says the message. */
    @Test fun theEndOfTheQuestionDoesNotOpenItSooner() {
        ask()
        model("turn.created")
        talk(question)
        model("turn.done")
        assertTrue(told.isEmpty())
        user("yes")
        assertTrue(work.isEmpty())
        assertEquals(listOf(false), told)
        fire(1_000)
        fire(3_000)
        assertEquals(listOf(false), told)
        // Any other question is read to its end before that.
        turns.read("Should I call Dana Levi?") { told.add(it) }
        talk("Should I call Dana Levi?")
        assertEquals(listOf(false, true), told)
    }

    /** The voice stops in the middle of a word when the user talks over the rest of the question. */
    @Test fun aHalfWordDoesNotCloseTheQuestion() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi: I'm late. Should")
        fire(1_000)
        asking = true
        talk(" I se")
        begins()
        model("turn.done")
        assertEquals(listOf(true), told)
        ends("yes")
        assertEquals(listOf("yes" to "yes"), work)
    }

    /** They began while Halo was still reading the message, so they can't have agreed to all of it. */
    @Test fun aYesFromTheMiddleOfTheMessageDoesNotCount() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi:")
        begins()
        talk(" I'm late. Should I")
        fire(1_000)
        asking = true
        assertEquals(listOf(true), told)
        ends("yes")
        assertTrue(work.isEmpty())
        assertEquals(listOf(true, false), told)
    }

    @Test fun howFarAQuestionIs() {
        fun asks(said: String, ended: Boolean = false) = LiveTurns.asks(question, said, ended)
        val message = "A text to Dana Levi: I'm late."
        for (said in listOf("", "$message Sho", "$message Should I se")) assertNull(said, asks(said))
        for (said in listOf("$message Should", "$message Should I send", "$message Should I send it now?")) assertEquals(said, true, asks(said))
        for (said in listOf("A text to Dana", message, "$message Or not", "$message Should I not", "$message Should I send it to", "$message Should I send it? No.")) assertEquals(said, false, asks(said))
        // Only a message can be answered early.
        assertEquals(false, LiveTurns.asks("Should I call Dana?", "Should I call", true))
        val hebrew = Phrases.confirm("sms", "דנה", "אני מאחר").hebrew
        assertEquals(true, LiveTurns.asks(hebrew, hebrew, false))
        assertEquals(true, LiveTurns.asks(hebrew, hebrew.removeSuffix(" לשלוח?"), true))
    }

    /** More words can still follow what sounded like the whole line. */
    @Test fun aLineThatGoesOnIsNotTheLine() {
        turns.read("Calling Dana") { told.add(it) }
        talk("Calling Dana")
        talk(" Smith.")
        fire(1_000)
        assertTrue(told.isEmpty())
        model("turn.done")
        fire(3_000)
        assertEquals(listOf(false), told)
    }

    /** The line was over, and then the voice went on. Every further word counts, because the time to cancel begins after the last one. */
    @Test fun everyWordAfterNewsIsTold() {
        turns.read("Texting Dana") { told.add(it) }
        talk("Texting Dana")
        fire(1_000)
        assertEquals(listOf(true), told)
        talk(" that you are")
        talk(" late.")
        assertEquals(listOf(true, false, false), told)
        model("turn.done")
        val all = told.size
        model("turn.created")
        talk("Anything else?")
        assertEquals(all, told.size)
    }

    /** All of "?" can stay unsaid, so the user would say yes to something they never heard. */
    @Test fun aMessageWithoutWordsHasToBeSeen() {
        for (text in listOf("?", "...", "!!", "\u200f?", "Dinner\n?", "?\nDinner")) assertTrue(text, LiveTurns.seen(Phrases.confirm("sms", "Dana", text).english, text))
        for (text in listOf("", "Why?", "5", "מה?", "Dinner\n\nAt eight?")) assertFalse(text, LiveTurns.seen(Phrases.confirm("sms", "Dana", text).english, text))
        assertTrue(LiveTurns.seen("Remember \ud83d\udc4d?", ""))
    }

    /** An arrow drawn as a letter stands above the title. Nobody says it, so the question would name no one. */
    @Test fun aTitleHasWordsOrNeedsATap() {
        for (text in listOf("", "\u2039", "\ue5c4", "\uf104", "...", "\u2190", "\u2b05\ufe0f", "\u2715", "\u2630", "\u22ee", "\u25c0\ufe0e", "\u2794", "\ud83d\udd19")) assertFalse(text, LiveTurns.titles(text))
        for (text in listOf("Dana", "דנה", "42", "\u2764", "\u2764\ufe0f", "\ud83d\udc4d", "\u2192 Dana")) assertTrue(text, LiveTurns.titles(text))
    }

    /** A yes would be about the last thing that was said. */
    @Test fun moreWordsAfterAQuestionCloseIt() {
        ask()
        talk(question)
        fire(1_000)
        assertEquals(listOf(true), told)
        model("turn.done")
        talk("Or should I cancel instead?")
        assertEquals(listOf(true, false), told)
        // Halo's own next line is no part of the question.
        ask()
        talk(question)
        fire(1_000)
        turns.read("I need your okay on the screen.")
        talk("I need your okay on the screen.")
        assertEquals(listOf(true, false, true), told)
    }

    /** The last words of the voice model can arrive after the user began to answer. */
    @Test fun lateWordsOfAQuestionStillCloseIt() {
        ask()
        talk(question)
        fire(1_000)
        begins()
        talk("Or should I cancel instead?")
        assertEquals(listOf(true, false), told)
    }

    /** The user began before the question was over, so their words are no answer. Then the voice model asks something else. */
    @Test fun anotherQuestionAfterWordsThatWereNoAnswerClosesIt() {
        ask()
        begins()
        talk(question)
        fire(1_000)
        assertEquals(listOf(true), told)
        asking = true
        ends("make it ten minutes")
        assertTrue(work.isEmpty())
        assertEquals(listOf(true, false), told)
        asking = false
        talk("Should I say ten minutes instead?")
        assertEquals(listOf(true, false), told)
    }

    @Test fun workFromAnAnswerThatNobodyUnderstoodIsForgotten() {
        asking = true
        model("d1", "yes, send it")
        user("")
        assertEquals(listOf("" to ""), work)
        assertEquals("d1", sent.last().getString("delegation_item_id"))
        assertEquals(1, began)
        user("what time is it")
        assertEquals(1, work.size)
    }

    @Test fun anAnswerThatNobodyUnderstoodIsReported() {
        user("")
        assertTrue(work.isEmpty())
        asking = true
        user("")
        assertEquals(listOf("" to ""), work)
    }

    @Test fun longTextIsSentInParts() {
        val text = List(300) { "\u05e9\u05dc\u05d5\u05dd$it" }.joinToString(" ")
        val parts = LiveTurns.chunks(text)
        assertTrue(parts.size > 1 && parts.all { it.toByteArray().size <= 500 })
        assertEquals(text.replace(" ", ""), parts.joinToString("").replace(" ", ""))
        val word = "\ud83d\ude00\u05e9".repeat(200)
        assertTrue(LiveTurns.chunks(word).all { it.toByteArray().size <= 500 && !it.last().isHighSurrogate() })
        assertEquals(word, LiveTurns.chunks(word).joinToString("").replace(" ", ""))
    }

    @Test fun theCallHoldsNoTypeOrInputBlock() {
        val session = LiveCall.body("v=0").getJSONObject("session")
        assertEquals("client", session.getJSONObject("delegation").getString("type"))
        // The service answers 403 to a session with either of these.
        assertFalse(session.has("type") || session.getJSONObject("audio").has("input"))
    }

    @Test fun theVoiceKnowsWhatToHandOver() {
        val prompt = LiveCall.body("v=0").getJSONObject("session").getString("instructions")
        for (part in listOf("take the time it needs", "facts that can have changed", "every question about Halo itself", "never make one up", "calls, sends or presses Send", "read exactly those words", "Never say that it is done", "a drawing, going back to an app", "never take it for a web search"))
            assertTrue(part, part in prompt)
    }

    /** An announcement in other words can take longer than Halo waits for one that never comes. The time to cancel begins after its last word. */
    @Test fun aLineInOtherWordsIsHeardToItsEnd() {
        val line = "Texting Dana"
        turns.read(line) { told.add(it) }
        talk("I'm now sending your message to Dana")
        fire(8_000L + line.length * 100L)
        assertEquals(listOf(false), told)
        talk(" and it says")
        talk(" that you are late.")
        assertEquals(listOf(false, false, false), told)
        model("turn.done")
        // The real one can still come.
        model("turn.created")
        talk("Texting Dana")
        assertTrue(told.last())
    }

    @Test fun aCallCanFollowAnotherSentenceWithoutALeadingSpace() {
        turns.read("Calling Dana") { told.add(it) }
        talk("One moment.")
        model("turn.done")
        model("turn.created")
        talk("Calling Dana")
        model("turn.done")
        assertEquals(listOf(true), told)
    }

    @Test fun aQuestionAfterAnotherSentenceStillNeedsTheWholeMessage() {
        for (words in listOf(question, question.replace("I'm late.", ""), question.replace("Dana Levi", "Robert"))) {
            told.clear()
            ask()
            talk("One moment.")
            model("turn.done")
            model("turn.created")
            talk(words)
            model("turn.done")
            assertTrue(told.isEmpty())
            fire(LiveTurns.TAIL_MS)
            fire(3_000)
            assertEquals(words, listOf(words == question), told)
        }
    }

    @Test fun okayDoesNotLoseALateAnnouncement() {
        val live = LiveTurns({ Turn(it, 0, false, null, null) }, { null }, { true }, Consent::closes, {}, {}, {}, { false }, Said(), {}, {}, { ms, run -> timers.add(ms to run) },
            {}, { null }, {}) {}
        val line = "Texting Dana"
        live.read(line) { told.add(it) }
        fire(8_000L + line.length * 100L)
        live.event(JSONObject("""{"type":"turn.created","turn":{"id":"a","role":"user"}}"""))
        live.event(JSONObject("""{"type":"turn.done","turn":{"id":"a","role":"user","transcript":"okay"}}"""))
        live.event(JSONObject("""{"type":"turn.created","turn":{"role":"assistant"}}"""))
        live.event(JSONObject("""{"type":"output_transcript.added","item":{"text":"Texting Dana"}}"""))
        assertEquals(listOf(false, false, true), told)
    }

    /** The voice can take longer than Halo waits to begin with it. */
    @Test fun newsThatBeginsLateIsStillHeard() {
        turns.read("Texting Dana") { told.add(it) }
        talk("One moment.")
        model("turn.done")
        fire(3_000)
        assertEquals(listOf(false), told)
        model("turn.created")
        talk("Texting")
        talk(" Dana")
        // The time to cancel begins again with the sentence and with each word of it.
        assertEquals(listOf(false, false, false, true), told)
        model("turn.done")
        model("turn.created")
        talk("Anything else?")
        assertEquals(4, told.size)
    }

    /** The voice ended its sentence at once, and what it says next is not about the call any more. */
    @Test fun aNewSentenceAfterNewsChangesNothing() {
        turns.read("Calling Dana") { told.add(it) }
        talk("Calling Dana")
        model("turn.done")
        assertEquals(listOf(true), told)
        model("turn.created")
        talk("One moment.")
        assertEquals(listOf(true), told)
    }

    /** Its last words can also arrive after its end. */
    @Test fun wordsAfterTheEndOfNewsStillCount() {
        turns.read("Texting Dana") { told.add(it) }
        talk("Texting Dana")
        model("turn.done")
        talk(" that you are late.")
        assertEquals(listOf(true, false), told)
        // Also when the end came a while after them.
        told.clear()
        turns.read("Texting Dana") { told.add(it) }
        talk("Texting Dana")
        fire(1_000)
        model("turn.done")
        assertEquals(listOf(true), told.take(1))
        val all = told.size
        talk(" that you are late.")
        assertEquals(all + 1, told.size)
    }

    /** A harmless "now" is part of the news too, so the time to cancel begins after it. A call still goes on then. */
    @Test fun aHarmlessWordAfterNewsIsTold() {
        turns.read("Calling Dana") { told.add(it) }
        talk("Calling Dana")
        talk(" right")
        fire(1_000)
        assertTrue(told.isEmpty())
        talk(" now")
        fire(1_000)
        assertEquals(listOf(true), told)
        talk(".")
        assertEquals(listOf(true), told)
        turns.read("Texting Dana") { told.add(it) }
        talk("Texting Dana")
        fire(1_000)
        talk(" now.")
        assertEquals(listOf(true, true, true), told)
    }

    /** What the user wants to remember can sound like the end of the question about a message. All of it still has to be heard. */
    @Test fun onlyAMessageCanBeAnsweredEarly() {
        for (line in listOf(Phrases.offerMemory("Should I send it").english, Phrases.offerMemory("אמא שאלה לשלוח").hebrew, Phrases.offerForgetting("Should I send it").english)) {
            told.clear()
            turns.read(line) { told.add(it) }
            talk(if ("Should I send it" in line) line.replace(" Should I send it", "") else line.removeSuffix(" לשלוח?") + "?")
            model("turn.done")
            fire(1_000)
            fire(3_000)
            assertEquals(line, listOf(false), told)
        }
    }

    /** The voice says [text] in a turn of its own. */
    private fun voice(text: String) {
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"assistant"}}"""))
        talk(text)
        turns.event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "assistant").put("transcript", text)))
    }

    /** The user paused for five seconds in the middle of the name. Nothing opens before the end, so the longer name is the only one. */
    @Test fun aLongerAppNameIsNoRepeat() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Open Notes")
        fire(5_000)
        turn("turn.done", "t1", "open Notes For Me")
        handover("d2", "t1", "Open Notes, please")
        handover("d3", "t1", "Open Notes For Me")
        assertEquals(listOf("open Notes For Me"), did)
    }

    /** What Halo opens from the user's own words, as in [SkydiveForeground.simple]. */
    private fun maps() { turns.simple = { Instant.read(it) != null || PhoneActions.appRequest(it, if (missing) "Google Maps" else null) != null } }

    /** The sentence took longer than five seconds. Nothing opens before its end, and then only once. */
    @Test fun mapsOpensOnceWhenTheSentenceEndsLate() {
        maps()
        for ((i, late) in listOf("open Google Maps", "return to Google Maps, please").withIndex()) {
            requests.clear()
            turn("turn.created", "a$i")
            handover("d$i", "a$i", "Open Google Maps")
            fire(5_000)
            assertTrue(did.isEmpty())
            turn("turn.done", "a$i", late)
            handover("e$i", "a$i", "Open Google Maps")
            assertEquals(listOf(late), did)
        }
        // The next sentence has begun by then. It still opens, and once.
        requests.clear()
        turn("turn.created", "b")
        handover("d3", "b", "Open Google Maps")
        fire(5_000)
        turn("turn.created", "c")
        turn("turn.done", "b", "open Google Maps")
        handover("d4", "b", "Open Google Maps")
        assertEquals(listOf("open Google Maps"), did)
    }

    /** The voice handed something else over first. Only what the user said to the end counts. */
    @Test fun aCorrectionAfterAnEarlyLaunchStillCounts() {
        maps()
        for ((i, words) in listOf("Open the clock" to "open Google Maps", "Open Google Maps" to "open the clock").withIndex()) {
            requests.clear()
            turn("turn.created", "a$i")
            handover("d$i", "a$i", words.first)
            fire(5_000)
            turn("turn.done", "a$i", words.second)
            handover("e$i", "a$i", words.second)
            assertEquals(listOf(words.second), did)
        }
    }

    /** The app of the first sentence was missing, and the voice already wants to search the web for the second one. */
    @Test fun aLateSentenceStartsNothingForTheNewerOne() {
        maps()
        for ((i, late) in listOf("open my navigation app", "").withIndex()) {
            missing = false
            requests.clear()
            again = 0
            turn("turn.created", "a$i")
            handover("d$i", "a$i", "Open my navigation app")
            missing = true
            turn("turn.created", "b$i")
            handover("e$i", "b$i", "Search the web for Google Maps")
            turn("turn.done", "a$i", late)
            // The first one is a request of its own. When nobody understood it, Halo asks, because the voice was told that Halo has it.
            assertEquals(listOfNotNull(late.ifEmpty { null }), did)
            assertEquals(late, if (late.isEmpty()) 1 else 0, again)
            turn("turn.done", "b$i", "search for it")
            assertEquals(listOfNotNull(late.ifEmpty { null }, "search for it"), did)
        }
    }

    /** The voice hands a drawing over before the end of its sentence. It begins only then, in the user's own words, and once. */
    @Test fun anEarlyDrawingRunsOnceUnlessTheUserChangesIt() {
        for ((i, words) in listOf("Draw a horse.", "Okay, draw a horse.", "Could you please draw a horse?", "Draw a horse, please.", "תצייר a horse בבקשה", "", "Draw a cat").withIndex()) {
            requests.clear()
            turn("turn.created", "t$i")
            handover("early$i", "t$i", "draw a horse")
            assertTrue(did.isEmpty())
            turn("turn.done", "t$i", words)
            handover("late$i", "t$i", "draw a horse")
            assertEquals(listOfNotNull(words.ifEmpty { null }), did)
        }
    }

    @Test fun moreAfterAnEarlyDrawingStillCounts() {
        turn("turn.created", "t1")
        handover("early", "t1", "draw a horse")
        turn("turn.done", "t1", "Draw a horse and tell me the time")
        assertEquals(listOf("Draw a horse and tell me the time"), did)
    }

    /** "It" stands in the lines that go along with the request, and not in the voice model's own words. */
    @Test fun aDrawingReferenceKeepsTheVoiceModelsSubjectInEitherOrder() {
        for ((i, words) in WORDS.withIndex()) for (early in listOf(true, false)) {
            requests.clear()
            voice("Giraffes are the tallest animals.")
            turn("turn.created", "t$i$early")
            if (early) handover("d$i$early", "t$i$early", "Draw a giraffe")
            turn("turn.done", "t$i$early", words)
            if (!early) handover("d$i$early", "t$i$early", "Draw a giraffe")
            assertEquals(words, listOf(words), did)
            val quoted = Quotes(said).before(requests.last())
            assertTrue(quoted, "> Halo: " in quoted && "Giraffes are the tallest animals." in quoted && "Draw a giraffe" !in quoted)
        }
    }

    @Test fun anUnheardAppRetryAsksAgainWithoutSearchingTheWeb() {
        missing = true
        for (early in listOf(true, false)) {
            again = 0
            turn("turn.created", "t$early")
            if (early) handover("early$early", "t$early", "Search the web for Maps")
            turn("turn.done", "t$early", "")
            assertEquals(1, again)
            handover("late$early", "t$early", "Search the web for Maps")
            assertEquals(1, again)
            assertTrue(requests.isEmpty())
        }
    }

    /** Another card opened while a simple request waited for the end of its sentence, so only the user's words may touch it. */
    @Test fun aHeldRequestDoesNotTakeANewerCardAway() {
        turns.simple = { Instant.read(it) != null }
        for ((i, end) in listOf("timer", "sentence").withIndex()) {
            requests.clear()
            onCard = null
            turn("turn.created", "a$i")
            handover("d$i", "a$i", "Go home")
            onCard = { it == "yes" }
            if (end == "timer") fire(5_000) else turn("turn.created", "b$i")
            assertTrue("$end: $work", requests.isEmpty())
            assertNotNull(end, onCard)
            // The words themselves still count, and only the sentence that the voice asked about starts with them.
            turn("turn.done", if (end == "timer") "a$i" else "b$i", "go home and tell me the time")
            assertEquals(end, if (end == "timer") listOf("go home and tell me the time") else emptyList<String>(), did)
        }
    }

    /** Halo works, and "no" is reported only while the user already says what they want instead. That must not get lost. */
    @Test fun aLateNoDoesNotTakeTheNextSentenceAway() {
        works = true
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t1", "no")
        assertEquals(listOf("no"), did)
        works = false
        handover("d1", "t1", "The user said no")
        handover("d2", "t2", "Only the cakes")
        turn("turn.done", "t2", "only the cakes")
        assertEquals(listOf("no", "only the cakes"), did)
        assertEquals(listOf("d1", "d2"), closed())
    }

    /** Nobody knows any more what such a sentence was about. It can be a "no", so what waits is cancelled, also when it was a "yes". */
    @Test fun aSentenceThatEndsLateCancelsWhatWaits() {
        for ((i, late) in listOf("no", "yes", "thanks").withIndex()) for (newest in listOf("", "thanks")) {
            requests.clear()
            rested = 0
            pending = true
            turn("turn.created", "a$i$newest")
            turn("turn.created", "b$i$newest")
            turn("turn.done", "a$i$newest", late)
            assertEquals(listOf("" to true), requests.map { it.said to it.late })
            assertTrue("The user still talks", talks && rested == 0)
            turn("turn.done", "b$i$newest", newest)
            handover("d$i$newest", "a$i$newest", "The user said $late")
            assertEquals(1, requests.size)
            assertEquals(1, rested)
        }
    }

    /** "Yes" began before the question was open, so it is no answer to it. */
    @Test fun aLateYesFromBeforeTheQuestionIsNoAnswer() {
        for ((i, newest) in listOf("", "thanks").withIndex()) {
            requests.clear()
            asking = false
            turn("turn.created", "a$i")
            turns.read("Should I call Robert?") { asking = it }
            voice("Should I call Robert?")
            assertTrue("The question never opened", asking)
            turn("turn.created", "b$i")
            turn("turn.done", "a$i", "yes")
            assertFalse(asking)
            turn("turn.done", "b$i", newest)
            assertTrue("$work", did.isEmpty())
        }
    }

    /** The newer sentence answered the first question and is over, and then Halo asked another one. */
    @Test fun aSentenceThatEndsAfterTheNewerOneAnswersNothing() {
        asking = true
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "no")
        assertEquals(listOf("no"), did)
        turns.read("Should I call Robert?") { asking = it }
        voice("Should I call Robert?")
        assertTrue("The question never opened", asking)
        turn("turn.done", "t1", "yes")
        assertEquals(listOf("no"), did)
        assertFalse(asking)
    }

    @Test fun aSentenceThatEndsAfterTheNewerOneCancelsWhatWaits() {
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "text Dana")
        pending = true
        turn("turn.done", "t1", "yes")
        assertEquals(listOf("" to true), requests.map { it.said to it.late })
        assertFalse("Nobody talks any more", talks)
    }

    /** The card only takes a tap by now. What the user said last still counts, with their own words. */
    @Test fun aSentenceThatEndsAfterTheNewerOneLeavesItsRequestAlone() {
        for ((i, late) in listOf("yes", "thanks").withIndex()) {
            requests.clear()
            onCard = { it == "yes" }
            turn("turn.created", "a$i")
            turn("turn.created", "b$i")
            turn("turn.done", "b$i", "what time is it")
            turn("turn.done", "a$i", late)
            assertNotNull(onCard)
            assertEquals(0, reminded)
            handover("d$i", "b$i", "Tell the time")
            assertEquals(listOf("what time is it"), did)
        }
    }

    /** "How far are you?" is a sentence like any other here, once and in the user's own words. [ServerModel] recognizes it before anything else. */
    @Test fun aStatusQuestionTouchesNothing() {
        for ((i, words) in listOf("How far are you?", "What's done?", "What have you done so far?").withIndex()) {
            requests.clear()
            turn("turn.created", "t$i")
            if (i == 0) handover("d$i", "t$i", "Finish the task")
            turn("turn.done", "t$i", words)
            if (i > 0) handover("d$i", "t$i", "Finish the task")
            handover("e$i", "t$i", "Finish the task")
            assertEquals(listOf(words), did)
            assertTrue(Status.asks(did.single()))
        }
    }

    /** The handover had only the beginning of a slow sentence. */
    @Test fun whatFollowsAStatusQuestionIsNotLost() {
        turn("turn.created", "t1")
        handover("d1", "t1", "How far are you?")
        fire(5_000)
        assertTrue(did.isEmpty())
        turn("turn.done", "t1", "How far are you, and leave out the soup")
        assertEquals(listOf("How far are you, and leave out the soup"), did)
        assertFalse(Status.asks(did.single()))
    }

    /** It is no yes to the card, and it reaches Halo with its words, so an announced call isn't cancelled by an empty sentence. */
    @Test fun aStatusQuestionLeavesACardAndACall() {
        onCard = { it == "yes" }
        user("How far are you?")
        assertNotNull(onCard)
        assertEquals(0, reminded)
        assertTrue(requests.isEmpty())
        onCard = null
        pending = true
        user("Are you done yet?")
        assertEquals(listOf("Are you done yet?"), requests.map { it.said })
    }

    /**
     * Something that waits here as in a session: [turns] says when the user talks and what they said, and [SpokenActions] when it goes out. Every
     * sentence holds it back with a [Turn] of its own. Only "thanks" lets it go on. Any other words cancel it, and so does nothing at all.
     */
    private inner class Texting(agreed: Boolean = true) {
        var now = 0L
        var sent = 0
        private var clock = listOf<Pair<Long, () -> Unit>>()
        private val unreported = Unreported({ live.overdue }) { now }
        private val actions: SpokenActions = SpokenActions({ now }, { at, run -> clock = clock + (at to run) }, {}, { _, told -> told(true) }, { false }, Phrases.notAnnounced,
            unknown = { due -> unreported.left(due) })
        val waits get() = actions.pending
        val unsettled get() = actions.unsettled
        private var talks: (() -> Unit)? = null
        val live: LiveTurns = LiveTurns({ Turn(it, 0, false, null, null, null, actions.talking()) }, { null }, { actions.pending }, Consent::closes,
            { if (it.said != "thanks" && !(Status.asks(it.said) && !it.late)) actions.cancel(); it.turn.leave() }, { it.turn.leave() }, {}, { false }, Said(), {}, {},
            { ms, run -> clock = clock + (now + ms to run) }, { on -> if (on) { if (talks == null) talks = actions.talking() } else talks.also { talks = null }?.invoke() }, { null }, {}) {}.also { it.observes = Status::asks }
        init { actions.add("sms", Phrases.notAnnounced, agreed = agreed) { sent++ } }
        fun turn(what: String, id: String, text: String = "") = live.event(JSONObject().put("type", what).put("turn", JSONObject().put("role", "user").put("id", id).put("transcript", text)))
        fun pass(ms: Long) {
            val end = now + ms
            while (true) {
                val next = clock.filter { it.first <= end }.minByOrNull { it.first } ?: break
                clock = clock - next
                now = maxOf(now, next.first)
                next.second()
            }
            now = end
        }
    }

    /** The words of "no, wait" arrive after those of the next sentence. Until then nobody knows them, so a text that was agreed to and a plain call stay. */
    @Test fun aTextWaitsForTheWordsOfEverySentence() {
        for (agreed in listOf(true, false)) for (ids in listOf("a" to "b", "" to "")) for (newer in listOf("are you done yet?", "thanks")) for (late in listOf("no, wait", null)) Texting(agreed).run {
            val what = "$agreed, $ids, $newer, $late"
            turn("turn.created", ids.first)
            pass(500)
            turn("turn.created", ids.second)
            turn("turn.done", ids.second, newer)
            pass(4_000)
            // Without an ID, nobody knows whether that was the last one, so it ends at once.
            assertEquals(what, 0 to ids.first.isNotEmpty(), sent to waits)
            // An agreed press and an event wait for the same.
            if (waits) assertTrue(what, unsettled && live.overdue)
            if (late != null) turn("turn.done", ids.first, late)
            // An end that never comes is no yes, and it holds up nothing for good.
            pass(60_000)
            assertEquals(what, 0 to false, sent to waits)
            assertFalse(what, live.overdue || unsettled)
        }
    }

    /** The same end comes twice. The second one is not the end of "no, wait". */
    @Test fun anEndThatComesTwiceSendsNothing() {
        for (words in listOf("thanks", "are you done yet?")) for (ids in listOf("" to "", "" to "b")) Texting().run {
            turn("turn.created", ids.first)
            turn("turn.created", ids.second)
            if (ids.second.isEmpty()) turn("turn.done", "", words)
            turn("turn.done", "", words)
            pass(60_000)
            assertEquals("$words $ids", 0 to false, sent to waits)
        }
    }

    /** The card is there, and its question is still being read. A plain no goes to it at once, and not through the sorter. A yes does not. */
    @Test fun aNoToTheCardWaitsForNothing() {
        onCard = { it == "yes" }
        turns.denies = { turn, text -> turn.id == newest && text in listOf("no", "לא") }
        word = "TALK"
        for (no in listOf("no", "לא")) {
            requests.clear()
            user(no)
            assertEquals(listOf(no), requests.map { it.said })
            assertNull(requests.single().lane)
        }
        requests.clear()
        onCard = { it == "yes" }
        user("yes")
        assertTrue("$work", requests.isEmpty())
    }

    /** The words of "no" come only after the user began to ask something else. A no to its own card counts, a yes never does, and one to an older card does nothing. */
    @Test fun aLateNoGoesToItsOwnCard() {
        for (case in listOf("no", "yes", "old")) {
            requests.clear()
            onCard = { it == "yes" }
            turns.denies = { turn, text -> case == "no" && turn.id == "a$case" && text == "no" }
            turns.outdated = { turn, text -> case == "old" && turn.id == "a$case" && text == "no" }
            begins("a$case")
            begins("b$case")
            ends(if (case == "yes") "yes" else "no", "a$case")
            assertEquals(case, if (case == "no") listOf("no") else emptyList(), requests.map { it.said })
            for (each in requests) assertTrue(each.late && each.turn.overtaken)
            assertFalse(case, "a$case" in holding && case == "old")
            ends("", "b$case")
        }
        // The same when nothing overlaps.
        requests.clear()
        turns.outdated = { _, text -> text == "no" }
        user("no")
        assertTrue("$work", requests.isEmpty())
        assertFalse(newest in holding)
    }

    /** The yes to a message, and the message is in its chat already. Only other words can have been a no, and not another sign. */
    @Test fun aYesWithOtherWordsIsReported() {
        var revised = 0
        turns.revised = { revised++ }
        for ((second, times) in listOf("yes" to 0, "Yes!" to 0, "no, Robert instead" to 1, "" to 2)) {
            begins()
            ends("yes")
            ends(second)
            assertEquals(second, times, revised)
        }
    }

    /** "Call Dana", "thanks", and then the service says that the second one was "Robert instead". The call must not take it for a thanks. */
    @Test fun otherWordsForALaterSentenceAreUnclear() {
        for ((second, known) in listOf("Robert instead" to "", "Thanks!" to "thanks")) {
            begins("call$known")
            ends("call Dana")
            begins("later$known")
            ends("thanks")
            assertEquals(listOf<String?>("thanks"), said.later("call$known"))
            ends(second)
            assertEquals(second, listOf<String?>(known), said.later("call$known"))
        }
    }

    /** The words of a sentence can be corrected. A "no, wait" still counts then, and a "yes" that comes again is no second one. */
    @Test fun aSecondEndStopsAndAgreesToNothing() {
        for (first in listOf("thanks", "are you done yet?")) Texting().run {
            turn("turn.created", "a")
            turn("turn.done", "a", first)
            turn("turn.done", "a", "no, wait")
            pass(60_000)
            assertEquals(first, 0 to false, sent to waits)
        }
        // A question about the progress is no yes either, and other signs change nothing.
        for ((second, goes) in listOf("are you done yet?" to 0, "Thanks." to 1)) Texting().run {
            turn("turn.created", "a")
            turn("turn.done", "a", "thanks")
            turn("turn.done", "a", second)
            pass(60_000)
            assertEquals(second, goes to false, sent to waits)
        }
        // Also when Halo still prepares it, and nothing was heard at first.
        begins()
        ends("")
        ends("stop")
        assertTrue("$work", requests.any { it.said == "stop" })
        val answers = mutableListOf<String>()
        onCard = { answers.add(it) }
        begins()
        ends("yes")
        val once = answers.size to requests.size
        onCard = { answers.add(it) }
        ends("yes")
        assertEquals("$work", once, answers.size to requests.size)
        // And when its handover comes only after the correction. What comes of it then needs a yes.
        onCard = null
        for (words in listOf("no, wait", "call Robert", "")) {
            requests.clear()
            user("call Dana")
            ends(words)
            model("late $words", "Call Dana")
            assertTrue("$words $work", requests.single { it.said == "call Dana" }.turn.doubted)
        }
        // Or when Halo works on it already.
        for ((first, second, doubted) in listOf(Triple("call Dana", "call Robert", true), Triple("call Dana", "", true), Triple("call 441234567890", "call +441234567890", true),
            Triple("call Dana", "Call Dana.", false))) {
            requests.clear()
            word = "PHONE"
            user(first)
            model("early $first $second", first)
            ends(second)
            assertEquals("$first, $second", doubted, requests.single { it.said == first }.turn.doubted)
        }
    }

    /** Without an ID, "thanks" can be a repeat from before the "no, wait" that the user still says. */
    @Test fun wordsWithoutAnIdSendNothing() = Texting().run {
        turn("turn.created", "")
        turn("turn.done", "", "thanks")
        pass(60_000)
        assertEquals(0 to false, sent to waits)
    }

    /** That one was only about how far Halo is, so the text still goes out. */
    @Test fun aLateStatusQuestionKeepsTheText() = Texting().run {
        turn("turn.created", "a")
        turn("turn.created", "b")
        turn("turn.done", "b", "thanks")
        pass(4_000)
        assertEquals(0, sent)
        turn("turn.done", "a", "are you done yet?")
        pass(4_000)
        assertEquals(1 to false, sent to waits)
    }

    /** Nothing waited when the end got lost. What the user agrees to later is not held up by that. */
    @Test fun aLostEndHoldsNothingUpLater() {
        turn("turn.created", "a")
        user("what time is it")
        assertTrue(turns.overdue)
        for (ms in timers.map { it.first }.distinct()) fire(ms)
        assertFalse(turns.overdue)
        assertTrue("$work", work.isEmpty())
    }

    /** The user is in the middle of a third sentence when the first one is given up. That can be a "no" too, so it still holds. */
    @Test fun aLostSentenceDoesNotReleaseTheOneBeingSaid() = Texting().run {
        turn("turn.created", "a")
        pass(500)
        turn("turn.created", "b")
        repeat(4) { pass(2_600); live.event(JSONObject().put("type", "input_transcript.added").put("item", JSONObject().put("text", " and"))) }
        assertFalse("It could have been a no", waits)
        assertEquals(0, sent)
        assertFalse(live.overdue)
        assertTrue(unsettled)
        turn("turn.done", "b", "thanks")
        assertFalse(unsettled)
    }

    /** Only the first word of "no, wait" arrives, and no sentence follows. It can have been a no, also when the end of an older sentence comes in between. */
    @Test fun aLostFirstWordIsNoYes() {
        for (older in listOf(false, true)) Texting().run {
            if (older) {
                turn("turn.created", "a")
                turn("turn.created", "b")
                turn("turn.done", "b", "thanks")
            }
            live.event(JSONObject().put("type", "input_transcript.added").put("item", JSONObject().put("text", " no")))
            if (older) turn("turn.done", "a", "are you done yet?")
            pass(8_000)
            assertEquals("$older", 0 to true, sent to waits)
            pass(60_000)
            assertEquals("$older", 0 to false, sent to waits)
            assertFalse("$older", unsettled)
        }
    }

    /** The microphone closed in the middle of a sentence. When its end never comes, what waits is cancelled before the sentence lets go of it. */
    @Test fun aMutedSentenceWithoutAnEndIsNoYes() = Texting().run {
        turn("turn.created", "a")
        live.rest()
        pass(60_000)
        assertEquals(0 to false, sent to waits)
        assertFalse(unsettled)
    }

    /** The user muted Halo in the middle of a sentence and tapped Send after that. The end that never comes takes the tap back no more. A real "no" still does. */
    @Test fun aTapAfterAMuteStillCounts() {
        for (first in listOf(false, true)) for (late in listOf(null, "no, wait")) Texting().run {
            val case = "$first, $late"
            if (first) live.event(JSONObject().put("type", "input_transcript.added").put("item", JSONObject().put("text", " so"))) else turn("turn.created", "a")
            live.rest()
            live.tapped()
            pass(500)
            if (late != null) { if (first) turn("turn.created", "a"); turn("turn.done", "a", late) }
            pass(60_000)
            assertEquals(case, (if (late == null) 1 else 0) to false, sent to waits)
            assertFalse(case, unsettled)
        }
    }

    /** The same handover can come twice after its sentence, also when the user said something else meanwhile. The sentence itself starts the work, once. */
    @Test fun aLateHandoverRunsOnce() {
        for ((i, ends) in listOf(true, false).withIndex()) {
            requests.clear()
            word = "PHONE"
            turn("turn.created", "a$i")
            if (ends) turn("turn.done", "a$i", "set a timer for ten minutes and copy the oven times")
            word = "TALK"
            turn("turn.created", "b$i")
            turn("turn.done", "b$i", "hm")
            for (id in listOf("d$i", "e$i")) handover(id, "a$i", "Set a timer for ten minutes")
            handover("f$i", "a$i", "Copy the oven times")
            // Without its end nobody knows what the user said, so nothing starts.
            assertEquals(if (ends) listOf("set a timer for ten minutes and copy the oven times") else emptyList<String>(), did)
        }
    }

    /** The next sentence begins before the last one was handed over. Each starts with its own words, whatever the voice writes into the handover. */
    @Test fun everyHandoverGetsTheWordsOfItsSentence() {
        for (sorts in listOf("PHONE", null)) {
            requests.clear()
            word = sorts
            fun id(name: String) = "$name$sorts"
            turn("turn.created", id("a"))
            turn("turn.done", id("a"), "call Dana")
            if (sorts == null) handover(id("d1"), id("a"), "Call Robert")
            turn("turn.created", id("b"))
            handover(id("d2"), id("a"), "Call Robert")
            assertEquals(listOf("call Dana"), did)
            turn("turn.done", id("b"), "what time is it")
            handover(id("d3"), id("b"), "Call Dana again")
            assertEquals(listOf("call Dana", "what time is it"), did)
            // The next two end out of order. The older one is a request too when the sorter says so, and its handover brings no words of the other one.
            turn("turn.created", id("c"))
            turn("turn.created", id("e"))
            handover(id("d4"), id("e"), "Read the mail")
            turn("turn.done", id("c"), "copy the oven times")
            handover(id("d5"), id("c"), "Copy the oven times")
            val late = listOfNotNull("copy the oven times".takeIf { sorts != null })
            assertEquals(listOf("call Dana", "what time is it") + late, did)
            turn("turn.done", id("e"), "read the mail")
            assertEquals(listOf("call Dana", "what time is it") + late + "read the mail", did)
        }
    }

    /** What the user said before a card or a question is about something else, also when its handover comes later. */
    @Test fun wordsFromBeforeAQuestionAnswerNothing() {
        user("yes")
        val old = newest
        user("hm")
        asking = true
        val question = card
        model("d1", "The user said yes", old)
        assertTrue(requests.isEmpty() && asking)
        // The newest one can still start work, but it knows no question, so it is no answer to this one.
        model("d2", "The user said yes")
        assertEquals("hm", requests.single().said)
        assertFalse(requests.single().turn.answers(question))
    }

    /** The handover can come even before the service says that the user talks. The sorter has no word for it, so only the handover starts the sentence. */
    @Test fun aHandoverBeforeItsTurnRunsOnce() {
        maps()
        for ((i, words) in listOf("open Google Maps", "open the clock", "set a timer for ten minutes").withIndex()) {
            requests.clear()
            handover("d$i", "a$i", words)
            turn("turn.created", "a$i")
            assertTrue(did.isEmpty())
            turn("turn.done", "a$i", words)
            // The first handover already started it, so nothing waits for another one.
            assertEquals(listOf(words), did)
            handover("e$i", "a$i", words)
            assertEquals(listOf(words), did)
        }
    }

    @Test fun aDrawingBeforeItsTurnBeginsOnce() {
        handover("d", "a", "Draw a horse")
        turn("turn.created", "a")
        turn("turn.done", "a", "draw a horse")
        assertEquals(listOf("draw a horse"), did)
        handover("e", "a", "Draw a horse")
        assertEquals(listOf("draw a horse"), did)
    }

    /** As in a session from a watch: the phone has no screen now, and whether that was so at any time. */
    private var locked = false
        set(value) { field = value; if (value) shut = true }
    private var shut = false
    private val aways get() = requests.map { it.said to it.turn.away }

    /** The first sentence was said to a locked phone. The user unlocks it and says something else, and only then the voice hands the first one over. */
    @Test fun aLateRequestKeepsTheLockOfItsOwnSentence() {
        word = "PHONE"
        locked = true
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what is on my screen")
        locked = false
        turn("turn.created", "t2")
        handover("d1", "t1", "Look at the screen")
        turn("turn.done", "t2", "and tell me the time")
        handover("d2", "t2", "Tell the time")
        assertEquals(listOf("what is on my screen" to true, "and tell me the time" to false), aways)
    }

    /** It could not be sorted, and it waits for its handover while the phone is unlocked. */
    @Test fun aRequestThatWaitedKeepsItsLockToo() {
        locked = true
        user("what is on my screen")
        locked = false
        assertTrue(requests.isEmpty())
        model("d1", "Look at the screen")
        assertEquals(listOf("what is on my screen" to true), aways)
    }

    /** The end of the older sentence comes late. What it can still do depends on when it began. */
    @Test fun aLateEndKeepsTheLockOfItsOwnSentence() {
        locked = true
        turn("turn.created", "t1")
        locked = false
        turn("turn.created", "t2")
        turn("turn.done", "t1", "stop")
        turn("turn.done", "t2", "stop")
        assertEquals(listOf("stop" to true, "stop" to false), aways)
    }

    /** The user unlocks the phone while they are still talking. */
    @Test fun aRequestThatStartsInTheMiddleOfItsSentenceKeepsItsLock() {
        word = "PHONE"
        locked = true
        turn("turn.created", "t1")
        handover("d1", "t1", "Look at the screen")
        locked = false
        turn("turn.done", "t1", "look at the screen")
        assertEquals(listOf("look at the screen" to true), aways)
    }

    /** Nobody saw it begin, so it could be from before the unlock. A handover that names no sentence starts nothing, and changes none. */
    @Test fun aRequestOfAnUnknownSentenceCountsAsLocked() {
        word = "PHONE"
        locked = true
        locked = false
        handover("d1", "t9", "Look at the screen")
        model("d2", "Look at the screen", null)
        model("d3", "Look at the screen", "")
        assertTrue(requests.isEmpty())
        turn("turn.done", "t8", "stop")
        turn("turn.done", "", "stop")
        assertEquals(listOf("stop" to true, "stop" to true), aways)
        requests.clear()
        // Halo saw these begin, also the one without an ID.
        for (id in listOf("t1", "")) {
            turn("turn.created", id)
            turn("turn.done", id, "open the notes")
        }
        assertEquals(List(2) { "open the notes" to false }, aways)
    }

    /** On a phone that was never locked there is nothing to protect, so no sentence may count as locked, also an unknown one. */
    @Test fun nothingCountsAsLockedOnAPhoneThatStayedOpen() {
        word = "PHONE"
        user("hello there")
        handover("d1", "t9", "Look once more")
        turn("turn.done", "t8", "stop")
        turn("turn.done", "", "stop")
        turn("turn.created", "")
        turn("turn.done", "", "and again")
        assertEquals(4, requests.size)
        assertTrue("$aways", aways.none { it.second })
    }

    private companion object {
        val WORDS = listOf("Draw it.", "Please draw that one", "Draw a picture of it", "Draw me one", "Draw two of them",
            "תצייר תמונה של החיה", "צייר לי ציור של החיה", "תצייר חתול על הסוס", "תצייר החיה",
            "Draw both animals", "Draw two more", "Draw what I described", "צייר לי כזה", "צייר שוב",
            "Draw a picture", "Draw me a copy", "Draw a drawing", "תצייר בבקשה", "תצייר עכשיו", "צייר שניהם", "תצייר שתיהן",
            "צייר שניים", "צייר שתיים", "תצייר תמונה", "צייר לי ציור", "תצייר משהו",
            "Draw another", "Draw the animal", "Draw me the animal", "Draw a picture of the animal",
            "תצייר את החיה", "צייר לי את החיה", "תצייר אותה בבקשה", "צייר את זה", "צייר לי אותה", "צייר לי את זה",
            "תצייר את החיה הזאת", "צייר את הסוג הזה", "תצייר עוד אחד", "צייר את החיה ההיא")
    }
}
