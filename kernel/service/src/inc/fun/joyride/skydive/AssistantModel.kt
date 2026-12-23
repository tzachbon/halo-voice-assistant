package inc.`fun`.joyride.skydive

/** What answers the user during a session. All calls come from the main thread. */
internal interface AssistantModel : AutoCloseable {
    fun start()
    fun resize(next: Pair<Int, Int>)
    /** Runs [applied] once recording has really started or stopped. */
    fun setRecording(enabled: Boolean, applied: () -> Unit)
    /** The window under the last picture may have changed. */
    fun interrupt()
    /** Halo's own panel appeared or went away after the last picture. */
    fun cover()
}
