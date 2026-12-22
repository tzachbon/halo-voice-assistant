package inc.`fun`.joyride.skydive

/** Calls and messages run only after they were read aloud, one at a time, with time left to cancel. */
internal class SpokenActions(
    private val now: () -> Long,
    private val at: (Long, () -> Unit) -> Unit,
    private val drop: () -> Unit,
    private val reading: () -> Boolean,
    private val speak: (Line) -> Unit
) {
    companion object {
        const val CANCEL_MS = 2_500L
        private const val MS_PER_CHARACTER = 70L
        private const val REPEAT_MS = 10_000L
    }

    private class Waiting(val line: Line, val action: () -> Unit)

    private val queue = ArrayDeque<Waiting>()
    private var last: Any? = null
    private var ran = 0L

    /** Nothing else may talk over an announcement. */
    val pending get() = queue.isNotEmpty()

    /** A repeat of the same request is ignored, so one instruction never sends twice. */
    fun add(key: Any, line: Line, action: () -> Unit) {
        if (key == last && (pending || now() < ran + REPEAT_MS)) return
        last = key
        queue.add(Waiting(line, action))
        if (queue.size == 1) announce()
    }

    private fun announce() {
        val line = queue.first().line
        speak(line)
        at(now() + CANCEL_MS + maxOf(line.english.length, line.hebrew.length) * MS_PER_CHARACTER, ::runWhenRead)
    }

    private fun runWhenRead() {
        // A slow voice, or a second try with another one, takes longer than expected.
        if (reading()) return at(now() + CANCEL_MS, ::runWhenRead)
        ran = now()
        queue.removeFirst().action()
        if (pending) announce()
    }

    /** False when there was nothing to cancel. */
    fun cancel(): Boolean {
        if (!pending) return false
        drop()
        queue.clear()
        last = null
        return true
    }
}
