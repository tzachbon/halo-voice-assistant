package inc.`fun`.joyride.skydive

import org.json.JSONObject

/** Where a call with GPT-Live runs: on this device, or on the watch. */
internal interface CallLine {
    /** These can come from any thread, except [opened]. */
    interface Events {
        /** Events can be sent now. Main thread. */
        fun opened()
        fun event(text: String)
        /** The call broke, and does not come back. */
        fun lost()
    }

    /** Prepares the call and returns what the service needs to know about it. */
    suspend fun offer(): String
    /** Connects with what the service said. */
    suspend fun answer(sdp: String)
    fun send(event: JSONObject)
    /** Whether the user can be heard, and whether they can hear the voice. Both are off at first. */
    fun sound(mic: Boolean, speaker: Boolean)
    fun close()
}
