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
internal class Turn(val id: String, val round: Int, val locked: Boolean, val question: Any?, val job: Job?) {
    /** Whether Halo was stopped since then. [now] is the round that counts now. Whatever is old does nothing. */
    fun old(now: Int) = round != now

    /** Whether these words can answer the question that is [open] now. A yes that began under one card can't answer the next one. */
    fun answers(open: Any?) = open != null && open === question
}

/** One finished sentence. [said] is what the user really said. [moved] is true once it went from one lane to another. */
internal class Request(val turn: Turn, val lane: Lane, val said: String, val moved: Boolean = false)

/** What Halo does for a [request]. [words] is all that the user asked for, also when this only goes on with an earlier request. */
internal class Job(val request: Request, val words: String = request.said)
