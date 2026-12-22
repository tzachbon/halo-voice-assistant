package inc.`fun`.joyride.skydive

/** Calls and messages run only after they were read aloud, one at a time, with time left to cancel. */
internal class SpokenActions(
    private val now: () -> Long,
    private val at: (Long, () -> Unit) -> Unit,
    private val drop: () -> Unit,
    private val speak: (String) -> Unit
) {
    companion object {
        const val CANCEL_MS = 2_500L
        private const val MS_PER_CHARACTER = 70L
        private const val REPEAT_MS = 10_000L
    }

    private var due = 0L
    private var last: Any? = null

    /** Nothing else may talk over an announcement. */
    val pending get() = due > now()

    /** A repeat of the same request is ignored, so one instruction never sends twice. */
    fun add(key: Any, text: String, action: () -> Unit) {
        if (key == last && now() < due + REPEAT_MS) return
        last = key
        val start = maxOf(due, now())
        due = start + CANCEL_MS + text.length * MS_PER_CHARACTER
        at(start) { speak(text) }
        at(due, action)
    }

    /** False when there was nothing to cancel. */
    fun cancel(): Boolean {
        if (!pending) return false
        drop()
        due = 0L
        last = null
        return true
    }
}
