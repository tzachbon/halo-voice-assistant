package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent

/** Where a sentence of the user belongs. */
internal enum class Lane {
    /** A job on the phone. */
    PHONE,
    /** A correction of the job that runs. */
    CHANGE,
    /** A question that needs more than the voice knows. */
    ASK,
    /** Nothing that Halo has to do. */
    TALK
}

/**
 * What was true when the user began to speak: [round] grows with every stop, [question] was open, and [job] was running.
 * Words count only for what the user knew when they said them.
 */
internal class Turn(val id: String, val round: Int, val locked: Boolean, val question: Any?, val job: Job?,
    /** The sentence that was still being sorted then. */
    private val before: Turn? = null,
    /** From here on, these words hold back no call and no text any more. Only the first time counts. */
    val leave: () -> Unit = {}) {
    /** Whether the voice model waits for something from Halo. */
    var handed = false
    /** The user said something after it that nobody could sort, or that was only an answer. So these words allow no call and no note without a question any more. */
    var doubted = false
    /** What Halo began to do for these words. */
    var became: Job? = null

    /** The job that these words can be about: what the last sentence before them became, or else what ran when they began. */
    val about: Job? get() = generateSequence(before) { it.before }.firstNotNullOfOrNull { it.became } ?: job

    /** Whether Halo was stopped since then. [now] is the round that counts now. Whatever is old does nothing. */
    fun old(now: Int) = round != now

    /** Whether these words can answer the question that is [open] now. A yes that began under one card can't answer the next one. */
    fun answers(open: Any?) = open != null && open === question
}

/**
 * One finished sentence. [said] is what the user really said. [lane] is null until it was sorted. [moved] is true once it went from one
 * lane to another. A [late] one ended after the user already began to say something else. It can stop something, and never start or agree.
 */
internal class Request(val turn: Turn, val lane: Lane?, val said: String, val moved: Boolean = false, val late: Boolean = false)

/**
 * What Halo does for a [request]. [words] is all that the user asked for, also when this only goes on with an earlier request.
 * It can go on after its last action, for example while a card is open. Whatever it still waits for holds it.
 */
internal class Job(val request: Request, val words: String = request.said,
    /** The one that this goes on with. Both are the same task, so they share what is known about it. No other job ever sees that. */
    from: Job? = null) {
    val errand: Errand = from?.errand ?: Errand()
    val obstacle: Obstacle = from?.obstacle ?: Obstacle()
    private val holds = mutableSetOf<Any>()
    /** Whether something of it is still going on, so nothing else may begin. */
    val held get() = holds.isNotEmpty()
    /** Call the returned function when that is over. Only the first call counts, so a time limit can call it as well. */
    fun hold(): () -> Unit = Any().also(holds::add).let { mine -> { holds.remove(mine) } }
    /** It was stopped, so nothing holds it any more. */
    fun stop() = holds.clear()
}

/** The one request that waits until Halo is done with what it works on. */
internal class Next(
    /** Whether nothing is going on, and nobody is saying something that could change this. */
    private val free: () -> Boolean, private val now: () -> Long, private val later: (Long, () -> Unit) -> Unit, private val start: (Job) -> Unit) {
    companion object {
        private const val LOOK_MS = 100L
        /** After this long, the user can have changed their mind. */
        const val OLD_MS = 60_000L
    }
    var job: Job? = null
        private set
    private var since = 0L

    /** [next] waits from now on. It takes the place of the one that waited. */
    fun wait(next: Job) {
        val first = job == null
        job = next
        since = now()
        if (first) look()
    }
    // It looks again and again, so no end of anything can be missed.
    private fun look() {
        if (job != null) if (free()) go() else later(LOOK_MS, ::look)
    }
    /** Its turn has come. A call that waited long asks first. */
    fun go() {
        val mine = job ?: return
        job = null
        if (now() - since > OLD_MS) mine.request.turn.doubted = true
        start(mine)
    }
    fun clear() { job = null }
}

/**
 * Keeps a sentence that the user finished before a yes from taking back what they agreed to after it. Sorting can take seconds, so its work
 * can come later than that yes. Then it waits until what they agreed to is done.
 */
internal class Behind(
    /** Whether something is under way that the user said yes to. */
    private val delivering: () -> Boolean, private val later: (Long, () -> Unit) -> Unit) {
    companion object { private const val LOOK_MS = 100L }
    private val finished = mutableSetOf<Turn>()
    private val older = mutableSetOf<Turn>()
    private var waiting: Any? = null
    /** Whether a sentence still waits. */
    val waits get() = waiting != null

    /** The user finished this sentence, and it is not known yet where it belongs. */
    fun ended(turn: Turn) { finished.add(turn) }
    /** The user said yes to something. */
    fun agreed() {
        older.addAll(finished)
        finished.clear()
    }
    /** Runs [work] for [request], now or once nothing is under way that it could take back. A newer one takes its place, as always. */
    fun start(request: Request, work: () -> Unit) {
        finished.remove(request.turn)
        val mine = Any().also { waiting = it }
        val old = request.turn in older
        fun look() {
            if (waiting !== mine) return
            if (old && delivering()) return later(LOOK_MS, ::look)
            waiting = null
            work()
        }
        look()
    }
    /** Halo was stopped, so nothing that waits may start. */
    fun clear() { waiting = null }
}

/** Whether Halo or its voice asked something that the user can be answering now. Nobody answers a question much later. */
internal class Asking(private val now: () -> Long) {
    private var until = 0L
    // How often the user began to talk, now and at that question.
    private var talked = 0
    private var at = 0

    /** What the user says next can be the answer, also when it sounds like a request. */
    val waits get() = now() < until
    /** Halo said [text]. What it says after a question, such as "Sent.", does not take that back. */
    fun asked(text: String) {
        if ('?' !in text) return
        until = now() + Confirmation.ANSWER_MS + text.length * 100L
        at = talked
    }
    fun began() { talked++ }
    /** With a voice that hears the user all the time, they can have begun before the question. Then their words are no answer to it. */
    private fun heard(live: Boolean) = !live || talked != at
    /** The user said something. */
    fun answered(live: Boolean) { if (heard(live)) until = 0L }
    /** Whether [speech] is only a no, and not the answer to a question. */
    fun drops(speech: String, live: Boolean) = Consent.drops(speech) && !(waits && heard(live))
}
