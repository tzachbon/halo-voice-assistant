package inc.`fun`.joyride.skydive

import android.content.Context
import android.os.Handler
import inc.`fun`.joyride.ChatCredentials
import inc.`fun`.joyride.PhoneActions
import inc.`fun`.joyride.QuickActions

/** Turns speech into text. */
internal interface Ears : AutoCloseable {
    fun listen(language: String, switch: Boolean = true)
    fun cancel()

    /** True when it hears the user also while Halo works or talks. */
    val steady get() = false
    /** Runs before the session starts. */
    suspend fun open() {}
    /** Only for one that also talks. See [ServerModel]. */
    fun speak(text: String) = false
    fun read(line: String, message: Boolean, told: ((Boolean) -> Unit)?) = false
    val reading get() = false
    /** Whether it still waits for the words of an older sentence. */
    val overdue get() = false
    fun cut() {}
    /** Something it should know but not say. */
    fun note(text: String) {}
    /** The user's request is dealt with. */
    fun done() {}
}

/** Everything a session with the user's own server reaches outside Halo. Only the conversation tests replace it. */
internal class Outside(
    val ears: (Context, Listener.Events) -> Ears = ::Listener,
    val own: (Context, Listener.Events) -> Ears = ::PhoneEars,
    val live: (SkydiveForeground, Listener.Events) -> Ears = ::LiveCall,
    val voice: (Context, Handler, VoiceSettings, (String) -> Unit, (String) -> Unit, (String) -> Unit, () -> Unit) -> LabelSpeech.Speaker = ::SystemVoice,
    val chat: (String, String, String, String) -> ServerChat = ::ServerChat,
    val plan: ((Boolean) -> ChatCredentials, String) -> ServerChat = ::PlanChat,
    val phone: (Context) -> PhoneActions = ::PhoneActions,
    val quick: (Context) -> QuickActions = ::QuickActions,
    val whatsapp: String = "com.whatsapp",
    /** Trades what a call with GPT-Live needs to know, with the user's sign-in. Null for the real service. */
    val trade: ((String) -> String)? = null
) {
    companion object { var now = Outside() }
}
