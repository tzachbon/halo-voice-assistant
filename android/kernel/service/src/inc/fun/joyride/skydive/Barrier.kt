package inc.`fun`.joyride.skydive

/**
 * The last wait before something goes out while the user talks through their watch. A "no" can still be on its way from there.
 * The watch answers in order, so once it answered, every word it had passed on before is here. Main thread only.
 */
internal class Barrier(private val now: () -> Long, private val later: (Long, () -> Unit) -> Unit, private val ping: (Int) -> Unit,
    /** Whether something that was due at that time has to wait, because the user talks, or could have begun to and nobody reported it yet. */
    private val talking: (due: Long) -> Boolean) {
    companion object {
        const val ANSWER_MS = 3_000L
        const val LONGEST_MS = 20_000L
        private const val AGAIN_MS = 100L
    }

    private inner class Pass(val due: Long, val wanted: () -> Boolean, val done: (Boolean) -> Unit) {
        val end = now() + LONGEST_MS
        /** The question that the watch has to answer now. */
        var asked = 0

        fun next() {
            if (!wanted()) return over(false)
            if (now() >= end) return over(false)
            // Words alone take nothing back, such as "thanks". What they mean decides, so Halo hears them out and asks once more.
            if (talking(due)) { asked = 0; return later(AGAIN_MS, ::next) }
            val mine = ++serial
            asked = mine
            ping(mine)
            later(ANSWER_MS) { if (asked == mine) over(false) }
        }

        fun over(ok: Boolean) {
            asked = 0
            if (open.remove(this)) done(ok)
        }
    }

    private var serial = 0
    private val open = mutableListOf<Pass>()

    /** [done] learns whether what was [due] then may go out now. It may not once it isn't [wanted] any more, or when the watch doesn't answer. */
    fun pass(due: Long, wanted: () -> Boolean, done: (Boolean) -> Unit) = Pass(due, wanted, done).also(open::add).next()

    /** The watch answered question [n]. Not [secure] means that it is locked now, or could be someone else's. */
    fun answered(n: Int, secure: Boolean) {
        val pass = open.firstOrNull { it.asked != 0 && it.asked == n } ?: return
        when {
            !secure || !pass.wanted() -> pass.over(false)
            talking(pass.due) -> pass.next()
            else -> pass.over(true)
        }
    }

    /** The connection is gone. */
    fun close() { for (pass in open.toList()) pass.over(false) }
}
