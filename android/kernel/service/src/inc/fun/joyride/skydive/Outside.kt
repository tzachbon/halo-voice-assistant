package inc.`fun`.joyride.skydive

import android.content.Context
import android.os.Handler
import inc.`fun`.joyride.ChatCredentials
import inc.`fun`.joyride.Notices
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
    fun read(line: String, message: Boolean, told: ((Boolean) -> Unit)?) = false
    /** Whether its voice talks now, or is about to. */
    val reading get() = false
    /** Whether it still reads a line that the user needs to its end, such as a question that can be answered already. */
    val asks get() = false
    /** Whether it still waits for the words of an older sentence. */
    val overdue get() = false
    fun cut() {}
    /** The user agreed to something by touch. */
    fun tapped() {}
    /** Something it should know but not say. */
    fun note(text: String) {}
}

/** Everything a session with the user's own server reaches outside Halo. Only the conversation tests replace it. */
internal class Outside(
    val ears: (Context, Listener.Events) -> Ears = ::Listener,
    val own: (Context, Listener.Events) -> Ears = ::PhoneEars,
    val live: (SkydiveForeground, Listener.Events) -> Ears = ::LiveCall,
    val voice: (Context, Handler, VoiceSettings, (String) -> Unit, (String) -> Unit, (String) -> Unit, () -> Unit) -> LabelSpeech.Speaker = ::SystemVoice,
    val chat: (String, String, String, String, Role) -> ServerChat = ::ServerChat,
    val plan: ((Boolean) -> ChatCredentials, String, Role) -> ServerChat = ::PlanChat,
    val phone: (Context) -> PhoneActions = ::PhoneActions,
    val quick: (Context) -> QuickActions = ::QuickActions,
    val notices: (Context) -> Notices = { Notices(it) },
    val whatsapp: String = "com.whatsapp",
    /** Trades what a call with GPT-Live needs to know, with the user's sign-in. Null for the real service. */
    val trade: ((String) -> String)? = null,
    /** How long a sentence of the user waits to be sorted, in milliseconds. */
    val sorting: Long = Role.SORT.limit,
    /** Finds old talks by words and day. ponytail: none are kept yet, so the conversation side isn't offered this. */
    val talks: suspend (String, String) -> String = { _, _ -> "There are no old talks." }
) {
    companion object { var now = Outside() }
}
