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

    private val TOOLS = setOf("reply", "done", "close")
    /** Whether a model may use [tool] for the words of [turn]. */
    fun allows(tool: String, turn: Turn) = !turn.locked || tool in TOOLS

    /**
     * Whether a [line] of this talk may be known on a locked phone. Only where it comes from counts, because no words can tell what is private.
     * Before the lock, Halo could say what it knows about the user. While it was locked, it knew nothing of that.
     */
    fun crosses(line: Said.Line) = line.locked || line.who == Said.Who.YOU

    /** What the new voice has to know, without saying it. */
    const val VOICE = "The phone was just locked, so anyone near it could be talking. You see what the user said before that, but not what was answered, and you don't know it any more. " +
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
