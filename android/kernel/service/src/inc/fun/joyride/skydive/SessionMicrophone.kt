package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.R

/** Starts with recording disabled. Connection and user actions are ordered on the main thread. */
internal class SessionMicrophone(
    private val record: (Boolean, () -> Unit) -> Unit,
    private val status: (Int) -> Unit
) {
    @Volatile var muted = false
        private set
    var connected = false
        private set
    private var held = false
    private var recording = false
    private var request = 0
    // False from a request to record until recording has really stopped.
    private var silent = true
    private var waiting: (() -> Unit)? = null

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

    /** Pause while a reply is read aloud, so Halo never hears itself. Only the latest [ready] runs. */
    fun hold(ready: () -> Unit) {
        waiting = ready
        if (!held) {
            held = true
            if (connected) apply()
        }
        proceed()
    }

    fun release() {
        waiting = null
        if (!held) return
        held = false
        if (connected) apply()
    }

    private fun proceed() {
        if (!silent) return
        waiting.also { waiting = null }?.invoke()
    }

    private fun apply() {
        val wanted = !muted && !held
        fun report() = status(when {
            muted -> R.string.microphone_muted
            held -> R.string.speaking
            else -> R.string.listening
        })
        if (wanted == recording) return report()
        recording = wanted
        if (wanted) silent = false
        val id = ++request
        record(wanted) {
            if (id == request) {
                report()
                silent = !wanted
                proceed()
            }
        }
    }
}
