package inc.`fun`.joyride.skydive

/** Calls and messages run only after they were read aloud, one at a time, with time left to cancel. */
internal class SpokenActions(
    private val now: () -> Long,
    private val at: (Long, () -> Unit) -> Unit,
    private val drop: () -> Unit,
    /** Reads a line aloud, then says whether all of it was read. */
    private val speak: (Line, (Boolean) -> Unit) -> Unit,
    /** An action was dropped because it could not be read aloud. */
    private val refused: () -> Unit
) {
    companion object {
        const val CANCEL_MS = 2_500L
        private const val REPEAT_MS = 10_000L
    }

    private class Waiting(val key: Any, val line: Line, val action: () -> Unit)

    private val queue = ArrayDeque<Waiting>()
    private val ran = mutableMapOf<Any, Long>()

    /** Nothing else may talk over an announcement. */
    val pending get() = queue.isNotEmpty()

    /** A repeat of the same request is ignored, so one instruction never sends twice. */
    fun add(key: Any, line: Line, action: () -> Unit) {
        ran.values.removeAll { now() >= it + REPEAT_MS }
        if (key in ran || queue.any { it.key == key }) return
        queue.add(Waiting(key, line, action))
        if (queue.size == 1) announce()
    }

    private fun announce() {
        val next = queue.first()
        speak(next.line) { read ->
            if (queue.firstOrNull() === next) {
                if (read) at(now() + CANCEL_MS) { run(next) }
                else {
                    queue.removeFirst()
                    refused()
                    if (pending) announce()
                }
            }
        }
    }

    private fun run(next: Waiting) {
        if (queue.firstOrNull() !== next) return
        ran[next.key] = now()
        queue.removeFirst()
        next.action()
        if (pending) announce()
    }

    /** False when there was nothing to cancel. */
    fun cancel(): Boolean {
        if (!pending) return false
        drop()
        queue.clear()
        return true
    }
}
