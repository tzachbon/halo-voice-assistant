package inc.`fun`.joyride.skydive

/**
 * What a locked phone, or one with its screen off, means for a session. Anyone near it can be talking then, so everything is refused
 * that isn't named here.
 */
internal object Lock {
    enum class Step { NOTHING, END, LOCK, UNLOCK }

    /** [off]: there is no phone screen now, and [away] is what was true until now. [goesOn]: the voice can go on without it, and the user wants that. */
    fun step(off: Boolean, away: Boolean, goesOn: () -> Boolean) = when {
        off == away -> Step.NOTHING
        !off -> Step.UNLOCK
        goesOn() -> Step.LOCK
        else -> Step.END
    }

    /** Whether words that begin now could be anyone's. [born]: the user began them while there was no phone screen. A watch is [trusted] when it has a PIN. */
    fun anyone(away: Boolean, born: Boolean, watch: Boolean, trusted: Boolean) = !trusted || !watch && (away || born)

    /**
     * Whether nothing may come of the words of [turn] on the phone: no touch, call, text, note or setting. Asked right before each of them.
     * Words from before a lock are of an older [round], and words that began while it was locked stay locked after the unlock.
     * With a [watch] that has a PIN it is surely the user, also when the phone is locked.
     */
    fun bars(turn: Turn?, round: Int, away: Boolean, watch: Boolean) = turn != null && (turn.old(round) || turn.locked) || away && !watch

    /** Whether the microphone can be turned off or on from the notification. On a locked phone only off, because anyone can tap there. */
    fun mutes(muted: Boolean, away: Boolean, watch: Boolean) = !muted || !away || watch

    /**
     * Whether a sentence that is reported [now] can have begun before the unlock. The service reports it late, and the microphone knows when a
     * voice [began] and when it last [sounded]. Only for a moment, because music would go on for hours.
     */
    fun began(began: Long, sounded: Long, unlocked: Long, now: Long) =
        unlocked > 0 && began in 1..unlocked && now - unlocked <= Unreported.REPORT_MS && now - sounded <= Unreported.REPORT_MS

    private val TOOLS = setOf("reply", "done", "close")
    /** Whether a model may use [tool] for the words of [turn]. */
    fun allows(tool: String, turn: Turn) = !turn.locked || tool in TOOLS

    /**
     * Whether a [line] of this talk may be known on a locked phone. Only where it comes from counts, because no words can tell what is private.
     * Before the lock, Halo could say what it knows about the user. While it was locked, it knew nothing of that.
     */
    fun crosses(line: Said.Line) = line.locked || line.who == Said.Who.YOU

    /** What a question begins with. On a locked phone, how far a task is stays out of it. */
    fun intro(locked: Boolean, progress: () -> String, quotes: String) = if (locked) quotes else progress() + quotes

    /** What the new voice has to know, without saying it. */
    const val VOICE = "The phone was locked a moment ago, so this is a new session. You see what the user said before that, but not what was answered, and you don't know it any more. " +
        "Don't answer those old sentences now. Wait until someone speaks."

    /** For the side that answers questions, in the place of all that it knows about the user. */
    const val STRANGER = "\n\nThe phone is locked now, so anyone near it could be talking. You know nothing about its owner but what they said in this talk, and you have no past_talks and no use_phone. " +
        "You don't see what Halo answered before the lock, so don't guess it. " +
        "When they ask for something that needs the phone, or that only Halo's memory, calendar or earlier talks know, say that they have to unlock the phone and ask again."

    /** What questions go to. One from a locked phone has a chat that never knew anything personal, and each lock begins both anew. */
    class Chats(private val briefing: () -> String, private val make: suspend (briefing: () -> String) -> ServerChat) {
        private var open: ServerChat? = null
        private var shut: ServerChat? = null
        suspend fun of(locked: Boolean): ServerChat = if (locked) shut ?: make { STRANGER }.also { shut = it } else open ?: make(briefing).also { open = it }
        fun lock() {
            open = null
            shut = null
        }
    }
}

/**
 * Puts a new voice in the place of the old one. The old one may finish its line, and then the new one has to start, each within [limit]. These
 * are timers of their own, because a request can go on although it was cancelled. Without a new voice, [end] runs.
 */
internal class Handover(private val later: (Long, () -> Unit) -> Unit, private val limit: () -> Long, private val end: () -> Unit) {
    private var latest: Any? = null
    private val old = mutableListOf<() -> Unit>()

    /** [leave] learns what to run once the old voice is quiet, and [start] begins the new one. The old one is closed when the new one is there, or when its time is over. */
    fun begin(leave: (() -> Unit) -> Unit, close: () -> Unit, start: () -> Unit) {
        val mine = Any().also { latest = it }
        var begun = false
        fun quiet() {
            // Another lock can have come in between.
            if (begun || latest !== mine) return
            begun = true
            later(limit()) { if (latest === mine) failed() }
            start()
        }
        old.add(close)
        later(limit()) {
            if (old.remove(close)) close()
            quiet()
        }
        leave(::quiet)
    }
    /** The new voice can be heard. */
    fun there() {
        latest = null
        old.toList().also { old.clear() }.forEach { it() }
    }
    fun failed() {
        if (latest == null) return
        latest = null
        end()
    }
}
