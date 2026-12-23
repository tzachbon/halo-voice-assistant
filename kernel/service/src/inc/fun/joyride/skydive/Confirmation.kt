package inc.`fun`.joyride.skydive

/** What Halo read back to the user. [names] are what a yes can call the person. [act] runs after a yes, and is true when a chat came to the front. */
internal class Question(val toCall: Boolean, val names: List<String>, val act: () -> Boolean)

/** Holds one question. It counts only for the very next thing the user says, and only when all of it was read aloud. */
internal class Confirmation(private val now: () -> Long) {
    private companion object { const val ANSWER_MS = 30_000L }

    private var latest = 0
    private var open: Question? = null
    private var since = 0L

    /** A question waiting to be read. It is [current] until the user says something else or Halo asks something new. */
    inner class Asked(private val question: Question) {
        private val mine = ++latest
        val current get() = mine == latest
        fun read() {
            if (!current) return
            open = question
            since = now()
        }
    }

    fun ask(question: Question): Asked {
        open = null
        return Asked(question)
    }

    /** Whether the next thing the user says answers a question. */
    val waiting get() = open != null && now() - since < ANSWER_MS

    /** The user said something, so this question is over either way. */
    fun take(): Question? = open?.takeIf { now() - since < ANSWER_MS }.also { drop() }

    /** Halo said something else after the question, so a yes could mean that. One that still waits to be read stays. */
    fun close() { open = null }

    /** True when the user still had to answer. */
    fun drop(): Boolean {
        latest++
        return (open != null).also { open = null }
    }
}
