package inc.`fun`.joyride.skydive

import android.content.Context
import android.os.Handler
import inc.`fun`.joyride.PhoneActions

/** Turns speech into text. */
internal interface Ears : AutoCloseable {
    fun listen(language: String, switch: Boolean = true)
    fun cancel()

    /** True when it hears the user also while Halo works or talks. */
    val steady get() = false
    /** Runs before the session starts. */
    suspend fun open() {}
    /** Only for one that also talks. False when it can't talk now, so the phone's voice says it. */
    fun speak(text: String) = false
    /** Halo itself asks the user something now, or no longer does. Nothing else may talk meanwhile. */
    fun hush(on: Boolean) {}
    /** Something it should know but not say. */
    fun note(text: String) {}
    /** The user's request is dealt with. */
    fun done() {}
}

/** Everything a session with the user's own server reaches outside Halo. Only the conversation tests replace it. */
internal class Outside(
    val ears: (Context, Listener.Events) -> Ears = ::Listener,
    val live: (SkydiveForeground, Listener.Events) -> Ears = ::LiveCall,
    val voice: (Context, Handler, VoiceSettings, (String) -> Unit, (String) -> Unit, (String) -> Unit, () -> Unit) -> LabelSpeech.Speaker = ::SystemVoice,
    val chat: (String, String, String, String) -> ServerChat = ::ServerChat,
    val phone: (Context) -> PhoneActions = ::PhoneActions
) {
    companion object { var now = Outside() }
}
