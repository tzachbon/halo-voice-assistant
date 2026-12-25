package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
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
    private val sorter = Sorter({ _, done -> done(word); {} }, { _, _ -> }, 5_000, { 0 }, { round }, { false }, {})
    private val turns = LiveTurns({ id -> Turn(id, round, false, card, null, sorter.newest) { holding.remove(id) }.also { holding.add(id); sorter.began() } },
        { card }, { pending }, { Consent.closes(it) || Consent.halts(it) }, { act(it); if (it.said.isNotEmpty()) it.turn.leave() }, { if (it.turn.old(round)) act(it) else sorter.sort(it, emptyList(), ::act) },
        sorter::handed, sorter::silent, said, { again++ }, sent::add, { ms, run -> timers.add(ms to run) }, { talks = it; if (it) began++ }) { idle++ }
    private fun act(request: Request) { requests.add(request); asking = false; pending = false }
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
        // It comes after all, and the user is long past it.
        ends("call Dana", lost)
        assertEquals(1, requests.size)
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
        for (next in listOf(false, true)) {
            if (next) user("tell me a joke")
            model("d1", "How are you", old)
            assertEquals("Halo has nothing to add here. If you have not answered this yet, answer it yourself now.",
                sent.last().getJSONArray("content").getJSONObject(0).getString("text"))
            assertEquals("d1" to "commentary", sent.last().getString("delegation_item_id") to sent.last().getString("channel"))
        }
        assertTrue(requests.isEmpty())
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
        begins()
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
            turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            talk(question)
            asking = true
            assertEquals(listOf(true), told)
            turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"user"}}""").apply { getJSONObject("turn").put("transcript", words) })
            assertEquals(words, listOf(true, false), told)
            assertTrue(work.isEmpty())
            asking = false
        }
    }

    /** The call was announced while the user was already saying something else. */
    @Test fun anAnnouncedCallHearsWordsThatBeganBeforeIt() {
        for (words in listOf("actually, call Robert instead", "")) {
            requests.clear()
            turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            pending = true
            turns.event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", words)))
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
    private fun ask() = turns.read(question) { told.add(it) }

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
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("turn.done")
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        fire(3_000)
        assertTrue(told.isEmpty())
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"no, make it ten minutes"}}"""))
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

    /** A yes would be about the last thing that was said. */
    @Test fun moreWordsAfterAQuestionCloseIt() {
        ask()
        talk(question)
        assertEquals(listOf(true), told)
        model("turn.done")
        talk("Or should I cancel instead?")
        assertEquals(listOf(true, false), told)
        // Halo's own next line is no part of the question.
        ask()
        talk(question)
        turns.read("I need your okay on the screen.")
        talk("I need your okay on the screen.")
        assertEquals(listOf(true, false, true), told)
    }

    /** The last words of the voice model can arrive after the user began to answer. */
    @Test fun lateWordsOfAQuestionStillCloseIt() {
        ask()
        talk(question)
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        talk("Or should I cancel instead?")
        assertEquals(listOf(true, false), told)
    }

    /** The user began before the question was over, so their words are no answer. Then the voice model asks something else. */
    @Test fun anotherQuestionAfterWordsThatWereNoAnswerClosesIt() {
        ask()
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        talk(question)
        assertEquals(listOf(true), told)
        asking = true
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"make it ten minutes"}}"""))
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
        for (part in listOf("take the time it needs", "facts that can have changed", "every question about Halo itself", "never make one up", "calls, sends or presses Send", "read exactly those words", "Never say that it is done"))
            assertTrue(part, part in prompt)
    }
}
