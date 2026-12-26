package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Names

/**
 * What Halo read back to the user. [names] are what a yes can call the person, and null when it is about something else.
 * [yes] is then whether some words are a yes to exactly that.
 * [act] runs after a yes, and always reports whether the screen shows what comes next. A server's model then learns [after].
 */
internal class Question(val toCall: Boolean, val names: List<String>?, val after: String = "", val yes: (String) -> Boolean = { false },
    /** Whether it presses a button in an app. That waits until the user has finished talking. */
    val presses: Boolean = false,
    /** Not null when it waits until the user has finished talking, because nobody can undo it. Halo says this when that end never comes. */
    val late: Line? = if (presses) Phrases.notPressed else null,
    val act: (done: (Boolean) -> Unit) -> Unit) {
    /** The job that asked. After a yes, that one goes on. */
    var job: Job? = null
    /** Whether it is about something of Halo's own, such as a note or a workflow. */
    val own get() = names == null && !presses
    /** Whether it is about a call or a message. */
    val contacts get() = names != null && !presses
    /** False when the user agreed, and the phone then did not do it. Null when it was not tried, because the yes was taken back. */
    var worked: Boolean? = true
    /** Whether it still happens after [speech], which came after the yes. [line] is what Halo said. */
    fun lets(speech: String, line: String) = Consent.letsPress(speech, line) || own && agreed(speech)
    fun agreed(speech: String) = if (names == null) yes(speech) else Consent.agrees(speech, toCall, names) || presses && Consent.presses(speech)
    /** The last check before [act]. A yes that began before this question, or under another one, is none. One from a locked phone presses no button. */
    fun agreed(request: Request) = request.turn.answers(this) && !(presses && request.turn.away) && agreed(request.said)
    /** Whether [turn] can be a no to this question, whose card is [shown]. They began while that card was there, or before any card, but after they had asked for exactly this. */
    fun meets(turn: Turn, shown: Any?) = shown != null && (turn.card === shown ||
        turn.card == null && !turn.chatted && !turn.expected && job.let { it != null && turn.number > it.request.turn.number })
    /** What a no can name: the person as it was read aloud, and as the user said it, which can be in the other alphabet. */
    val who get() = names?.firstOrNull()?.let { Names.called(it, job?.request?.said.orEmpty()) }.orEmpty()
    fun refused(speech: String) = if (names == null) Consent.declines(speech) else Consent.refuses(speech, toCall, who) || presses && Consent.declines(speech)
    /** Whether [speech] is a stop by its words, and still only a no to this, such as "don't save that". With a message that came [besides] something else, that has to stay. */
    fun forbidden(speech: String, besides: Boolean) = if (own) Consent.declinesOwn(speech) else contacts && besides && Consent.forbids(speech, toCall, who)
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
        /** It was not read as written, or more was said after it, so a yes could be about that. Only the card can answer it now. */
        fun unread() { if (current) drop() }
    }

    fun ask(question: Question): Asked {
        open = null
        return Asked(question)
    }

    /** What the next thing the user says can answer. */
    val question get() = open?.takeIf { now() - since < ANSWER_MS }
    val waiting get() = question != null

    /** Whether [speech] would be a yes to the open question. It stays open. */
    fun agrees(speech: String) = waiting && open?.agreed(speech) == true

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
