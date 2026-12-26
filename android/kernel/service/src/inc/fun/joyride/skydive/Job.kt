package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent

/** What some words of the user stop. */
internal enum class Halt {
    /** Nothing. */
    NONE,
    /** Everything, also what Halo remembers of the task. */
    ALL,
    /** What Halo does now. The task waits for the user. */
    PAUSE,
    /** What is about to happen. The rest of the words changes the task, or is a request of its own. */
    CHANGE;

    companion object {
        /** [dropped]: it is a plain no to what Halo does. [answers]: Halo asked for something, so "don't call me tonight" can be that. */
        fun of(said: String, dropped: Boolean, answers: Boolean) = when {
            Consent.pauses(said) -> PAUSE
            dropped || Consent.onlyHalts(said) && !(answers && Consent.leaves(said)) -> ALL
            Consent.corrects(said) && !answers -> CHANGE
            else -> NONE
        }
    }
}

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
internal class Turn(id: String, private var round: Int, val locked: Boolean, val question: Any?, val job: Job?,
    /** The sentence that was still being sorted then. */
    private val before: Turn? = null,
    /** From here on, these words hold back no call and no text any more. Only the first time counts. */
    val leave: () -> Unit = {}) {
    /** Empty until the service names the sentence. That comes after its first word, and all the rest here is from that word. */
    var id = id
        private set
    fun named(id: String) { this.id = id }
    /** Whether the voice model waits for something from Halo. */
    var handed = false
    /** The user said something after it that nobody could sort, or that was only an answer. So these words allow no call and no note without a question any more. */
    var doubted = false
        get() = field || from?.doubted == true
    /** Halo had just asked for something, so small talk is the answer to that. */
    var expected = false
    /** The number of the question that they are the answer to then, see [Asking]. */
    var wanted = 0
    /** Whether the voice had asked something in its own words just before. Then a "no" is for that. */
    var chatted = false
    /** Whether they can be the answer to the question with this [number], which is the newest one. */
    fun meets(number: Int) = expected && wanted == number
    /** The card that was on the screen then, also when it could not be answered aloud yet. */
    var card: Any? = null
    /** Who that card was for, as it named them. */
    var names: Set<String> = emptySet()
    /** The sentence that these words are the rest of. A doubt about it can come later, such as when it ends again with other words. */
    var from: Turn? = null
    /** There was no phone screen when the user began, because it was off or locked. So these words never touch it, also after an unlock. */
    var away = false
        private set
    private var shut = false
    /** [away] is true now, and [shut] was true at any time in this session. */
    fun phone(away: Boolean, shut: Boolean) { this.away = away; this.shut = shut }
    /** Nobody saw these words begin, so they could be from before an unlock. On a phone that was never locked, nothing is. */
    fun unseen() {
        away = shut
        // So they are no answer to a card either.
        card = null
        names = emptySet()
        number = -1
    }
    /** Which sentence of the session this is. Only for a voice that hears the user all the time. */
    var number = 0
    /** Whether they arrived only after the user began to say the next thing. */
    var overtaken = false
        private set
    /** Such words can still be a request. They agree to nothing, because nobody knows what they were about. */
    fun overtake() {
        overtaken = true
        doubted = true
    }
    /** What Halo began to do for these words. */
    var became: Job? = null

    /** The job that these words can be about: what the last sentence before them became, or else what ran when they began. */
    val about: Job? get() = generateSequence(before) { it.before }.firstNotNullOfOrNull { it.became } ?: job

    /** Whether Halo was stopped since then. [now] is the round that counts now. Whatever is old does nothing. */
    fun old(now: Int) = round != now
    /** The sentence that the user is already saying, when the words of this one come late. */
    var after: Turn? = null
    /** The user began to say this only after the stop that [now] comes from. */
    fun goesOn(now: Int) { round = now }

    /** Whether these words can answer the question that is [open] now. A yes that began under one card can't answer the next one. */
    fun answers(open: Any?) = open != null && open === question
}

/**
 * One finished sentence. [said] is what the user really said. [lane] is null until it was sorted. [moved] is true once it went from one
 * lane to another. A [late] one ended after the user already began to say something else. It can stop something, and never start or agree.
 */
internal class Request(val turn: Turn, val lane: Lane?, val said: String, val moved: Boolean = false, val late: Boolean = false)

