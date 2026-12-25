package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Names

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

    // These are in many notes and say nothing about anyone.
    private val COMMON = ("a an the and or but not no yes of to in on at by for from with as is am are was were be been has have had do does did can will would should i im me my mine you your " +
        "he she it its we our they their them his her this that these those there here when what who how about always never please user users likes like " +
        "\u05d0\u05e0\u05d9 \u05d0\u05ea\u05d4 \u05d0\u05ea \u05d4\u05d5\u05d0 \u05d4\u05d9\u05d0 \u05e9\u05dc \u05e9\u05dc\u05d9 \u05e2\u05dc \u05e2\u05dd \u05dc\u05d0 \u05db\u05df \u05d9\u05e9 \u05d6\u05d4 \u05d6\u05d5 \u05d2\u05dd \u05db\u05dc \u05de\u05d4 \u05de\u05d9").split(' ').toSet()
    /**
     * Whether [text] has something of what Halo knows about the user. One telling word of one of these [facts] is enough, because an answer can
     * put them in other words. ponytail: it misses an answer that uses none of the words.
     */
    fun tells(text: String, facts: List<String>): Boolean {
        val said = Names.words(text).toSet()
        return facts.any { fact -> Names.words(fact).any { it !in COMMON && it in said } }
    }

    /** For the side that answers questions, in the place of all that it knows about the user. */
    const val STRANGER = "\n\nThe phone is locked now, so anyone near it could be talking. You know nothing about its owner but what was said in this talk, and you have no past_talks and no use_phone. " +
        "When they ask for something that needs the phone, or that only Halo's memory, calendar or earlier talks know, say that they have to unlock the phone and ask again."

    /** What questions go to. One from a locked phone has a chat that never knew anything personal, and each lock begins both anew. */
    class Chats(private val briefing: () -> String, private val make: suspend (briefing: () -> String) -> ServerChat) {
        private var open: ServerChat? = null
        private var shut: ServerChat? = null
        // An answer that uses an old talk is personal, and so is every later one in that chat.
        var recalled = false
        suspend fun of(locked: Boolean): ServerChat = if (locked) shut ?: make { STRANGER }.also { shut = it } else open ?: make(briefing).also { open = it }
        fun lock() {
            open = null
            shut = null
            recalled = false
        }
    }
}
