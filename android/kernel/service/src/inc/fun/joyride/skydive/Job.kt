package inc.`fun`.joyride.skydive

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
    /** The user said something after it that nobody could sort. It can have been a correction, so a call asks first. */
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

/** What Halo does for a [request]. [words] is all that the user asked for, also when this only goes on with an earlier request. */
internal class Job(val request: Request, val words: String = request.said)