/** What Halo does for a [request]. [words] is all that the user asked for, also when this only goes on with an earlier request. */
internal class Job(val request: Request, val words: String = request.said) {
    /** Whether it is from a locked phone. No yes changes that. [Errand.locked] keeps it for the whole task. */
    val away get() = request.turn.away
    /** Whether the user said this after [other]. */
    fun after(other: Request) = request.turn.number > other.turn.number
}

/**
 * Keeps a sentence that the user finished before a yes from taking back what they agreed to after it. Sorting can take seconds, so its work
 * can come later than that yes. Then it waits until what they agreed to is done.
 */
internal class Behind(
    /** Whether something is under way that the user said yes to. */
    private val delivering: () -> Boolean, private val later: (Long, () -> Unit) -> Unit) {
    companion object {
        private const val LOOK_MS = 100L
        // Nothing sorts that long. Each one keeps its card and its job.
        private const val KEPT = 20
    }
    private val finished = mutableSetOf<Turn>()
    private val older = mutableSetOf<Turn>()
    private var waiting: Any? = null
    /** Whether a sentence still waits. */
    val waits get() = waiting != null

    /** The user finished this sentence, and it is not known yet where it belongs. */
    fun ended(turn: Turn) { finished.add(turn); if (finished.size > KEPT) finished.remove(finished.first()) }
    /** The user said yes to something. */
    fun agreed() {
        older.addAll(finished)
        while (older.size > KEPT) older.remove(older.first())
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

/**
 * Whether Halo or its voice asked something that the user can be answering now. Nobody answers a question much later, unless a task waits for
 * it. [task] is the number of the one that can. [sorting]: a sentence that can be the answer is still being sorted, so nobody knows yet whether
 * the question is over. A yes to a card has its own time, see [Confirmation].
 */
internal class Asking(private val task: () -> Int? = { null }, private val sorting: () -> Boolean = { false }, private val now: () -> Long) {
    private var until = 0L
    private var due = 0L
    // The task that can't go on without the answer, now and before the user said something.
    private var asker: Int? = null
    private var before: Int? = null
    /** The number of the newest question that needs an answer. */
    var number = 0
        private set
    // How often the user began to talk, now and at that question.
    private var talked = 0
    private var at = 0

    /** What the user says next can be the answer, also when it sounds like a request. */
    val waits get() = now() < until
    /** Whether Halo can't go on without what the user says next, also after "Tell me what to write.". Then small talk is the answer. */
    val needs get() = now() < due || asker != null && asker == task()
    /** Whether any question is open. Whatever Halo does without the model has to ask this first, because the words can be the answer. */
    val open get() = waits || needs || sorting()
    /** Halo said [text], and [needed] an answer, for the task [by]. What it says after a question, such as "Sent.", does not take that back. */
    fun asked(text: String, needed: Boolean = false, by: Int? = null) {
        if ('?' !in text && !needed) return
        val end = now() + Confirmation.ANSWER_MS + text.length * 100L
        if ('?' in text) until = end
        if (needed) { due = end; asker = by; number++ }
        at = talked
    }
    /** What the user said was no answer to the question with this [number], such as "hold on". So Halo still needs one. */
    fun again(number: Int) {
        if (needs || number != this.number) return
        // They can have begun the answer already, and it is still the same question. That of a task has no time of its own, so it ends with the task.
        asker = before
        if (before == null) due = now() + Confirmation.ANSWER_MS
    }
    /** This was the answer to the question with this [number]. An older sentence can have opened that again, but a newer question stays. */
    fun met(number: Int) { if (number == this.number) { due = 0L; asker = null; this.number++ } }
    /** The user answered it with a tap. */
    fun over() {
        if (needs) before = asker
        until = 0L; due = 0L; asker = null
    }
    /** The task is over, also by touch, and its question with it. One that the voice asked by itself stays. */
    fun ended() {
        val mine = asker ?: before
        if (asker != null) over()
        // What is still being sorted is no answer to it either.
        if (mine != null) { before = null; number++ }
    }
    fun began() { talked++ }
    /** How many sentences the user began. */
    val count get() = talked
    /** With a voice that hears the user all the time, they can have begun before the question. Then their words are no answer to it. */
    private fun heard(live: Boolean) = !live || talked != at
    /** The user said something. */
    fun answered(live: Boolean) { if (heard(live)) over() }
    /** Whether [speech] is only a no, and not the answer to a question. */
    fun drops(speech: String, live: Boolean) = Consent.drops(speech) && !(open && heard(live))
}
