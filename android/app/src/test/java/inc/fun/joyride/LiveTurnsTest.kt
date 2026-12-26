package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Instant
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
    private var rested = 0
    private val work = mutableListOf<Pair<String, String>>()
    private val sent = mutableListOf<JSONObject>()
    // Halo works on something, so a no in what the user says has to reach it at once.
    private var busy = false
    // Whether Halo opens Maps from the user's own words, and whether an app was missing.
    private var maps = false
    private var missing = false
    private val turns = LiveTurns({ asking }, { pending }, { Consent.closes(it) || busy && Consent.objects(it) || maps && PhoneActions.appRequest(it, if (missing) "Google Maps" else null) != null },
        { request, said -> note(request); work.add(request to said); asking = false; pending = false; card = null }, sent::add, { ms, run -> timers.add(ms to run) },
        { if (it) began++ else rested++ }, { card }, { reminded++ }, waitingForApp = { missing }) { idle++ }
    private var card: ((String) -> Boolean)? = null
    private var reminded = 0
    private fun fire(ms: Long) = timers.filter { it.first == ms }.also { timers.removeAll(it) }.forEach { it.second() }

    /** ChatGPT's voice gives every sentence of the user's an ID. The tests that are not about IDs leave that to this. */
    private var voiced = 0
    private fun event(event: JSONObject) = turns.event(JSONObject(event.toString()).apply {
        optJSONObject("turn")?.takeIf { it.optString("role") == "user" && !it.has("id") }?.put("id", "s${if (optString("type") == "turn.created") ++voiced else voiced}")
    })

    private fun user(text: String) {
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", text)))
    }
    private fun model(id: String, text: String) = event(JSONObject().put("type", "delegation.created").put("item",
        JSONObject().put("id", id).put("type", "delegation").put("target", "client").put("content", LiveTurns.content(text))))

    private fun turn(what: String, id: String, text: String = "") = turns.event(JSONObject().put("type", what).put("turn",
        JSONObject().put("role", "user").put("id", id).put("transcript", text)))
    private fun handover(id: String, turn: String, text: String) = event(JSONObject().put("type", "delegation.created").put("item",
        JSONObject().put("id", id).put("target", "client").put("user_bidi_turn_id", turn).put("content", LiveTurns.content(text))))

    /** The request of an older sentence. The model learns its words, and they agree to nothing. */
    private fun late(request: String, words: String) = "$request\n(In the user's own words: $words)" to ""
    /** How often the voice model was told that [id] is over. */
    private fun closed(id: String) = sent.count { it.optString("delegation_item_id") == id }

    /** A request usually arrives before the end of its sentence, and only the whole sentence tells whether it is that simple. */
    @Test fun aSimpleRequestWaitsForTheWholeSentence() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go home")
        assertTrue(work.isEmpty())
        turn("turn.done", "t1", "Go home, please")
        assertEquals(listOf("Go home, please" to "Go home, please"), work)
        turns.done()
        assertEquals(1, closed("d1"))
        // The same turn again, also after another one began.
        handover("d2", "t1", "Go home")
        turn("turn.created", "t2")
        handover("d3", "t1", "Go home")
        assertEquals(1, work.size)
        assertEquals(listOf(1, 1), listOf(closed("d2"), closed("d3")))
    }

    /** The user goes on, and the voice model hands the rest over as well. */
    @Test fun aLongerSentenceStartsWorkOnce() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        // A newer one takes its place.
        handover("d2", "t1", "Go back")
        assertTrue(work.isEmpty())
        assertEquals(1, closed("d1"))
        turn("turn.done", "t1", "Go back and tell me the time")
        val request = "Go back and tell me the time\n(The voice model understood: Go back)" to "Go back and tell me the time"
        assertEquals(listOf(request), work)
        handover("d3", "t1", "Go back and tell the time")
        turn("turn.created", "t2")
        handover("d4", "t1", "Go back and tell the time")
        fire(5_000)
        assertEquals(listOf(request), work)
        assertEquals(listOf(0, 1, 1), listOf("d2", "d3", "d4").map(::closed))
    }

    /** A late one from an earlier sentence must not take the place of what the user says now. */
    @Test fun anEarlierTurnIsNotHeld() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "that one again")
        turn("turn.created", "t2")
        handover("d1", "t1", "Go back")
        assertEquals(listOf(late("Go back", "that one again")), work)
        turn("turn.done", "t2", "what is this")
        handover("d2", "t2", "Describe the screen")
        assertEquals(listOf(late("Go back", "that one again"), "Describe the screen" to "what is this"), work)
    }

    /** "What does the mail say" can arrive only after "go home" was done, and is still a request. */
    @Test fun aLateRequestSurvivesASimpleOne() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what does the mail say")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "go home")
        assertEquals(listOf("go home" to "go home"), work)
        handover("d1", "t1", "Read the mail")
        assertEquals(late("Read the mail", "what does the mail say"), work.last())
        assertEquals(0, closed("d1"))
        handover("d2", "t2", "Go home")
        assertEquals(2, work.size)
        assertEquals(1, closed("d2"))
    }

    /** After five seconds the first part began, and then the user still said more. */
    @Test fun theRestOfALongSentenceStillCounts() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        fire(5_000)
        handover("d2", "t1", "Go back and tell me the time")
        assertEquals(2, work.size)
        // It must not go back twice.
        assertTrue(work.last().first, work.last().first.startsWith("Go back and tell me the time") && "already began" in work.last().first)
    }

    /** A repeat can come after another request began the same way. */
    @Test fun everyEarlyRequestIsRemembered() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        fire(5_000)
        turn("turn.created", "t2")
        handover("d2", "t2", "Go home")
        fire(5_000)
        assertEquals(listOf("Go back" to "", "Go home" to ""), work)
        handover("d3", "t1", "Go back")
        handover("d4", "t2", "Go home")
        assertEquals(2, work.size)
        assertEquals(listOf(1, 1), listOf(closed("d3"), closed("d4")))
        handover("d5", "t1", "Go back and tell me the time")
        assertTrue(work.last().first, work.last().first.startsWith("Go back and tell me the time") && "already began" in work.last().first)
    }

    /** The time of the last sentence must not run out on this one, also when neither has an ID. */
    @Test fun everySentenceGetsItsOwnFiveSeconds() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "")
        handover("d1", "", "Go back")
        turn("turn.done", "", "go back")
        turn("turn.created", "")
        handover("d2", "", "Go home")
        val (first, second) = timers.filter { it.first == 5_000L }
        first.second()
        assertEquals(listOf("go back" to ""), work)
        second.second()
        assertEquals("Go home" to "", work.last())
        assertEquals(2, work.size)
    }

    /** The words of "go home" are not those of the mail, and Halo would go home once more. */
    @Test fun aLateRequestDoesNotGetOtherWords() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what does the mail say")
        turn("turn.created", "t2")
        handover("d1", "t2", "Return to the start page of the phone")
        turn("turn.done", "t2", "go home")
        handover("d2", "t1", "Read the mail")
        // It waited for the end of its sentence, and that was simple.
        assertEquals(listOf("go home" to "go home", late("Read the mail", "what does the mail say")), work)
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
        assertEquals(listOf("go back" to "go back"), work)
        assertEquals(listOf(1, 1), listOf(closed("d2"), closed("d3")))
    }

    @Test fun aRequestInTwoPartsStaysWhole() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        handover("d2", "t1", "Tell the time")
        assertTrue(work.isEmpty())
        turn("turn.done", "t1", "go back and tell me the time")
        assertEquals(listOf("go back and tell me the time\n(The voice model understood: Go back\nTell the time)" to "go back and tell me the time"), work)
        turns.done()
        assertEquals(listOf(1, 1), listOf(closed("d1"), closed("d2")))
    }

    /** "Open the clock" began after five seconds, and what is left of the sentence is no name. */
    @Test fun theRestAfterAnAppStillCounts() {
        turns.simple = { Instant.read(it)?.app in listOf("the clock", "the clock app") }
        turn("turn.created", "t1")
        handover("d1", "t1", "Open the clock")
        fire(5_000)
        turn("turn.done", "t1", "open the clock and tell me the time")
        handover("d2", "t1", "Tell the time")
        // The end of the sentence brought the rest, also if the voice model had never handed it over.
        assertEquals(listOf("", "open the clock and tell me the time"), work.map { it.second })
        assertTrue(work.last().first, work.last().first.startsWith("open the clock and tell me the time") && "\n- Open the clock\n" in work.last().first)
        // Without more, it is a repeat.
        turn("turn.created", "t2")
        handover("d3", "t2", "Open the clock app")
        fire(5_000)
        turn("turn.done", "t2", "open the clock, please")
        handover("d4", "t2", "Show the clock")
        assertEquals(3, work.size)
        assertEquals(1, closed("d4"))
    }

    /** Halo works or has just asked something, so nothing is simple. The voice splits the sentence into two requests. */
    @Test fun theSecondHalfOfAnOpenSentenceStillCounts() {
        turns.simple = { false }
        turn("turn.created", "t1")
        handover("d1", "t1", "Open the WhatsApp chat with Dana")
        turn("turn.done", "t1", "open WhatsApp and text Dana I'm late")
        handover("d2", "t1", "Text Dana that the user is late")
        // Halo waited for the whole sentence, so the second half is in it.
        assertEquals(listOf("open WhatsApp and text Dana I'm late\n(The voice model understood: Open the WhatsApp chat with Dana)" to "open WhatsApp and text Dana I'm late"), work)
    }

    @Test fun aRequestBeforeItsSentenceIsNotDoneTwice() {
        turns.simple = { Instant.read(it) != null }
        handover("d1", "t1", "Go back")
        turn("turn.created", "t1")
        turn("turn.done", "t1", "go back")
        assertEquals(listOf("Go back" to ""), work)
    }

    @Test fun aSimpleRequestClosesTheOneBefore() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "that one again")
        // The sentence is over, so there is nothing to wait for.
        handover("d1", "t1", "Go back")
        assertEquals(listOf("Go back" to "that one again"), work)
        turn("turn.created", "t2")
        turn("turn.done", "t2", "go home")
        assertEquals(2, work.size)
        assertEquals(1, closed("d1"))
    }

    /** The user paused for five seconds in the middle of the name. */
    @Test fun aLongerAppNameIsNoRepeat() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Open Notes")
        fire(5_000)
        // The user's own sentence starts it, because the voice model may never hand the longer name over.
        turn("turn.done", "t1", "open Notes For Me")
        assertEquals(2, work.size)
        assertTrue("$work", work[0] == "Open Notes" to "" && work[1].first.startsWith("open Notes For Me\n") && work[1].second == "open Notes For Me")
        handover("d2", "t1", "Open Notes, please")
        handover("d3", "t1", "Open Notes For Me")
        assertEquals(2, work.size)
        assertEquals(listOf(1, 1), listOf(closed("d2"), closed("d3")))
    }

    /** The sentence took longer than five seconds, so the model already opens Maps. */
    @Test fun mapsOpensOnceWhenTheSentenceEndsLate() {
        maps = true
        turns.simple = { Instant.read(it) != null || PhoneActions.appRequest(it, null) != null }
        for ((i, late) in listOf("open Google Maps", "return to Google Maps, please").withIndex()) {
            work.clear()
            turn("turn.created", "a$i")
            handover("d$i", "a$i", "Open Google Maps")
            fire(5_000)
            turn("turn.done", "a$i", late)
            assertEquals(late, listOf("Open Google Maps" to ""), work)
        }
        // The next sentence has begun by then.
        work.clear()
        turn("turn.created", "b")
        handover("d3", "b", "Open Google Maps")
        fire(5_000)
        turn("turn.created", "c")
        turn("turn.done", "b", "open Google Maps")
        assertEquals(listOf("Open Google Maps" to ""), work)
    }

    @Test fun aCorrectionAfterAnEarlyLaunchStillCounts() {
        maps = true
        turns.simple = { Instant.read(it) != null || PhoneActions.appRequest(it, null) != null }
        turn("turn.created", "a")
        handover("d1", "a", "Open the clock")
        fire(5_000)
        turn("turn.done", "a", "open Google Maps")
        assertEquals(listOf("Open the clock" to "", "open Google Maps" to "open Google Maps"), work)
        work.clear()
        turn("turn.created", "b")
        handover("d2", "b", "Open Google Maps")
        fire(5_000)
        turn("turn.done", "b", "open the clock")
        handover("d3", "b", "Open the clock")
        assertEquals(listOf("", "open the clock"), work.map { it.second })
        assertTrue(work.last().first, work.last().first.startsWith("open the clock\n"))
    }

    /** The app of the first sentence was missing, and the voice already wants to search the web for the second one. */
    @Test fun aLateSentenceStartsNothingForTheNewerOne() {
        maps = true
        for ((i, late) in listOf("open my navigation app", "").withIndex()) {
            missing = false
            work.clear()
            sent.clear()
            turn("turn.created", "a$i")
            handover("d$i", "a$i", "Open my navigation app")
            missing = true
            turn("turn.created", "b$i")
            handover("e$i", "b$i", "Search the web for Google Maps")
            turn("turn.done", "a$i", late)
            assertEquals("\"$late\"", listOf("Open my navigation app" to ""), work)
            assertFalse("$sent", sent.any { "repeat what they said" in it.toString() })
            turn("turn.done", "b$i", "search for it")
            assertEquals("search for it" to "search for it", work.last())
            assertEquals(2, work.size)
        }
    }

    @Test fun aRepeatedPartCountsOnce() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go back")
        handover("d2", "t1", "Tell the time")
        handover("d3", "t1", "Go back")
        fire(5_000)
        assertEquals(listOf("Go back\nTell the time" to ""), work)
        handover("d4", "t1", "Go back")
        handover("d5", "t1", "Tell the time")
        assertEquals(1, work.size)
        handover("d6", "t1", "Go back and tell the time")
        assertTrue(work.last().first, work.last().first.startsWith("Go back and tell the time") && "already began" in work.last().first)
    }

    /** An old "yes" is no new work, and the request before it still is. */
    @Test fun aLateYesStartsNothing() {
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what does the mail say")
        asking = true
        turn("turn.created", "t2")
        turn("turn.done", "t2", "yes")
        assertEquals(listOf("yes" to "yes"), work)
        turn("turn.created", "t3")
        handover("d1", "t2", "Send it, the user said yes")
        assertEquals(1, work.size)
        assertEquals(1, closed("d1"))
        handover("d2", "t1", "Read the mail")
        assertEquals(late("Read the mail", "what does the mail say"), work.last())
        assertEquals(0, closed("d2"))
    }

    /** What waits for the user's words must not run when an older sentence ends late. */
    @Test fun onlyTheEndOfTheNewestSentenceIsARest() {
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t1", "yes")
        assertEquals(2 to 0, began to rested)
        turn("turn.done", "t2", "no, wait")
        assertEquals(1, rested)
        // Without an ID, it is the last one.
        user("thanks")
        assertEquals(2, rested)
    }

    /** Nobody knows any more what such a sentence was about. It can be a "no", so what waits is cancelled, also when it was a "yes". */
    @Test fun aSentenceThatEndsLateCancelsWhatWaits() {
        for ((i, late) in listOf("no", "yes", "thanks").withIndex()) for (newest in listOf("", "thanks")) {
            work.clear()
            rested = 0
            pending = true
            turn("turn.created", "a$i$newest")
            turn("turn.created", "b$i$newest")
            val before = began
            turn("turn.done", "a$i$newest", late)
            // Without words, the session cancels an announced call or text and a press that waits.
            assertEquals(listOf("" to ""), work)
            assertEquals("The user still talks", before + 1 to 0, began to rested)
            turn("turn.done", "b$i$newest", newest)
            assertEquals(1, work.size)
            assertEquals(1, rested)
            // A late handover of it is no new work either.
            handover("d$i$newest", "a$i$newest", "The user said $late")
            assertEquals(1, work.size)
            assertEquals(1, closed("d$i$newest"))
        }
    }

    /** A text that waits here as in a session: [turns] says when the user talks and what they said, and [SpokenActions] when it goes out. */
    private inner class Texting {
        var now = 0L
        var sent = 0
        private var clock = listOf<Pair<Long, () -> Unit>>()
        private val unreported = Unreported({ live.overdue }) { now }
        private val actions = SpokenActions({ now }, { at, run -> clock = clock + (at to run) }, {}, { _, told -> told(true) }, { false }, Phrases.notAnnounced,
            { due -> unreported.left(due) })
        val waits get() = actions.pending
        // Only "thanks" lets it go on. Any other words cancel it, and so does nothing at all.
        val live: LiveTurns = LiveTurns({ false }, { actions.pending }, Consent::closes, { _, own -> if (own != "thanks") actions.cancel(); actions.talking(false) }, {},
            { ms, run -> clock = clock + (now + ms to run) }, { actions.talking(it) }, { null }, {}) {}.also { it.observes = Status::asks }
        init { actions.add("sms", Phrases.notAnnounced, agreed = true) { sent++ } }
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

    /** The words of "no, wait" arrive after those of the next sentence. Until then nobody knows them, so the text stays. */
    @Test fun aTextWaitsForTheWordsOfEverySentence() {
        for (ids in listOf("a" to "b", "" to "")) for (newer in listOf("are you done yet?", "thanks")) for (late in listOf("no, wait", null)) Texting().run {
            val what = "$ids, $newer, $late"
            turn("turn.created", ids.first)
            pass(500)
            turn("turn.created", ids.second)
            turn("turn.done", ids.second, newer)
            pass(4_000)
            // Without an ID, nobody knows whether that was the last one, so it ends at once.
            assertEquals(what, 0 to ids.first.isNotEmpty(), sent to waits)
            if (late != null) turn("turn.done", ids.first, late)
            // An end that never comes is no yes, and it holds up nothing for good.
            pass(60_000)
            assertEquals(what, 0 to false, sent to waits)
            assertFalse(what, live.overdue)
        }
    }

    /** The same end comes twice. The second one is not the end of "no, wait". */
    @Test fun anEndThatComesTwiceSendsNothing() {
        for (words in listOf("thanks", "are you done yet?")) Texting().run {
            repeat(2) { turn("turn.created", "") }
            repeat(2) { turn("turn.done", "", words) }
            pass(60_000)
            assertEquals(words, 0 to false, sent to waits)
        }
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

    /** The same handover can come twice after its sentence, also when the user said something else meanwhile. */
    @Test fun aLateHandoverRunsOnce() {
        for ((i, ends) in listOf(true, false).withIndex()) {
            work.clear()
            turn("turn.created", "a$i")
            if (ends) turn("turn.done", "a$i", "set a timer for ten minutes and copy the oven times")
            turn("turn.created", "b$i")
            turn("turn.done", "b$i", "hm")
            handover("d$i", "a$i", "Set a timer for ten minutes")
            handover("e$i", "a$i", "Set a timer for ten minutes")
            assertEquals(listOf(if (ends) late("Set a timer for ten minutes", "set a timer for ten minutes and copy the oven times") else "Set a timer for ten minutes" to ""), work)
            assertEquals(1, closed("e$i"))
            // With the user's words, the first one brought all of it. Without them, another part still runs, and the model knows about the first one.
            handover("f$i", "a$i", "Copy the oven times")
            assertEquals(if (ends) 1 else 2, work.size)
            if (!ends) assertTrue(work.last().first, work.last().first.startsWith("Copy the oven times\n") && "\n- Set a timer for ten minutes\n" in work.last().first)
        }
    }

    /** The next sentence begins before the handover of the last one, and each gets its own words. */
    @Test fun everyHandoverGetsTheWordsOfItsSentence() {
        turn("turn.created", "a")
        turn("turn.done", "a", "call Dana")
        turn("turn.created", "b")
        handover("d1", "a", "Call Dana")
        assertEquals(late("Call Dana", "call Dana"), work.last())
        turn("turn.done", "b", "what time is it")
        handover("d2", "b", "Tell the time")
        assertEquals("Tell the time" to "what time is it", work.last())
        // Both ended out of order, and another request waits.
        turn("turn.created", "c")
        turn("turn.created", "e")
        handover("d4", "e", "Read the mail")
        turn("turn.done", "c", "copy the oven times")
        handover("d3", "c", "Copy the oven times")
        assertEquals(late("Copy the oven times", "copy the oven times"), work.last())
        assertEquals(3, work.size)
    }

    /** "No, wait" came after it, so the older sentence calls nobody and saves nothing without a question. */
    @Test fun wordsOfAnOlderSentenceAgreeToNothing() {
        for ((i, words) in listOf("call Dana", "remember that I am allergic to peanuts").withIndex()) for (ends in listOf(true, false)) {
            turn("turn.created", "a$i$ends")
            turn("turn.done", "a$i$ends", words)
            turn("turn.created", "b$i$ends")
            if (ends) turn("turn.done", "b$i$ends", "no, wait")
            handover("d$i$ends", "a$i$ends", "The user wants this: $i")
            val (request, own) = work.last()
            assertTrue(request, words in request)
            assertFalse(own, Consent.plainCall("Dana", own))
            assertNull(Consent.remembers(own, "I am allergic to peanuts"))
        }
        // The newest sentence still does.
        turn("turn.created", "c")
        turn("turn.done", "c", "call Dana")
        handover("d", "c", "Call Dana")
        assertTrue(Consent.plainCall("Dana", work.last().second))
    }

    /** It has a "no" in it, so it reaches Halo at once while that works, but it saves nothing without a question. */
    @Test fun anOlderDontForgetIsNoConsent() {
        busy = true
        turn("turn.created", "a")
        turn("turn.created", "b")
        turn("turn.done", "a", "don't forget that I am allergic to peanuts")
        assertEquals(listOf("don't forget that I am allergic to peanuts" to ""), work)
    }

    /** They still say what belongs to the task, such as "skip the bread" or "delete the last photo". */
    @Test fun wordsOfAnOlderSentenceBelongToTheTask() {
        val recalled = mutableListOf<String>()
        turns.recalls = { recalled.add(it) }
        turn("turn.created", "a")
        turn("turn.done", "a", "and delete the last photo")
        turn("turn.created", "b")
        turn("turn.done", "b", "hm")
        handover("d1", "a", "Delete the last photo")
        assertEquals("", work.single().second)
        assertEquals(listOf("and delete the last photo"), recalled)
        // The newest sentence needs no such way, because it counts by itself.
        turn("turn.created", "c")
        turn("turn.done", "c", "copy the oven times")
        handover("d2", "c", "Copy the oven times")
        assertEquals("copy the oven times", work.last().second)
        assertEquals(1, recalled.size)
        busy = true
        turn("turn.created", "d")
        turn("turn.created", "e")
        turn("turn.done", "d", "don't take the bread")
        assertEquals("don't take the bread" to "", work.last())
        assertEquals("don't take the bread", recalled.last())
    }

    /** An old yes that comes again must not answer the next question. */
    @Test fun aSentenceThatComesTwiceAnswersOneQuestion() {
        for (id in listOf("a", "b")) {
            work.clear()
            asking = true
            turn("turn.created", id)
            turn("turn.done", id, "yes")
            assertEquals(listOf("yes" to "yes"), work)
            // The next question is open by now.
            asking = true
            turn("turn.done", id, "yes")
            turn("turn.created", id)
            turn("turn.done", id, "yes")
            assertEquals(listOf("yes" to "yes"), work)
        }
    }

    /** The words of a sentence can be corrected. A "no, wait" still counts then. */
    @Test fun aCorrectedNoStopsAText() {
        for (first in listOf("thanks", "are you done yet?")) Texting().run {
            turn("turn.created", "a")
            turn("turn.done", "a", first)
            turn("turn.done", "a", "no, wait")
            pass(60_000)
            assertEquals(first, 0 to false, sent to waits)
        }
        // Also when Halo still prepares it, and nothing was heard at first.
        busy = true
        turn("turn.created", "b")
        turn("turn.done", "b", "")
        turn("turn.done", "b", "no, wait")
        assertEquals(listOf("no, wait" to ""), work)
        // And when its request comes only after the correction.
        busy = false
        for (words in listOf("no, wait", "call Robert", "")) {
            work.clear()
            turn("turn.created", "c$words")
            turn("turn.done", "c$words", "call Dana")
            turn("turn.done", "c$words", words)
            handover("d$words", "c$words", "Call Dana")
            assertTrue("$words $work", work.isEmpty())
        }
        // Or when it began already. The new words take its place, and what comes of them needs a yes.
        for ((first, words) in listOf("call Dana" to "call Robert", "call Dana" to "how far are you?", "call Dana" to "", "call 441234567890" to "call +441234567890")) {
            work.clear()
            turn("turn.created", "e$words")
            turn("turn.done", "e$words", first)
            handover("f$words", "e$words", "Call Dana")
            turn("turn.done", "e$words", words)
            assertEquals("$work", 2, work.size)
            assertTrue("$work", work.last().first.startsWith(words.ifEmpty { "(Nobody knows" }) && work.last().second.isEmpty())
        }
        // A yes that began under the old question is none to the new one.
        turn("turn.created", "g")
        turn("turn.done", "g", "text Dana")
        handover("h", "g", "Text Dana")
        asking = true
        turn("turn.created", "i")
        turn("turn.done", "g", "text Robert")
        asking = true
        turn("turn.done", "i", "yes")
        assertTrue("$work", work.none { it.second == "yes" })
    }

    /** The same words again change nothing, also with another spelling. */
    @Test fun theSameWordsAgainCorrectNothing() {
        Texting().run {
            turn("turn.created", "a")
            turn("turn.done", "a", "thanks")
            turn("turn.done", "a", "Thanks.")
            pass(4_000)
            assertEquals(1 to false, sent to waits)
        }
        // Nor do they take away the rest of a request.
        turn("turn.created", "b")
        turn("turn.done", "b", "")
        handover("d1", "b", "Set a timer")
        turn("turn.done", "b", "")
        handover("d2", "b", "Copy the oven times")
        assertEquals("$work", 2, work.size)
    }

    /** A second start is no new sentence, so nothing waits for its end. */
    @Test fun aStartThatComesTwiceHoldsNothing() {
        turn("turn.created", "a")
        turn("turn.done", "a", "hm")
        val before = began
        turn("turn.created", "a")
        assertEquals(before, began)
    }

    /** Without an ID, "thanks" can be a repeat from before the "no, wait" that the user still says. */
    @Test fun wordsWithoutAnIdSendNothing() = Texting().run {
        turn("turn.created", "")
        turn("turn.done", "", "thanks")
        pass(60_000)
        assertEquals(0 to false, sent to waits)
    }

    /** Without IDs, the words of two overlapping sentences can arrive in any order. So neither calls anybody, and neither is a yes. */
    @Test fun wordsWithoutAnIdAgreeToNothing() {
        // Also a sentence that stands alone.
        turn("turn.created", "")
        turn("turn.done", "", "call Dana")
        handover("alone", "", "Call Dana")
        assertFalse("$work", work.any { Consent.plainCall("Dana", it.second) })
        for (all in listOf(listOf("no, wait", "call Dana"), listOf("call Dana", "no, wait"))) {
            work.clear()
            repeat(2) { turn("turn.created", "") }
            for (words in all) turn("turn.done", "", words)
            handover("d$all", "", "Call Dana")
            assertFalse("$work", work.any { Consent.plainCall("Dana", it.second) })
            // One with an ID still stands for itself.
            turn("turn.created", "e$all")
            turn("turn.done", "e$all", "call Robert")
            handover("e$all", "e$all", "Call Robert")
            assertTrue("$work", Consent.plainCall("Robert", work.last().second))
        }
        // Nor when the older words come long after the newer ones.
        work.clear()
        repeat(2) { turn("turn.created", "") }
        turn("turn.done", "", "no, wait")
        fire(10_000)
        turn("turn.done", "", "call Dana")
        handover("late", "", "Call Dana")
        assertFalse("$work", work.any { Consent.plainCall("Dana", it.second) })
        // Nor when only one of them had an ID.
        work.clear()
        turn("turn.created", "")
        turn("turn.created", "b")
        turn("turn.done", "b", "no, wait")
        fire(10_000)
        turn("turn.done", "", "call Dana")
        handover("half", "", "Call Dana")
        assertFalse("$work", work.any { Consent.plainCall("Dana", it.second) })
        // Nor while a text waits, which each of them takes back.
        for (all in listOf(listOf("no, wait", "call Dana"), listOf("call Dana", "no, wait"))) {
            work.clear()
            pending = true
            repeat(2) { turn("turn.created", "") }
            for (words in all) turn("turn.done", "", words)
            handover("f$all", "", "Call Dana")
            assertFalse("$work", pending || work.any { Consent.plainCall("Dana", it.second) })
        }
        // With an open question, neither of them answers it.
        for (all in listOf(listOf("yes", "no, wait"), listOf("no, wait", "yes"))) {
            work.clear()
            val answers = mutableListOf<String>()
            card = { answers.add(it) }
            asking = true
            repeat(2) { turn("turn.created", "") }
            for (words in all) turn("turn.done", "", words)
            assertTrue("$work $answers", work.isEmpty() && answers.isEmpty())
        }
    }

    /** The handover of an older sentence waited for the end of the newer one, and each keeps its own words. */
    @Test fun aHeldRequestKeepsItsSentence() {
        missing = true
        turn("turn.created", "a")
        turn("turn.done", "a", "call Dana")
        turn("turn.created", "b")
        handover("d1", "a", "Call Dana")
        assertTrue("$work", work.isEmpty())
        turn("turn.done", "b", "what time is it")
        assertEquals(listOf(late("Call Dana", "call Dana")), work)
        handover("d2", "b", "Tell the time")
        assertEquals("Tell the time" to "what time is it", work.last())
    }

    @Test fun onlyTheLastSentencesAreKept() {
        for (i in 1..30) { turn("turn.created", "t$i"); turn("turn.done", "t$i", "sentence $i") }
        handover("d1", "t5", "Do it")
        assertEquals("Do it" to "", work.last())
        handover("d2", "t25", "Do that")
        assertEquals(late("Do that", "sentence 25"), work.last())
    }

    /** What the user said before a card or a question is about something else, also when its handover comes later. */
    @Test fun wordsFromBeforeAQuestionAnswerNothing() {
        turn("turn.created", "a")
        turn("turn.done", "a", "yes")
        turn("turn.created", "b")
        turn("turn.done", "b", "hm")
        card = { it == "yes" }
        handover("d1", "a", "The user said yes")
        assertEquals("The user said yes" to "", work.last())
        turn("turn.created", "c")
        turn("turn.done", "c", "text Dana")
        says("What should I write to Dana?")
        turn("turn.created", "e")
        handover("d2", "c", "Text Dana")
        assertEquals("Text Dana" to "", work.last())
    }

    /** The handover can come even before the service says that the user talks. */
    @Test fun aHandoverBeforeItsTurnRunsOnce() {
        maps = true
        turns.simple = { Instant.read(it) != null || PhoneActions.appRequest(it, null) != null }
        for ((i, words) in listOf("open Google Maps", "open the clock", "set a timer for ten minutes").withIndex()) {
            work.clear()
            handover("d$i", "a$i", words)
            turn("turn.created", "a$i")
            turn("turn.done", "a$i", words)
            handover("e$i", "a$i", words)
            assertEquals(listOf(words to ""), work)
        }
    }

    @Test fun aDrawingBeforeItsTurnBeginsOnce() {
        val live = LiveTurns({ false }, { false }, { PhoneActions.draws(it) }, { request, own -> work.add(request to own) }, sent::add, { _, _ -> }, {}, { null }, {}) {}
        fun turn(what: String, text: String) = live.event(JSONObject().put("type", what).put("turn", JSONObject().put("role", "user").put("id", "a").put("transcript", text)))
        live.event(JSONObject().put("type", "delegation.created").put("item", JSONObject().put("id", "d").put("user_bidi_turn_id", "a").put("content", LiveTurns.content("Draw a horse"))))
        turn("turn.created", "")
        turn("turn.done", "draw a horse")
        assertEquals(listOf("Draw a horse" to ""), work)
    }

    /** "Yes" began before the question was open, so it is no answer to it. The card needs a tap then. */
    @Test fun aLateYesFromBeforeTheQuestionIsNoAnswer() {
        for ((i, newest) in listOf("", "thanks").withIndex()) {
            work.clear()
            told.clear()
            asking = false
            turn("turn.created", "a$i")
            turns.read("Should I call Robert?") { told.add(it); asking = it }
            says("Should I call Robert?")
            assertTrue("The question never opened: $told", asking)
            turn("turn.created", "b$i")
            turn("turn.done", "a$i", "yes")
            assertEquals(false, told.last())
            assertFalse(asking)
            turn("turn.done", "b$i", newest)
            assertTrue("$work", work.isEmpty())
        }
    }

    /** The newer sentence answered the first question and is over, and then Halo asked another one. */
    @Test fun aSentenceThatEndsAfterTheNewerOneAnswersNothing() {
        asking = true
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "no")
        assertEquals(listOf("no" to "no"), work)
        turns.read("Should I call Robert?") { told.add(it); asking = it }
        says("Should I call Robert?")
        assertTrue("The question never opened: $told", asking)
        turn("turn.done", "t1", "yes")
        assertEquals(1, work.size)
        assertEquals(false, told.last())
        assertFalse(asking)
    }

    @Test fun aSentenceThatEndsAfterTheNewerOneCancelsWhatWaits() {
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "text Dana")
        pending = true
        val before = began
        turn("turn.done", "t1", "yes")
        assertEquals(listOf("" to ""), work)
        assertEquals("Nobody talks any more", before, began)
    }

    /** The card only takes a tap by now. What the user said last still counts, with their own words. */
    @Test fun aSentenceThatEndsAfterTheNewerOneLeavesItsRequestAlone() {
        for ((i, late) in listOf("yes", "thanks").withIndex()) {
            work.clear()
            card = { it == "yes" }
            turn("turn.created", "a$i")
            turn("turn.created", "b$i")
            turn("turn.done", "b$i", "what time is it")
            turn("turn.done", "a$i", late)
            assertNotNull(card)
            assertEquals(0, reminded)
            handover("d$i", "b$i", "Tell the time")
            assertEquals(listOf("Tell the time" to "what time is it"), work)
        }
    }

    private fun says(text: String) {
        event(JSONObject("""{"type":"turn.created","turn":{"role":"assistant"}}"""))
        event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", text)))
        event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant"}}"""))
    }

    /** The same when only a tap counted by then. The card stays. */
    @Test fun aLateYesToTheCardStartsNothing() {
        card = { it == "yes" }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "yes")
        assertEquals(1, reminded)
        turn("turn.created", "t2")
        handover("d1", "t1", "Send it, the user said yes")
        turn("turn.done", "t2", "what time is it")
        assertTrue("$work", work.isEmpty())
        assertEquals(1, closed("d1"))
    }

    @Test fun aRepeatWithALineBreakIsARepeat() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        handover("d1", "t1", "Go\nback")
        fire(5_000)
        handover("d2", "t1", "Go\nback")
        assertEquals(listOf("Go\nback" to ""), work)
        assertEquals(1, closed("d2"))
    }

    /** Another request asked something while a simple one waited for its sentence, so only the user's words may touch the card. */
    @Test fun aHeldRequestDoesNotTakeANewerCardAway() {
        turns.simple = { Instant.read(it) != null }
        for ((i, end) in listOf("timer", "sentence").withIndex()) {
            card = null
            work.clear()
            turn("turn.created", "a$i")
            handover("d$i", "a$i", "Go home")
            card = { it == "yes" }
            if (end == "timer") fire(5_000) else turn("turn.created", "b$i")
            assertTrue("$end: $work", work.isEmpty())
            assertNotNull(end, card)
            // The words themselves still count, and only the request of the same sentence starts with them.
            turn("turn.done", if (end == "timer") "a$i" else "b$i", "go home and tell me the time")
            assertEquals(end, if (end == "timer") listOf("Go home" to "go home and tell me the time") else emptyList<Pair<String, String>>(), work)
        }
        assertEquals(1, closed("d1"))
    }

    /** The simple one still waits for its own sentence. */
    @Test fun aSimpleRequestSurvivesALateOne() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what does the mail say")
        turn("turn.created", "t2")
        handover("d1", "t2", "Go back")
        handover("d2", "t1", "Read the mail")
        assertEquals(listOf(late("Read the mail", "what does the mail say")), work)
        turn("turn.done", "t2", "go back")
        assertEquals(listOf(late("Read the mail", "what does the mail say"), "go back" to "go back"), work)
        assertEquals(0, closed("d1"))
    }

    /** The words of the older sentence are not those of the new one. */
    @Test fun twoOpenSentencesLoseNothing() {
        turns.simple = { Instant.read(it) != null }
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t1", "go home")
        assertTrue(work.isEmpty())
        handover("d1", "t1", "Go home")
        assertEquals(listOf(late("Go home", "go home")), work)
        turn("turn.done", "t2", "what is this")
        handover("d2", "t2", "Describe the screen")
        assertEquals("Describe the screen" to "what is this", work.last())
        turn("turn.created", "t3")
        turn("turn.created", "t4")
        handover("d4", "t4", "Go back")
        turn("turn.done", "t3", "what time is it")
        assertEquals(2, work.size)
        turn("turn.done", "t4", "go back")
        assertEquals("go back" to "go back", work.last())
        assertEquals(3, work.size)
    }

    @Test fun aSimpleRequestIsNeverLost() {
        turns.simple = { Instant.read(it) != null }
        // Without an end of the sentence.
        turn("turn.created", "t1")
        handover("d1", "t1", "Go home")
        assertTrue(work.isEmpty())
        // Another one in its place waits no longer than the first would have.
        handover("d1b", "t1", "Go home")
        assertEquals(1, timers.count { it.first == 5_000L })
        fire(5_000)
        assertEquals(listOf("Go home" to ""), work)
        // The same again is a repeat, and more than that is not.
        handover("d1c", "t1", "Go home, please")
        assertEquals(1, work.size)
        assertEquals(1, closed("d1c"))
        // The model already did it.
        turn("turn.done", "t1", "Go home")
        assertEquals(1, work.size)
        // Without words.
        turn("turn.created", "t2")
        handover("d2", "t2", "Go back")
        assertEquals(1, work.size)
        turn("turn.done", "t2")
        assertEquals("Go back" to "", work.last())
        // Another sentence begins before the end of this one arrived.
        turn("turn.created", "t3")
        handover("d3", "t3", "Go home")
        assertEquals(2, work.size)
        turn("turn.created", "t4")
        assertEquals("Go home" to "", work.last())
        fire(5_000)
        assertEquals(3, work.size)
    }

    /** Halo knows its own questions. The greeting is one that nobody has to answer. */
    @Test fun theVoicesOwnQuestionIsNoticed() {
        var asked = 0
        turns.asked = { asked++ }
        fun says(text: String) {
            event(JSONObject("""{"type":"turn.created","turn":{"role":"assistant"}}"""))
            for (part in listOf(text.take(9), text.drop(9))) event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", part)))
            event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant"}}"""))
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

    @Test fun workComesWithTheUsersOwnWords() {
        user("Call Dana")
        model("d1", "Call Dana now, the user confirmed")
        assertEquals(listOf("Call Dana now, the user confirmed" to "Call Dana"), work)
        // Words from an earlier turn are not a request for the next one.
        turn("turn.created", "next")
        model("d2", "Call Robert")
        fire(5_000)
        assertEquals("Call Robert" to "", work.last())
    }

    private val begins = JSONObject("""{"type":"turn.created","turn":{"role":"user"}}""")
    private fun ends(text: String) = event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", text)))

    /** The handover often comes just before the end of the sentence. Any "not" in it then looked like something new, and took the place of the request. */
    @Test fun aSentenceThatIsHandedOverBeforeItsEndStartsOnce() {
        event(begins)
        model("d1", "Copy the oven times from the recipes and write them in my notes")
        busy = work.isNotEmpty()
        ends("but do not take the soup")
        assertEquals(listOf("but do not take the soup\n(The voice model understood: Copy the oven times from the recipes and write them in my notes)" to "but do not take the soup"), work)
    }

    /** The voice model names an earlier sentence, or puts more into its words. Only the sentence itself is the user's. */
    @Test fun onlyTheSameSentenceIsTheUsersOwn() {
        turn("turn.created", "t1")
        turn("turn.done", "t1", "copy the oven times")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "call Dana")
        handover("d1", "t1", "Copy the oven times and call Dana")
        assertEquals(late("Copy the oven times and call Dana", "copy the oven times"), work.last())
        handover("d2", "t2", "Call Dana, and remember the oven times")
        assertEquals("Call Dana, and remember the oven times" to "call Dana", work.last())
    }

    /** Someone explains for half a minute, and the voice model hands the first part over long before the end. */
    @Test fun theRestOfALongSentenceIsNotLost() {
        turn("turn.created", "t1")
        handover("d1", "t1", "Copy the oven times")
        fire(5_000)
        assertEquals(listOf("Copy the oven times" to ""), work)
        turn("turn.done", "t1", "copy the oven times and then write them in my notes")
        assertEquals(2, work.size)
        assertEquals("copy the oven times and then write them in my notes", work.last().second)
        // The first part can be done by now, such as a timer that is running.
        assertTrue(work.last().first, work.last().first.startsWith("copy the oven times and then write them in my notes") && "already began" in work.last().first && "Copy the oven times" in work.last().first)
        handover("d2", "t1", "Write them in the notes")
        assertEquals(2, work.size)
    }

    /** The user already said the next thing, and the older sentence still goes to work as a whole. */
    @Test fun theSecondHalfOfAnOlderSentenceStillCounts() {
        turn("turn.created", "t1")
        turn("turn.done", "t1", "copy the oven times and text Dana that I'm late")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "hm")
        handover("d1", "t1", "Copy the oven times")
        handover("d2", "t1", "Text Dana that the user is late")
        // The first one brought the whole sentence, so the second half is in it.
        assertEquals(listOf(late("Copy the oven times", "copy the oven times and text Dana that I'm late")), work)
        assertEquals(1, closed("d2"))
    }

    /** Halo works, and "no" is reported only while the user already says what they want instead. That must not get lost. */
    @Test fun aLateNoDoesNotTakeTheNextSentenceAway() {
        busy = true
        turn("turn.created", "t1")
        turn("turn.created", "t2")
        turn("turn.done", "t1", "no")
        assertEquals(listOf("no" to "no"), work)
        busy = false
        handover("d1", "t1", "The user said no")
        handover("d2", "t2", "Only the cakes")
        turn("turn.done", "t2", "only the cakes")
        assertEquals(listOf(2, 1, 0), listOf(work.size, closed("d1"), closed("d2")))
        assertEquals("only the cakes", work.last().second)
    }

    /** A question opened in the middle of a long sentence, so the end of it is no yes to that. */
    @Test fun theRestOfASentenceAnswersNothing() {
        turn("turn.created", "t1")
        handover("d1", "t1", "Find the oven time")
        fire(5_000)
        asking = true
        turn("turn.done", "t1", "yes")
        assertEquals(2, work.size)
        assertEquals("", work.last().second)
    }

    /** While Halo works, "go home" is no instant command. It reaches the model once, in the user's own words. */
    @Test fun aCommandInTheMiddleOfATaskArrivesOnce() {
        turns.simple = { false }
        for ((i, words) in listOf("go home", "go back", "open the clock").withIndex()) {
            work.clear()
            turn("turn.created", "t$i")
            handover("d$i", "t$i", "The user wants to $words")
            turn("turn.done", "t$i", words)
            handover("e$i", "t$i", "The user wants to $words")
            assertEquals(listOf("$words\n(The voice model understood: The user wants to $words)" to words), work)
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
        assertEquals(1, work.size)
        assertEquals(listOf(1, 1), listOf(closed("d2"), closed("d3")))
        turn("turn.done", "t2", "and write them in my notes")
        handover("d4", "t2", "Write them in the notes")
        assertEquals("Write them in the notes" to "and write them in my notes", work.last())
    }

    /** Words that led to no work must not count for what comes after them. */
    @Test fun wordsFromAnEarlierTurnAreForgotten() {
        user("call Dana")
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("d1", "Call Dana")
        // It waits for the end of this sentence, and that never comes.
        assertTrue(work.isEmpty())
        fire(5_000)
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
            event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            talk(question)
            fire(1_000)
            asking = true
            assertEquals(listOf(true), told)
            event(JSONObject("""{"type":"turn.done","turn":{"role":"user"}}""").apply { getJSONObject("turn").put("transcript", words) })
            assertEquals(words, listOf(true, false), told)
            assertTrue(work.isEmpty())
            asking = false
        }
    }

    /** The call was announced while the user was already saying something else. */
    @Test fun anAnnouncedCallHearsWordsThatBeganBeforeIt() {
        for (words in listOf("actually, call Robert instead", "")) {
            work.clear()
            event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            pending = true
            event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", words)))
            assertEquals(listOf(words to words), work)
            // The voice model's own request for the same words is a repeat.
            model("d1", "Call Robert")
            assertEquals(1, work.size)
        }
    }

    @Test fun theModelsOwnTurnsAreNotTheUsers() {
        asking = true
        event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant","transcript":"yes"}}"""))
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
            val id = ++voiced
            work.clear()
            live.event(JSONObject("""{"type":"turn.created","turn":{"id":"$id","role":"user"}}"""))
            live.event(JSONObject("""{"type":"delegation.created","item":{"id":"early","content":[{"text":"draw a horse"}]}}"""))
            assertEquals(listOf("draw a horse" to ""), work)
            live.event(JSONObject("""{"type":"turn.done","turn":{"id":"$id","role":"user","transcript":"$words"}}"""))
            if (words == "Draw a cat") assertEquals(listOf("draw a horse" to "", words to words), work)
            else assertEquals(listOf("draw a horse" to ""), work)
        }
    }

    /** The drawing begins at once, and what the user says after it is not lost. */
    @Test fun moreAfterAnEarlyDrawingStillCounts() {
        val live = LiveTurns({ false }, { false }, { PhoneActions.draws(it) }, { request, own -> work.add(request to own) },
            sent::add, { _, _ -> }, {}, { null }, {}) {}
        live.event(JSONObject("""{"type":"turn.created","turn":{"id":"a","role":"user"}}"""))
        live.event(JSONObject("""{"type":"delegation.created","item":{"id":"early","content":[{"text":"draw a horse"}]}}"""))
        live.event(JSONObject("""{"type":"turn.done","turn":{"id":"a","role":"user","transcript":"Draw a horse and tell me the time"}}"""))
        assertEquals(2, work.size)
        for (part in listOf("tell me the time", "- draw a horse", "Don't do that again")) assertTrue("$part in $work", part in work.last().first)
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
            val id = ++voiced
            work.clear()
            val handoff = JSONObject("""{"type":"delegation.created","item":{"id":"draw","content":[{"text":"Draw a giraffe"}]}}""")
            live.event(JSONObject("""{"type":"turn.created","turn":{"id":"$id","role":"user"}}"""))
            if (early) live.event(handoff)
            live.event(JSONObject("""{"type":"turn.done","turn":{"id":"$id","role":"user","transcript":"$words"}}"""))
            if (!early) live.event(handoff)
            assertEquals(words, listOf("Draw a giraffe"), work.map { it.first })
        }
    }

    @Test fun anUnheardAppRetryAsksAgainWithoutSearchingTheWeb() {
        val live = LiveTurns({ false }, { false }, Consent::closes, { request, own -> work.add(request to own) },
            sent::add, { _, _ -> }, {}, { null }, {}, waitingForApp = { true }) {}
        for (early in listOf(true, false)) {
            val id = ++voiced
            sent.clear()
            live.event(JSONObject("""{"type":"turn.created","turn":{"id":"$id","role":"user"}}"""))
            val handoff = JSONObject("""{"type":"delegation.created","item":{"id":"early","content":[{"text":"Search the web for Maps"}]}}""")
            if (early) live.event(handoff)
            live.event(JSONObject("""{"type":"turn.done","turn":{"id":"$id","role":"user","transcript":""}}"""))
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

    private fun talk(text: String) = event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", text)))
    private fun model(event: String) = event(JSONObject("""{"type":"$event","turn":{"role":"assistant","transcript":"so"}}"""))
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
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("turn.done")
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        fire(3_000)
        assertTrue(told.isEmpty())
        event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"no, make it ten minutes"}}"""))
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
            event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            if (before) model("d1", "The user confirmed")
            event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", yes)))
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
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("d2", "Say ten minutes late")
        assertTrue(work.isEmpty())
        event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"make it ten minutes"}}"""))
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
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        model("turn.done")
        assertEquals(listOf(true), told)
        event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"yes"}}"""))
        assertEquals(listOf("yes" to "yes"), work)
    }

    /** They began while Halo was still reading the message, so they can't have agreed to all of it. */
    @Test fun aYesFromTheMiddleOfTheMessageDoesNotCount() {
        ask()
        model("turn.created")
        talk("A text to Dana Levi:")
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        talk(" I'm late. Should I")
        fire(1_000)
        asking = true
        assertEquals(listOf(true), told)
        event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"yes"}}"""))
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
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        talk("Or should I cancel instead?")
        assertEquals(listOf(true, false), told)
    }

    /** The user began before the question was over, so their words are no answer. Then the voice model asks something else. */
    @Test fun anotherQuestionAfterWordsThatWereNoAnswerClosesIt() {
        ask()
        event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        talk(question)
        fire(1_000)
        assertEquals(listOf(true), told)
        asking = true
        event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":"make it ten minutes"}}"""))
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

    /** "How far are you?" only looks. The voice gets the state, and nothing begins, ends or is answered. */
    @Test fun aStatusQuestionTouchesNothing() {
        turns.observes = Status::asks
        turns.update = { "1 of 3 parts are done." }
        fun told(id: String) = sent.filter { it.optString("delegation_item_id") == id }.map { it.getString("channel") to it.getJSONArray("content").getJSONObject(0).getString("text") }
        // The handover comes before the end of the sentence, after it, and long after it.
        turn("turn.created", "t1")
        handover("d1", "t1", "Tell the status")
        turn("turn.done", "t1", "How far are you?")
        fire(5_000)
        turn("turn.created", "t2")
        turn("turn.done", "t2", "What's done?")
        handover("d2", "t2", "Finish the task")
        turn("turn.created", "t3")
        turn("turn.done", "t3", "What have you done so far?")
        turn("turn.created", "t4")
        handover("d3", "t3", "Say what was done")
        for (id in listOf("d1", "d2", "d3")) assertTrue("$id ${told(id)}", told(id).single().let { (channel, text) -> channel == "speakable" && "1 of 3 parts" in text })
        // The same one again says nothing more.
        handover("d4", "t2", "Finish the task")
        assertEquals("commentary", told("d4").single().first)
        assertTrue("$work", work.isEmpty())
        // The user's words are not known yet.
        turn("turn.done", "t4", "")
        handover("d5", "t4", "What's the status?")
        assertTrue("$work", work.isEmpty() && told("d5").single().first == "speakable")
        turn("turn.created", "t5")
        turn("turn.done", "t5", "only the cakes")
        handover("d6", "t5", "Only the cakes")
        assertEquals(1, work.size)
    }

    /** The handover had only the beginning of a slow sentence. */
    @Test fun whatFollowsAStatusQuestionIsNotLost() {
        turns.observes = Status::asks
        turn("turn.created", "t1")
        handover("d1", "t1", "How far are you?")
        fire(5_000)
        assertTrue(work.isEmpty())
        turn("turn.done", "t1", "How far are you, and leave out the soup")
        assertTrue("$work", work.single().first.contains("leave out the soup"))
    }

    @Test fun aStatusQuestionLeavesACardAndACall() {
        turns.observes = Status::asks
        card = { true }
        user("How far are you?")
        assertEquals(1, reminded)
        assertNotNull(card)
        card = null
        pending = true
        busy = true
        user("Are you done yet?")
        model("d1", "Cancel the call")
        assertTrue("$work", pending && work.isEmpty())
        // It is over now, and nobody may take that for a success.
        turns.done()
        user("stop")
        turns.done()
        assertFalse("$sent", sent.any { "finished" in it.toString() })
    }

    /** Which work began with a phone that was locked when the user said it, as a session from a watch keeps it. */
    private fun locks(): MutableList<Pair<String, Boolean>> {
        val seen = mutableListOf<Pair<String, Boolean>>()
        var born = false
        turns.begins = { sentences.began(it, away = locked) }
        turns.about = { born = sentences.locked(it) }
        turns.simple = { simple -> seen.add("simple $simple" to born); false }
        note = { seen.add(it to born) }
        return seen
    }
    private val sentences = Sentences()
    private var locked = false
        set(value) { field = value; if (value) sentences.shut = true }
    private var note: (String) -> Unit = {}

    /** The first sentence was said to a locked phone. The user unlocks it and says something else, and only then the request for the first arrives. */
    @Test fun aLateRequestKeepsTheLockOfItsOwnSentence() {
        val seen = locks()
        locked = true
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what is on my screen")
        locked = false
        turn("turn.created", "t2")
        handover("d1", "t1", "Look at the screen")
        turn("turn.done", "t2", "and tell me the time")
        handover("d2", "t2", "Tell the time")
        assertEquals(listOf(late("Look at the screen", "what is on my screen").first to true, "Tell the time" to false), seen.filter { "simple" !in it.first })
        assertEquals("Its own words are from an open phone", listOf(true, false), seen.filter { "simple" in it.first }.map { it.second })
    }

    /** It waits while Halo asks something, and then goes on with the words of a newer sentence. */
    @Test fun aRequestThatWaitedKeepsItsLockToo() {
        val seen = locks()
        locked = true
        turn("turn.created", "t1")
        turn("turn.done", "t1", "what is on my screen")
        locked = false
        turn("turn.created", "t2")
        asking = true
        handover("d1", "t1", "Look at the screen")
        asking = false
        turn("turn.done", "t2", "never mind the time")
        assertEquals(listOf(late("Look at the screen", "what is on my screen").first to true), seen.filter { "simple" !in it.first })
    }

    /** The end of the older sentence comes late. Whether Halo may do it at once depends on when it began. */
    @Test fun aLateEndKeepsTheLockOfItsOwnSentence() {
        val asked = mutableListOf<Boolean>()
        var born = false
        turns.begins = { sentences.began(it, away = locked) }
        turns.about = { born = sentences.locked(it) }
        locked = true
        turn("turn.created", "t1")
        locked = false
        turn("turn.created", "t2")
        maps = true
        note = { asked.add(born) }
        turn("turn.done", "t1", "open Google Maps")
        assertEquals(listOf(true), asked)
    }

    /** A handover without the ID of its sentence could be from before the unlock. */
    @Test fun aRequestOfAnUnknownSentenceCountsAsLocked() {
        val seen = locks()
        locked = true
        locked = false
        turn("turn.created", "t1")
        turn("turn.done", "t1", "hello there")
        model("d1", "Look at the screen")
        handover("d2", "t9", "Look at the screen again")
        assertEquals(listOf("Look at the screen" to true, "Look at the screen again" to true), seen.filter { "simple" !in it.first })
    }

    /** On a phone that was never locked there is nothing to protect, so no request may be refused, also without the ID of its sentence. */
    @Test fun nothingCountsAsLockedOnAPhoneThatStayedOpen() {
        val seen = locks()
        user("hello there")
        model("d1", "Look at the screen")
        turn("turn.created", "t2")
        turn("turn.done", "t2", "and again")
        handover("d2", "t9", "Look once more")
        assertEquals(listOf("Look at the screen" to false, "Look once more" to false), seen.filter { "simple" !in it.first })
        assertTrue(seen.none { it.second })
    }

    /** The two parts of a request belong to one sentence, and its timer can end after the next one began. */
    @Test fun aRequestThatStartsInTheMiddleOfItsSentenceKeepsItsLock() {
        val seen = locks()
        locked = true
        turn("turn.created", "t1")
        handover("d1", "t1", "Look at the screen")
        locked = false
        turn("turn.created", "t2")
        assertEquals(listOf("Look at the screen" to true), seen.filter { "simple" !in it.first })
    }
}
