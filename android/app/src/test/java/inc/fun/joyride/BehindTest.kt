package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.junit.Assert.*
import org.junit.Test

/** A sentence that is still being sorted while the user says yes to a text. The parts that decide about it, put together as in [ServerModel]. */
class BehindTest {
    private var now = 0L
    private var round = 0
    private var timers = listOf<Pair<Long, () -> Unit>>()
    private val log = mutableListOf<String>()
    private var answer: (String?) -> Unit = {}
    private var read: (Boolean) -> Unit = {}
    private fun later(ms: Long, run: () -> Unit) { timers = timers + (now + ms to run) }
    private fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
            timers = timers - next
            now = maxOf(now, next.first)
            next.second()
        }
        now = end
    }

    private val voice = Unreported { now }
    private val spoken: SpokenActions = SpokenActions({ now }, { at, run -> later(at - now, run) }, {}, { line, done -> log.add(line.english); read = done }, { false }, Line("refused", "refused"), unknown = { voice.left(it) })
    private val sorter = Sorter({ _, done -> answer = done; {} }, ::later, 5_000, { now }, { round }, { false }, {})
    private val behind = Behind({ spoken.next == "text" }, ::later)
    private var count = 0
    private fun begins() = Turn("t${++count}", round, false, null, null, sorter.newest, spoken.talking()).also { sorter.began() }
    private fun sort(turn: Turn, said: String) {
        behind.ended(turn)
        sorter.sort(Request(turn, null, said), emptyList()) { request -> behind.start(request) { hear(request) } }
    }
    private fun hear(request: Request) {
        if (request.turn.old(round)) return
        if (spoken.pending && !Consent.lets(request.said, "Texting Dana", false)) stop()
        log.add("work: ${request.said}")
    }
    private fun stop() {
        if (spoken.cancel()) log.add("Cancelled.")
        round++
        sorter.clear()
        behind.clear()
    }
    private fun yes() {
        val turn = begins()
        behind.agreed()
        spoken.add("text", Line("Texting Dana", ""), agreed = true) { log.add("sent") }
        turn.leave()
        read(true)
    }

    private fun sends(sorted: () -> Unit) {
        val old = begins()
        old.handed = true
        sort(old, "what is on the screen")
        advance(500)
        yes()
        advance(3_000)
        assertEquals(listOf("Texting Dana"), log)
        sorted()
        advance(10_000)
        assertEquals(listOf("Texting Dana", "sent", "work: what is on the screen"), log)
    }
    @Test fun anOlderSentenceThatIsSortedLateTakesNothingBack() = sends { answer("PHONE") }
    @Test fun anOlderSentenceThatCouldNotBeSortedTakesNothingBack() = sends { answer(null) }
    @Test fun anOlderSentenceThatTakesTooLongTakesNothingBack() = sends {}

    /** Also when it was sorted before the text was even read aloud. */
    @Test fun itWaitsUntilTheTextIsOut() {
        sort(begins(), "what is on the screen")
        yes()
        answer("PHONE")
        assertEquals(listOf("Texting Dana"), log)
        assertTrue(behind.waits)
        advance(10_000)
        assertEquals(listOf("Texting Dana", "sent", "work: what is on the screen"), log)
        assertFalse(behind.waits)
    }

    /** The microphone hears a noise on top of that. The text waits for it, the older sentence waits for the text, and both happen. */
    @Test fun aVoiceThatNobodyReportedHoldsNothingForever() {
        sort(begins(), "what is on the screen")
        yes()
        advance(2_000)
        answer("PHONE")
        voice.begins()
        advance(Unreported.REPORT_MS - 1)
        assertEquals(listOf("Texting Dana"), log)
        advance(10_000)
        assertEquals(listOf("Texting Dana", "sent", "work: what is on the screen"), log)
    }

    /** What the user says after the yes counts at once, and then nothing older comes back either. */
    @Test fun aNoAfterTheYesStillStopsIt() {
        sort(begins(), "what is on the screen")
        yes()
        val no = begins()
        assertFalse(Consent.lets("no, wait", "Texting Dana", false))
        stop()
        no.leave()
        answer("PHONE")
        advance(20_000)
        assertEquals(listOf("Texting Dana", "Cancelled."), log)
    }

    /** A sentence that began after the yes is a correction, also when it has to be sorted first. */
    @Test fun aNewerSentenceTakesItBack() {
        yes()
        sort(begins(), "call Robert instead")
        answer("PHONE")
        advance(20_000)
        assertEquals(listOf("Texting Dana", "Cancelled.", "work: call Robert instead"), log)
    }

    @Test fun aNewerRequestTakesThePlaceOfOneThatWaits() {
        sort(begins(), "what is on the screen")
        yes()
        answer("PHONE")
        val next = begins()
        behind.start(Request(next, Lane.PHONE, "go home")) { log.add("work: go home") }
        next.leave()
        advance(20_000)
        assertEquals(listOf("Texting Dana", "work: go home", "sent"), log)
    }
}
