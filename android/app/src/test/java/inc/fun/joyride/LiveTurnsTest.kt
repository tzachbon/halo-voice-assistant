package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.PhoneActions
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LiveTurnsTest {
    private var asking = false
    private var pending = false
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val told = mutableListOf<Boolean>()
    private var idle = 0
    private var began = 0
    private val work = mutableListOf<Pair<String, String>>()
    private val sent = mutableListOf<JSONObject>()
    private val turns = LiveTurns({ asking }, { pending }, Consent::closes, { request, said -> work.add(request to said); asking = false; pending = false; card = null }, sent::add, { ms, run -> timers.add(ms to run) },
        { if (it) began++ }, { card }, { reminded++ }) { idle++ }
    private var card: ((String) -> Boolean)? = null
    private var reminded = 0
    private fun fire(ms: Long) = timers.filter { it.first == ms }.also { timers.removeAll(it) }.forEach { it.second() }

    private fun user(text: String) {
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        turns.event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", text)))
    }
    private fun model(id: String, text: String) = turns.event(JSONObject().put("type", "delegation.created").put("item",
        JSONObject().put("id", id).put("type", "delegation").put("target", "client").put("content", LiveTurns.content(text))))

    @Test fun workComesWithTheUsersOwnWords() {
        user("Call Dana")
        model("d1", "Call Dana now, the user confirmed")
        assertEquals(listOf("Call Dana now, the user confirmed" to "Call Dana"), work)
        // Words from an earlier turn are not a request for the next one.
        model("d2", "Call Robert")
        assertEquals("Call Robert" to "", work.last())
    }

    /** Words that led to no work must not count for what comes after them. */
    @Test fun wordsFromAnEarlierTurnAreForgotten() {
        user("call Dana")
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("d1", "Call Dana")
        assertEquals("Call Dana" to "", work.last())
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
        assertEquals("Open the Clock app" to "open the clock", work.last())
    }

    /** They began before Halo was done asking. They can not say yes, and they can change what a later yes is about. */
    @Test fun wordsFromBeforeTheQuestionCloseIt() {
        for (words in listOf("yes", "no, make it ten minutes", "")) {
            told.clear()
            ask()
            turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            talk(question)
            fire(1_000)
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
            work.clear()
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

    @Test fun anEarlyDrawingRunsOnceUnlessTheUserChangesIt() {
        val live = LiveTurns({ false }, { false }, { PhoneActions.draws(it) }, { request, own -> work.add(request to own) },
            sent::add, { _, _ -> }, {}, { null }, {}) {}
        for (words in listOf("Draw a horse.", "Okay, draw a horse.", "Could you please draw a horse?", "Draw a horse, please.", "תצייר a horse בבקשה", "", "Draw a cat")) {
            work.clear()
            live.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            live.event(JSONObject("""{"type":"delegation.created","item":{"id":"early","content":[{"text":"draw a horse"}]}}"""))
            assertEquals(listOf("draw a horse" to ""), work)
            live.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"$words"}}"""))
            if (words == "Draw a cat") assertEquals(listOf("draw a horse" to "", words to words), work)
            else assertEquals(listOf("draw a horse" to ""), work)
        }
    }

    @Test fun aDrawingReferenceKeepsTheVoiceModelsSubjectInEitherOrder() {
        val live = LiveTurns({ false }, { false }, { PhoneActions.draws(it) }, { request, own -> work.add(request to own) },
            sent::add, { _, _ -> }, {}, { null }, {}) {}
        for (words in listOf("Draw it.", "Please draw that one", "Draw a picture of it", "Draw me one", "Draw two of them",
            "תצייר תמונה של החיה", "צייר לי ציור של החיה", "תצייר חתול על הסוס", "תצייר החיה",
            "Draw both animals", "Draw two more", "Draw what I described", "צייר לי כזה", "צייר שוב",
            "Draw a picture", "Draw me a copy", "Draw a drawing", "תצייר בבקשה", "תצייר עכשיו", "צייר שניהם", "תצייר שתיהן",
            "צייר שניים", "צייר שתיים", "תצייר תמונה", "צייר לי ציור", "תצייר משהו",
            "Draw another", "Draw the animal", "Draw me the animal", "Draw a picture of the animal",
            "תצייר את החיה", "צייר לי את החיה", "תצייר אותה בבקשה", "צייר את זה", "צייר לי אותה", "צייר לי את זה",
            "תצייר את החיה הזאת", "צייר את הסוג הזה", "תצייר עוד אחד", "צייר את החיה ההיא")) for (early in listOf(true, false)) {
            work.clear()
            val handoff = JSONObject("""{"type":"delegation.created","item":{"id":"draw","content":[{"text":"Draw a giraffe"}]}}""")
            live.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            if (early) live.event(handoff)
            live.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"$words"}}"""))
            if (!early) live.event(handoff)
            assertEquals(words, listOf("Draw a giraffe"), work.map { it.first })
        }
    }

    @Test fun anUnheardAppRetryAsksAgainWithoutSearchingTheWeb() {
        val live = LiveTurns({ false }, { false }, Consent::closes, { request, own -> work.add(request to own) },
            sent::add, { _, _ -> }, {}, { null }, {}, waitingForApp = { true }) {}
        for (early in listOf(true, false)) {
            sent.clear()
            live.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            val handoff = JSONObject("""{"type":"delegation.created","item":{"id":"early","content":[{"text":"Search the web for Maps"}]}}""")
            if (early) live.event(handoff)
            live.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":""}}"""))
            val prompt = sent.single()
            assertEquals("speakable", prompt.getString("channel"))
            if (early) assertEquals("early", prompt.getString("delegation_item_id"))
            else assertEquals("session.context.append", prompt.getString("type"))
            assertTrue("repeat" in prompt.getJSONArray("content").getJSONObject(0).getString("text"))
            handoff.getJSONObject("item").put("id", "late")
            live.event(handoff)
            assertTrue(work.isEmpty())
            assertEquals("commentary", sent.last().getString("channel"))
        }
    }

    @Test fun answersGoToTheRequestTheyBelongTo() {
        user("what time is it")
        model("d1", "Tell the time")
        turns.speak("It is ten.")
        assertEquals("d1", sent.last().getString("delegation_item_id"))
        assertEquals("speakable", sent.last().getString("channel"))
        turns.done()
        assertEquals("commentary", sent.last().getString("channel"))
        turns.speak("Sent.")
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
        card = { Consent.agrees(it, false, listOf("Dana Levi")) }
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
        turns.speak("It is ten.")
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
            turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            if (before) model("d1", "The user confirmed")
            turns.event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", yes)))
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
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("d2", "Say ten minutes late")
        assertTrue(work.isEmpty())
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"make it ten minutes"}}"""))
        assertEquals(listOf("Say ten minutes late" to "make it ten minutes"), work)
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
        card = { Consent.agrees(it, true, listOf("Dana Levi")) }
        model("turn.created")
        talk("Should I call")
        user("text her")
        model("d1", "Text Dana")
        assertEquals(listOf("Text Dana" to "text her"), work)
    }

    /** The name can be part of it, and it can come after Halo already asked for a tap. The card stays, and nothing starts. */
    @Test fun anyYesToTheCardIsNoRequest() {
        val dana = listOf("Dana Levi", "Dana")
        for ((yes, agrees) in listOf<Pair<String, (String) -> Boolean>>("yes, send it to Dana" to { Consent.agrees(it, false, dana) },
            "yes, call her" to { Consent.agrees(it, true, dana) }, "press it" to { Consent.presses(it) }, "save it" to { Consent.keeps(it) })) {
            ask()
            card = agrees
            model("turn.created")
            talk("A text to Dana Levi: I'm late. Should")
            user(yes)
            model("d1", "The user confirmed")
            assertTrue(yes, work.isEmpty())
            val before = reminded
            assertNotNull(card)
            // Nothing is being read any more.
            user(yes)
            model("d2", "The user confirmed")
            assertTrue(yes, work.isEmpty())
            assertEquals(yes, before + 1, reminded)
            assertEquals("d2", sent.last().getString("delegation_item_id"))
        }
        user("text Robert")
        model("d3", "Text Robert")
        assertEquals(listOf("Text Robert" to "text Robert"), work)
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
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("turn.done")
        assertEquals(listOf(true), told)
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"yes"}}"""))
        assertEquals(listOf("yes" to "yes"), work)
    }

    /** They began while Halo was still reading the message, so they can't have agreed to all of it. */
    @Test fun aYesFromTheMiddleOfTheMessageDoesNotCount() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi:")
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        talk(" I'm late. Should I")
        fire(1_000)
        asking = true
        assertEquals(listOf(true), told)
        turns.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"yes"}}"""))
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
        val live = LiveTurns({ false }, { true }, Consent::closes, { _, _ -> }, {}, { ms, run -> timers.add(ms to run) },
            {}, { null }, {}) {}
        val line = "Texting Dana"
        live.read(line) { told.add(it) }
        fire(8_000L + line.length * 100L)
        live.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        live.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"okay"}}"""))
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
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        talk("Or should I cancel instead?")
        assertEquals(listOf(true, false), told)
    }

    /** The user began before the question was over, so their words are no answer. Then the voice model asks something else. */
    @Test fun anotherQuestionAfterWordsThatWereNoAnswerClosesIt() {
        ask()
        turns.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        talk(question)
        fire(1_000)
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
}
