package inc.`fun`.joyride.skydive

/** Ends a talk that nobody is having any more. All times are in milliseconds. */
internal class Quiet(private val start: Long, private val longest: Long = LONGEST_MS) {
    companion object {
        /** Without a screen, where nobody sees that Halo still listens. */
        const val AWAY_MS = 120_000L
        const val LONGEST_MS = 7_200_000L
    }
    private var last = start

    /** Somebody spoke, or Halo did something. */
    fun stir(now: Long) { last = now }

    /** Whether the talk is over [now]. While Halo is [busy], it isn't quiet. */
    fun over(now: Long, limit: Long, busy: Boolean): Boolean {
        if (busy) last = now
        return now - last >= limit || now - start >= longest
    }
}
