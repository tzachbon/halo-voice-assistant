package inc.`fun`.joyride.skydive

import android.content.Context
import android.os.Handler
import inc.`fun`.joyride.ChatCredentials
import inc.`fun`.joyride.PhoneActions
import inc.`fun`.joyride.QuickActions
import java.time.ZonedDateTime

/** Turns speech into text. */
internal interface Ears : AutoCloseable {
    fun listen(language: String, switch: Boolean = true)
    fun cancel()

    /** True when it hears the user also while Halo works or talks. */
    val steady get() = false
    /** Runs before the session starts. A voice of its own learns what was said [before]. */
    suspend fun open(before: List<Said.Line> = emptyList()) {}
    /** Only for one that also talks. See [ServerModel]. */
    fun read(line: String, message: Boolean, told: ((Boolean) -> Unit)?) = false
    /** Whether its voice talks now, or is about to. */
    val reading get() = false
    /** Whether it still reads a line that the user needs to its end, such as a question that can be answered already. */
    val asks get() = false
    /** Whether it still waits for the words of an older sentence. */
    val overdue get() = false
    fun cut() {}
    /** Another one takes its place. It hears nothing more, and what it is saying goes on to its end. [then] runs after that. */
    fun leave(then: () -> Unit) = then()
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
    val whatsapp: String = "com.whatsapp",
    /** Trades what a call with GPT-Live needs to know, with the user's sign-in. Null for the real service. */
    val trade: ((String) -> String)? = null,
    /** How long a sentence of the user waits to be sorted, in milliseconds. */
    val sorting: Long = Role.SORT.limit,
    /** How long a talk stays open while nobody speaks and nothing runs, in milliseconds. True when there is no screen that shows that Halo still listens. */
    val quiet: (Boolean) -> Long = { if (it) Quiet.AWAY_MS else 600_000L },
    /** At a lock, how long the old voice may go on with its line, and then how long the new one may take to start, in milliseconds. */
    val handover: () -> Long = { 10_000L },
    /** How long one can last in any case. */
    val longest: () -> Long = { Quiet.LONGEST_MS },
    /** What time it is. */
    val clock: () -> ZonedDateTime = ZonedDateTime::now,
    /** Finds old talks by words and day, in place of the ones that Halo kept. */
    val talks: (suspend (String, String) -> String)? = null
) {
    companion object { var now = Outside() }
}
