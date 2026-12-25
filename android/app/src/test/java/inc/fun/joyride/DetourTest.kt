package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Instant
import inc.`fun`.joyride.Instant.Companion.taught
import org.junit.Assert.*
import org.junit.Test

/** "Open Maps" while Halo works: the rule, and the sorter, the notes and the running task put together as in [ServerModel]. */
class DetourTest {
    private val plain = listOf("open Maps", "Open maps, please", "okay Halo, open Maps", "תפתח את מפות", "פתחי מפות בבקשה")
    private val later = listOf("then open Maps", "Then, open Maps.", "and then open Maps", "after that open Maps", "and after that, open Maps", "when you're done, open Maps", "when you are done open Maps",
        "open Maps after that", "open Maps when you're done", "ואז תפתח מפות", "אחר כך תפתחי את מפות", "ואחר כך תפתח מפות", "אחרי זה תפתח מפות", "כשתסיים תפתח מפות", "תפתח מפות כשתסיימי")
    private val others = listOf("open the clock", "then open the clock", "go home", "then go home", "go back", "no, open Maps instead", "don't open Maps", "open Maps and find a cafe", "then open Maps and find a cafe",
        "then", "after that", "is Maps open?", "")
    private val both = listOf(true, false)
    private fun of(said: String, works: Boolean = true, card: Boolean = false, called: Boolean = false, asked: Boolean = false, taught: Boolean = false) = Detour.of(said, works, card, called, asked, taught)

    @Test fun openMapsSwitchesAtOnce() { for (said in plain) assertEquals(said, Detour.NOW, of(said)) }

    @Test fun whatTheUserTaughtIsForTheSorter() { for (said in plain) assertEquals(said, Detour.SORT, of(said, taught = true)) }

    @Test fun itCanBeAnAnswer() { for (said in plain) for (taught in both) assertEquals(said, Detour.ANSWER, of(said, asked = true, taught = taught)) }

    /** A card takes only a yes or a no, so this is no answer to it. It can be all that is going on. */
    @Test fun itClosesACard() {
        for (said in plain) for (works in both) for (asked in both) {
            assertEquals(said, Detour.NOW, of(said, works = works, card = true, asked = asked))
            assertEquals(said, Detour.SORT, of(said, works = works, card = true, asked = asked, taught = true))
        }
    }

    /** As any words over an announced call or text. */
    @Test fun itTakesThePlaceOfACall() {
        for (said in plain + later) for (card in both) for (asked in both) for (taught in both) assertEquals(said, Detour.ANSWER, of(said, card = card, called = true, asked = asked, taught = taught))
    }

    /** Also when the voice asked something in between, because nobody answers with "then". Under a card it takes its place, as any words do. */
    @Test fun thenOpenMapsWaits() {
        for (said in later) for (asked in listOf(true, false)) for (taught in listOf(true, false)) {
            assertEquals(said, Detour.WAIT, of(said, asked = asked, taught = taught))
            assertEquals(said, Detour.ANSWER, of(said, card = true, asked = asked, taught = taught))
        }
    }

    @Test fun nothingElseChanges() {
        for (called in both) for (asked in both) for (taught in both) {
            for (said in others) for (card in both) assertEquals(said, Detour.USUAL, of(said, card = card, called = called, asked = asked, taught = taught))
            // Nothing runs, so it is an instant command or a request like any other.
            for (said in plain + later) assertEquals(said, Detour.USUAL, of(said, works = false, called = called, asked = asked, taught = taught))
        }
    }

    private val log = mutableListOf<String>()
    private val asked = mutableListOf<(String?) -> Unit>()
    private var notes: ((Boolean) -> Unit)? = null
    private var works = true
    private var card = false
    private var called = false
    private var question = false
    private var opens = true
    private var round = 0
    private var limits = listOf<() -> Unit>()
    private val detours = Detours({ works }, { card }, { called }, { question }, { _, done -> log.add("notes"); notes = done; { notes = null } },
        { log.add("open"); opens }, { log.add("end"); works = false })
    private val sorter = Sorter({ _, done -> log.add("sorter"); asked.add(done); {} }, { _, run -> limits = limits + run }, 5_000, { 0L }, { round }, { false }, {}, detours::look)
    private var count = 0
    private fun says(said: String): Turn = Turn("t${++count}", round, false, null, null, sorter.newest) { log.add("left") }.also { turn ->
        sorter.sort(Request(turn, null, said), emptyList()) { if (!detours.take(it)) log.add("${it.lane}: ${it.said}") }
    }

