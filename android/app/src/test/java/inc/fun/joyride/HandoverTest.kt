package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Handover
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/** What happens to the voices when the phone is locked. */
class HandoverTest {
    private var now = 0L
    private var timers = listOf<Pair<Long, () -> Unit>>()
    private val log = mutableListOf<String>()
    private val handover = Handover({ ms, run -> timers = timers + (now + ms to run) }, { 10_000L }) { log.add("end at $now") }
    private var quiet = mutableListOf<() -> Unit>()
    private fun lock(name: String, start: () -> Unit = {}) = handover.begin({ quiet.add(it) }, { log.add("$name closed at $now") }) { log.add("after $name at $now"); start() }
    private fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
            timers = timers - next
            now = next.first
            next.second()
        }
        now = end
    }

    @Test fun theOldVoiceIsClosedOnceTheNewOneIsThere() {
        lock("a")
        advance(2_000)
        assertTrue(log.isEmpty())
        quiet[0]()
        advance(3_000)
        handover.there()
        advance(60_000)
        assertEquals(listOf("after a at 2000", "a closed at 5000"), log)
    }

    /** A blocked connection goes on although its request was cancelled, and it must hold nothing up. */
    @Test fun aRequestThatHangsEndsTheSessionInTime() {
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val gate = CompletableDeferred<Unit>()
        var request: Job? = null
        lock("a") { request = scope.launch { withContext(NonCancellable) { gate.await() }; handover.there() } }
        quiet[0]()
        advance(9_999)
        assertEquals(listOf("after a at 0"), log)
        advance(1)
        assertTrue("$log", "end at 10000" in log)
        scope.cancel()
        assertFalse("The request ignores it", request!!.isCompleted)
        advance(60_000)
        gate.complete(Unit)
        assertEquals(1, log.count { it.startsWith("end") })
    }

    /** It talks and talks, and then the new one doesn't come. */
    @Test fun theOldVoiceIsClosedAlsoWithoutANewOne() {
        lock("a")
        advance(10_000)
        assertEquals(listOf("a closed at 10000", "after a at 10000"), log)
        advance(10_000)
        assertEquals("end at 20000", log.last())
        quiet[0]()
        assertEquals(3, log.size)
    }

    /** Unlocked and locked again before the new voice was there. Only the last one counts. */
    @Test fun twoQuickLocksEndInOneVoice() {
        lock("a")
        quiet[0]()
        advance(4_000)
        lock("b")
        quiet[1]()
        // The time of the first one is over.
        advance(6_000)
        assertEquals(listOf("after a at 0", "after b at 4000", "a closed at 10000"), log)
        handover.there()
        advance(60_000)
        assertEquals(listOf("b closed at 10000"), log.drop(3))
    }

    @Test fun aVoiceThatCannotStartEndsItAtOnce() {
        lock("a")
        quiet[0]()
        handover.failed()
        advance(60_000)
        assertEquals(1, log.count { it.startsWith("end") })
        assertEquals("end at 0", log[1])
    }
}
