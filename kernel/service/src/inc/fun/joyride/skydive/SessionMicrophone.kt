package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.R

/** Starts with recording disabled. Connection and user actions are ordered on the main thread. */
internal class SessionMicrophone(
    private val record: (Boolean, () -> Unit) -> Unit,
    private val status: (Int) -> Unit
) {
    @Volatile var muted = false
        private set
    private var connected = false
    private var held = false
    private var recording = false

    fun connect() {
        if (connected) return
        connected = true
        apply()
    }

    fun mute(value: Boolean) {
        if (muted == value) return
        muted = value
        if (connected) apply()
        else status(if (value) R.string.connecting_muted else R.string.connecting)
    }

    /** Pause while a reply is read aloud, so Skydive never hears itself. */
    fun hold(value: Boolean) {
        if (held == value) return
        held = value
        if (connected) apply()
    }

    private fun apply() {
        val wanted = !muted && !held
        fun report() = status(if (muted) R.string.microphone_muted else R.string.listening)
        if (wanted == recording) return report()
        recording = wanted
        record(wanted) { if (recording == wanted) report() }
    }
}
