package inc.`fun`.joyride.skydive

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class WorkerTest {
    /** A cleans up slowly, B is cancelled before its turn, and C must not begin before A is done. */
    @Test fun aCancelledWaiterLetsNobodyPassTheCleanup() {
        for (launched in listOf(false, true)) runBlocking {
            val log = mutableListOf<String>()
            val cleaned = CompletableDeferred<Unit>()
            val end = CompletableDeferred<Unit>()
            var busy = false
            val worker = Worker(this) { busy = it }
            worker.start({ log.add("A over") }) {
                try { awaitCancellation() } finally { withContext(NonCancellable) { cleaned.await(); log.add("A cleaned") } }
            }
            assertTrue("A no can come before it begins", busy)
            yield()
            assertTrue(busy)
            worker.start({ log.add("B over") }) { log.add("B") }
            // B waits already, or it was not even launched.
            if (launched) repeat(3) { yield() }
            worker.start({ log.add("C over") }) { log.add("C"); end.await() }
            repeat(5) { yield() }
            assertEquals("$launched", emptyList<String>(), log)
            assertTrue(worker.active)
            cleaned.complete(Unit)
            repeat(5) { yield() }
            assertEquals("$launched", listOf("A cleaned", "C"), log)
            // What A did last does not say that C is idle.
            assertTrue(busy && worker.active)
            end.complete(Unit)
            repeat(5) { yield() }
            assertEquals(listOf("A cleaned", "C", "C over"), log)
            assertFalse(busy || worker.active)
        }
    }

    /** After a stop nothing takes its place, and the next one still waits until the stopped one has cleaned up. */
    @Test fun aStopEndsItAndTheNextOneWaits() = runBlocking {
        val log = mutableListOf<String>()
        val cleaned = CompletableDeferred<Unit>()
        var busy = false
        val worker = Worker(this) { busy = it }
        worker.start({ log.add("A over") }) {
            try { awaitCancellation() } finally { withContext(NonCancellable) { cleaned.await(); log.add("A cleaned") } }
        }
        yield()
        worker.cancel()
        assertFalse(busy || worker.active)
        worker.start({ log.add("B over") }) { log.add("B") }
        repeat(5) { yield() }
        assertTrue(log.isEmpty())
        cleaned.complete(Unit)
        repeat(5) { yield() }
        assertEquals(listOf("A cleaned", "B", "B over"), log)
        assertFalse(busy || worker.active)
    }
}
