package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class JobTest {
    private var now = 0L
    private var timers = listOf<Pair<Long, () -> Unit>>()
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

    private var count = 0
    private fun job(said: String) = Job(Request(Turn("t${++count}", 0, false, null, null), Lane.PHONE, said))
    private val first = job("text Dana I'm late")
    private var talks = false
    private val started = mutableListOf<Job>()
    private val next = Next({ !first.held && !talks }, { now }, ::later, started::add)

    /** A yes: the work goes on before the card lets go. */
    @Test fun aHoldThatIsTakenInTimeKeepsThePlace() {
        val card = first.hold()
        val second = job("open the clock").also(next::wait)
        advance(1_000)
        val work = first.hold()
        card()
        assertTrue(first.held)
        advance(1_000)
        assertTrue(started.isEmpty())
        work()
        assertFalse(first.held)
        advance(100)
        assertEquals(listOf(second), started)
        assertNull(next.job)
        // It begins once.
        advance(5_000)
        assertEquals(1, started.size)
    }

    @Test fun aSecondReleaseFreesNothingElse() {
        val card = first.hold()
        card()
        val work = first.hold()
        card()
        assertTrue(first.held)
        work()
        assertFalse(first.held)
    }

    /** The answer can come before the time is over, or never. */
    @Test fun aTimeLimitEndsAHold() {
        for (answered in listOf(true, false)) {
            val question = first.hold().also { later(30_000, it) }
            advance(10_000)
            if (answered) question()
            assertEquals(!answered, first.held)
            advance(19_999)
            assertEquals(!answered, first.held)
            advance(1)
            assertFalse(first.held)
        }
    }

    /** An old limit ends only its own hold. */
    @Test fun aLateLimitLeavesTheNextHold() {
        val question = first.hold().also { later(30_000, it) }
        question()
        first.hold()
        advance(60_000)
        assertTrue(first.held)
    }

    @Test fun aStopEndsEverything() {
        val card = first.hold()
        first.hold()
        next.wait(job("open the clock"))
        first.stop()
        next.clear()
        assertFalse(first.held)
        card()
        advance(120_000)
        assertTrue(started.isEmpty())
        // What the user asks for after it is new.
        val third = job("open the calendar").also(next::wait)
        assertEquals(listOf(third), started)
    }

    /** "No, Robert instead" can still be on its way. */
    @Test fun nothingBeginsWhileTheUserTalks() {
        talks = true
        next.wait(job("call Dana"))
        advance(20_000)
        assertTrue(started.isEmpty())
        val changed = job("no, Robert instead").also(next::wait)
        talks = false
        advance(100)
        assertEquals(listOf(changed), started)
    }

    /** After a minute the user can have changed their mind. The words that count are the last ones. */
    @Test fun whatWaitedLongAsksFirst() {
        for ((waited, asks) in listOf(59_000L to false, 60_000L to false, 60_200L to true)) {
            started.clear()
            val held = first.hold()
            next.wait(job("call Dana"))
            advance(waited - 100)
            held()
            advance(100)
            assertEquals("$waited", asks, started.single().request.turn.doubted)
        }
        started.clear()
        val held = first.hold()
        next.wait(job("call Dana"))
        advance(50_000)
        next.wait(job("no, Robert instead"))
        advance(50_000)
        held()
        advance(100)
        assertFalse(started.single().request.turn.doubted)
    }

    private val running = job("copy the oven times")
    private val waiting = job("call Dana")
    private fun way(lane: Lane, about: Job? = running, waits: Job? = null, takes: Boolean = false, busy: Boolean = true) =
        Way.of(lane, about, waits, takes, busy) { it === running || it === waits }

    @Test fun aSecondRequestWaitsAndAThirdDoesNot() {
        assertEquals(Way.NOW, way(Lane.PHONE, about = null, busy = false))
        assertEquals(Way.WAIT, way(Lane.PHONE))
        assertEquals(Way.FULL, way(Lane.PHONE, waits = waiting))
        // The first one is over, and the second one is about to begin.
        assertEquals(Way.WAIT, way(Lane.PHONE, waits = waiting, busy = false))
    }

    @Test fun aCorrectionChangesTheRightOne() {
        assertEquals(Way.NOW, way(Lane.CHANGE))
        assertEquals(Way.NOW, way(Lane.CHANGE, waits = waiting))
        // "No, Robert instead" after "call Dana", which waits. What runs goes on.
        assertEquals(Way.CHANGE, way(Lane.CHANGE, about = waiting, waits = waiting))
        assertEquals(Way.CHANGE, way(Lane.CHANGE, about = waiting, waits = waiting, busy = false))
        // Halo asked something, so nothing runs, and the job is still open.
        assertEquals(Way.NOW, way(Lane.CHANGE, waits = waiting, busy = false))
    }

    /** It must not land in the other one. */
    @Test fun aCorrectionOfWhatIsOverChangesNothing() {
        val over = job("open the clock")
        for (busy in listOf(true, false)) for (waits in listOf(null, waiting)) assertEquals("$busy", Way.OVER, way(Lane.CHANGE, about = over, waits = waits, busy = busy))
        // Without a job before it, it is a request like any other.
        assertEquals(Way.NOW, way(Lane.CHANGE, about = null, busy = false))
        assertEquals(Way.WAIT, way(Lane.CHANGE, about = null))
    }

    /** Under a card, or instead of an announced call. The one that waits stays where it is. */
    @Test fun whatClosesACardTakesItsPlace() {
        for (lane in listOf(Lane.PHONE, Lane.CHANGE)) for (waits in listOf(null, waiting)) for (about in listOf(null, running))
            assertEquals("$lane", Way.NOW, way(lane, about = about, waits = waits, takes = true))
        // "Call Dana" was still being sorted when the user said "no, Robert instead" under the card.
        assertEquals(Way.CHANGE, way(Lane.CHANGE, about = waiting, waits = waiting, takes = true))
        assertEquals(Way.NOW, way(Lane.PHONE, about = waiting, waits = waiting, takes = true))
    }

    /** Kept text, refused buttons and own words never reach another request. A correction is the same task. */
    @Test fun twoJobsShareNothing() {
        running.errand.begin(running.words, more = false)
        running.errand.said(running.request.said)
        running.errand.keep("Plum cake: 35 minutes")
        running.obstacle.refuse("app", "Senden", null)
        assertTrue(waiting.errand.kept.isEmpty() && waiting.errand.own.isEmpty())
        assertFalse(waiting.obstacle.stays("app", "Senden"))
        assertEquals(listOf("call Dana"), waiting.own)
        val changed = Job(job("only the cakes").request, "both", running)
        assertEquals(listOf("Plum cake: 35 minutes"), changed.errand.kept)
        assertTrue(changed.obstacle.stays("app", "Senden"))
        // The errand has the first words already.
        assertEquals(listOf("only the cakes"), changed.own)
        // One that did not begin yet has its words only here.
        assertEquals(listOf("call Dana", "no, Robert instead"), Job(job("no, Robert instead").request, "both", waiting).own)
    }

    /** One that waits from a locked phone never touches the screen later, and it locks nobody else. A yes from a locked phone locks only the task that asked. */
    @Test fun aLockBelongsToOneTask() {
        fun away(said: String) = job(said).also { it.request.turn.phone(away = true, shut = true) }
        val dark = away("open the clock")
        assertTrue(dark.away)
        dark.begin()
        assertTrue(dark.errand.locked)
        running.begin()
        assertFalse(running.away || running.errand.locked)
        // The unlock changes nothing for what goes on with it, also before its work begins.
        assertTrue(Job(job("the second one").request, "both", dark).away)
        assertTrue(Job(job("the second one").request, "both", away("call Dana")).away)
        waiting.begin()
        waiting.errand.lock()
        assertFalse(running.errand.locked)
        assertTrue(Job(job("and Robert").request, "both", waiting).errand.locked)
    }

    /** What came of one task proves nothing for the other, also when that one runs by then. */
    @Test fun aLateResultBelongsToItsOwnTask() {
        running.begin()
        running.errand.plan(listOf("text Dana", "open the clock"))
        val sent = running.errand.sending()
        waiting.begin()
        waiting.errand.plan(listOf("call Robert"))
        sent(true)
        assertNotNull(waiting.errand.mark(1, "done"))
        assertNull(running.errand.mark(1, "done"))
        assertFalse(waiting.errand.happened("a message was handed to Android"))
    }

    /** Only the task that it was part of hears what Halo had begun when an answer broke off. */
    @Test fun whatHadBegunStaysWithItsTask() {
        running.begin()
        running.errand.started = "Halo had already started this"
        waiting.begin()
        assertEquals("", waiting.errand.started)
        assertEquals("Halo had already started this", Job(job("go on").request, "both", running).errand.started)
        running.errand.close()
        assertEquals("", running.errand.started)
    }

    /** "No" to a note is about that note, so the task never counts it as its own words. */
    @Test fun anAnswerIsNoPartOfTheTask() {
        running.begin()
        Job(job("no").request, running.all, running, answer = true).begin()
        assertEquals(listOf(running.request.said), running.errand.own)
    }

    /** Its contact can still be looked up when another job has its place. */
    @Test fun whatWasReplacedDoesNothingMore() {
        val turn = running.request.turn
        assertFalse(turn.old(0))
        turn.over = true
        assertTrue(turn.old(0))
        assertFalse(waiting.request.turn.old(0))
    }

    /** Only a job that ended well and in silence, while the user talked about something else. */
    @Test fun aSilentJobIsSaidToBeDoneAfterATalk() {
        for (talked in listOf(true, false)) for (spoke in listOf(true, false)) for (done in listOf(true, false)) for (replaced in listOf(true, false)) {
            val mine = job("copy the oven times")
            mine.talked = talked
            mine.spoke = spoke
            mine.request.turn.over = replaced
            assertEquals("$talked $spoke $done $replaced", talked && !spoke && done && !replaced, mine.unsaid(done))
        }
    }

    /** Another app takes the place of the drawing, and "go on with the drawing" has all of it. Its first step can still have been on its way. */
    @Test fun aTaskThatWasReplacedKeepsAllOfIt() {
        for (begun in listOf(true, false)) {
            val drawing = job("draw a house")
            if (begun) {
                drawing.begin()
                drawing.errand.keep("Plum cake: 35 minutes")
                drawing.errand.workflow = "Lunch"
            }
            // What the switch does.
            if (!drawing.begun) drawing.begin()
            drawing.stop()
            drawing.request.turn.over = true
            assertTrue(drawing.request.turn.old(0))
            assertTrue(drawing.errand.open)
            val on = Job(job("go on with the drawing").request, "${drawing.all}\nThen the user said: go on with the drawing", drawing)
            on.begin()
            assertFalse(on.request.turn.old(0))
            assertEquals(listOf("draw a house", "go on with the drawing"), on.errand.own)
            assertTrue(on.errand.words, on.errand.words.startsWith("draw a house\n"))
            if (begun) assertEquals("Lunch" to listOf("Plum cake: 35 minutes"), on.errand.workflow to on.errand.kept)
        }
    }

    /** Two corrections in a row. The first one had no time to begin, and nothing of it gets lost. */
    @Test fun aCorrectionThatNeverBeganIsKept() {
        val list = job("copy the list").also { it.begin() }
        val blue = Job(job("make it blue").request, "${list.all}\nThen the user said: make it blue", list)
        val milk = Job(job("add oat milk").request, "${blue.all}\nThen the user said: add oat milk", blue)
        milk.begin()
        assertEquals("copy the list\nThen the user said: make it blue\nThen the user said: add oat milk", milk.errand.words)
        assertEquals(listOf("copy the list", "make it blue", "add oat milk"), milk.errand.own)
    }

    /** It can begin more than once, such as after a card. Its words are in there once. */
    @Test fun aJobThatGoesOnSaysNothingTwice() {
        val mine = job("draw a house")
        repeat(2) { mine.begin() }
        assertEquals(listOf("draw a house"), mine.errand.own)
    }
}
