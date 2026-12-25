package inc.`fun`.joyride.skydive

/**
 * Whether the microphone hears a voice, from how loud it is. The watch tells the phone at once, because the service reports seconds later
 * that the user talks, and what they say can be a no.
 */
internal class Voiced {
    companion object {
        const val LOUD = .12
        const val PAUSE_MS = 600L
    }
    private var last = 0L
    private var on = false

    /** True when a voice begins, false when it ended, and null when nothing changed. */
    fun hears(loudness: Double, now: Long): Boolean? {
        if (loudness > LOUD) {
            last = now
            return if (on) null else true.also { on = true }
        }
        return if (on && now - last > PAUSE_MS) false.also { on = false } else null
    }
}
