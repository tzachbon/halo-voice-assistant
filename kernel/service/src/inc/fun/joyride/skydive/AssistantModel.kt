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
    /** Whether it has a voice of its own, so the phone's voice says nothing. */
    val talks get() = false
    /** Reads one of Halo's own lines in that voice. [told] learns whether the user heard all that it [must] hold. False when the phone has to. */
    fun read(line: String, must: List<String>, told: ((Boolean) -> Unit)?) = false
    val reading get() = false
    /** What is being read is not needed any more. */
    fun cut() {}
    /** Something it should know but not say. */
    fun note(text: String) {}
    /** Whether the user can also answer Halo's questions aloud. Otherwise Halo never learns what was said. */
    val hears get() = false
    /** The user said yes to [question] by touch. */
    fun approved(question: Question) { question.act {} }
    /** Time to finish a sentence that Halo cannot hear the end of. */
    val linger get() = 0L
}
