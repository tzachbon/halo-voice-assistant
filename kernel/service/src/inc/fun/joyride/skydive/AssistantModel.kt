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
    /** Says it in the model's own voice. False when the phone has to read it. */
    fun speak(text: String) = false
    /** What Halo said in the phone's voice, for a model that did not hear it. */
    fun note(text: String) {}
    /** Whether the user can also answer Halo's questions aloud. Otherwise Halo never learns what was said. */
    val hears get() = false
    /** The user said yes to [question] by touch. */
    fun approved(question: Question) { question.act() }
    /** Time to finish a sentence that Halo cannot hear the end of. */
    val linger get() = 0L
}
