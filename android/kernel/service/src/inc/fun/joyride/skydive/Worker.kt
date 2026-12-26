package inc.`fun`.joyride.skydive

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Does one thing at a time. A newer one cancels the last, and begins only when everything before it has cleaned up. Waiting for the last one
 * alone is not enough: when that was cancelled before it began, the one before it can still be busy. Main thread only.
 */
internal class Worker(private val scope: CoroutineScope,
    /** Whether it works now. Only the newest one says that it no longer does. */
    private val busy: (Boolean) -> Unit) {
    private val one = Mutex()
    // Halo's own Job has the same name.
    private var newest: kotlinx.coroutines.Job? = null
    /** Whether something runs, or waits for its turn. */
    val active get() = newest?.isActive == true

    /** Ends what runs now, and nothing takes its place. The next one still waits until it has cleaned up. */
    fun cancel() {
        newest?.cancel()
        newest = null
        busy(false)
    }

    /** Runs [body], unless a newer one comes before its turn. [over] runs after it when nothing newer came. */
    fun start(over: () -> Unit = {}, body: suspend () -> Unit) {
        newest?.cancel()
        // Already now, because a "no" can come before this begins.
        busy(true)
        newest = scope.launch {
            val mine = coroutineContext[kotlinx.coroutines.Job]
            // Someone who was cancelled never gets it, and whoever has it keeps it until its cleanup is over.
            one.withLock {
                try { body() } finally { if (newest === mine) busy(false) }
                if (newest !== mine) return@launch
                newest = null
                over()
            }
        }
    }
}
