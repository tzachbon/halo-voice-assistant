package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent

/**
 * What Halo read back to the user. [names] are what a yes can call the person, and null when it is about something else.
 * [yes] is then whether some words are a yes to exactly that.
 * [act] runs after a yes, and always reports whether the screen shows what comes next. A server's model then learns [after].
 */
internal class Question(val toCall: Boolean, val names: List<String>?, val after: String = "", val yes: (String) -> Boolean = { false },
    val act: (done: (Boolean) -> Unit) -> Unit) {
    /** The job that asked. After a yes, that one goes on. */
    var job: Job? = null
    fun agreed(speech: String) = if (names == null) yes(speech) else Consent.agrees(speech, toCall, names)
    /** The last check before [act]. A yes that began before this question, or under another one, is none. */
    fun agreed(request: Request) = request.turn.answers(this) && agreed(request.said)
    fun refused(speech: String) = if (names == null) Consent.declines(speech) else Consent.refuses(speech, toCall)
}

/** Holds one question. It counts only for the very next thing the user says, and only when all of it was read aloud. */
internal class Confirmation(private val now: () -> Long) {
    companion object { const val ANSWER_MS = 30_000L }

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
        /** More was said after it, so a yes could be about that. */
        fun unread() { if (current) open = null }
    }

    fun ask(question: Question): Asked {
        open = null
        return Asked(question)
    }

    /** What the next thing the user says can answer. */
    val question get() = open?.takeIf { now() - since < ANSWER_MS }
    val waiting get() = question != null

    /** The user said something, so this question is over either way. */
    fun take(): Question? = question.also { drop() }

    /** Halo said something else after the question, so a yes could mean that. One that still waits to be read stays. */
    fun close() { open = null }

    /** True when the user still had to answer. */
    fun drop(): Boolean {
        latest++
        return (open != null).also { open = null }
    }
}