    /** The task ends only when Maps is open. No model has a part in it. */
    @Test fun firstItLooksThenItOpensThenTheTaskEnds() {
        says("open Maps")
        // Until the notes are read, nothing happened to the task, and the sentence still holds back a call.
        assertEquals(listOf("notes"), log)
        notes!!(false)
        assertEquals(listOf("notes", "open", "end", "left"), log)
    }

    /** "Maps means Waze". The task goes on, and the sentence takes the way of every other one. */
    @Test fun aNoteAboutItKeepsTheTask() {
        says("open Maps")
        notes!!(true)
        assertEquals(listOf("notes", "sorter"), log)
        asked.single()("PHONE")
        assertEquals(listOf("notes", "sorter", "PHONE: open Maps", "left"), log)
        assertTrue(works)
    }

    @Test fun theTaskGoesOnWhenMapsDoesNotOpen() {
        opens = false
        says("open Maps")
        notes!!(false)
        assertEquals(listOf("notes", "open", "left"), log)
        assertTrue(works)
    }

    /** All of these can happen while the notes are being read. */
    @Test fun whatHappensMeanwhileCounts() {
        for ((name, change) in listOf<Pair<String, () -> Unit>>("the task ends" to { works = false }, "a call" to { called = true }, "a question" to { question = true })) {
            log.clear(); asked.clear()
            works = true; called = false; question = false
            says("open Maps")
            change()
            notes!!(false)
            assertEquals(name, listOf("notes", "sorter"), log)
            asked.single()("PHONE")
            assertEquals(name, "PHONE: open Maps", log[2])
        }
    }

    /** A card that opens meanwhile is no reason to wait. */
    @Test fun aCardThatOpensMeanwhileIsClosed() {
        says("open Maps")
        card = true
        notes!!(false)
        assertEquals(listOf("notes", "open", "end", "left"), log)
    }

    /** Halo asked it when the user spoke. Their words closed it, so nothing waits for them any more. */
    @Test fun aQuestionThatTheseWordsClosedStillCounts() {
        val turn = Turn("t", round, false, null, null) { log.add("left") }.also { it.asked = true }
        sorter.sort(Request(turn, null, "open Maps"), emptyList()) { if (!detours.take(it)) log.add("${it.lane}") }
        asked.single()("PHONE")
        assertEquals(listOf("sorter", "PHONE", "left"), log)
        assertTrue(works)
    }

    /** With the check that instant commands use. In both the task goes on. */
    @Test fun theNotesOfTheUserDecide() {
        for ((note, about) in listOf("Maps means Waze" to true, "Ask me before you open any app" to true, "I like apps in dark mode" to false)) {
            log.clear(); asked.clear()
            works = true
            says("open Maps")
            notes!!(Instant.read("open Maps")!!.taught("Maps", listOf("Vegan", note)))
            assertEquals(note, if (about) listOf("notes", "sorter") else listOf("notes", "open", "end", "left"), log)
            assertEquals(note, about, works)
            if (about) asked.single()("PHONE")
        }
    }

    @Test fun aStopMeanwhileOpensNothing() {
        says("open Maps")
        val late = notes!!
        round++
        sorter.clear()
        late(false)
        assertEquals(listOf("notes", "left"), log)
    }

    /** It is a request of its own, and what the user says after it comes after it. */
    @Test fun theNextSentenceComesAfterIt() {
        says("open Maps")
        says("and find a cafe")
        assertEquals(listOf("notes"), log)
        notes!!(false)
        assertEquals(listOf("notes", "open", "end", "left", "sorter"), log)
    }

    /** That one can still change what runs. */
    @Test fun anOlderSentenceComesFirst() {
        says("make it blue")
        says("open Maps")
        assertEquals(listOf("sorter"), log)
        asked.single()("CHANGE")
        assertEquals(listOf("sorter", "CHANGE: make it blue", "left", "notes"), log)
        notes!!(false)
        assertEquals(listOf("open", "end", "left"), log.takeLast(3))
    }

    @Test fun thenOpenMapsNeedsNoSorter() {
        says("then open Maps")
        assertEquals(listOf("PHONE: then open Maps", "left"), log)
        assertTrue(works)
    }

    /** Reading them takes too long. Then it is like a sentence that nobody could sort. */
    @Test fun notesThatNobodyCanReadHoldNothingForever() {
        val turn = says("open Maps")
        limits.forEach { it() }
        assertEquals(listOf("notes", "left"), log)
        assertTrue(works)
        assertFalse(turn.maps)
    }
}
