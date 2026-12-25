package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Provider

/** Who sees the screen, who listens and talks, and who answers questions. [picked] is null until that last one was chosen or stored. */
internal data class Choice(val brain: Provider, val voice: Provider, val picked: Provider?) {
    /** What has to be there before the choice can count, in the order in which setup asks for it. */
    enum class Need(val step: Int) { SIGN_IN(R.string.step_sign_in), SERVER(R.string.step_server), VOICE(R.string.step_voice) }

    /** Without a pick, ChatGPT if anything else uses it already, so the user's own server alone stays alone. */
    val talk get() = picked ?: if (brain == Provider.CHATGPT || voice == Provider.CHATGPT) Provider.CHATGPT else Provider.SELF

    /** Whether anything needs the ChatGPT sign-in. */
    val chatGpt get() = Provider.CHATGPT in listOf(brain, voice, talk)
    /** Whether anything needs the user's server. Its voice server is another one. */
    val server get() = Provider.SELF in listOf(brain, talk)

    fun missing(signedIn: Boolean, serverReady: Boolean, voiceReady: Boolean) = listOfNotNull(
        Need.SIGN_IN.takeIf { chatGpt && !signedIn },
        Need.SERVER.takeIf { server && !serverReady },
        Need.VOICE.takeIf { voice == Provider.SELF && !voiceReady })

    /** The texts that say what [who] gets. What a self-hosted voice shares is a text of its own. */
    fun shares(who: Provider): List<Int> {
        val screen = brain == who
        val questions = talk == who
        val hears = who == Provider.CHATGPT && voice == who
        if (screen && questions && hears) return listOf(R.string.sharing_notice)
        return listOfNotNull(
            R.string.sharing_screen.takeIf { screen },
            (if (screen) R.string.sharing_talk_too else R.string.sharing_talk).takeIf { questions },
            R.string.sharing_voice.takeIf { hears })
    }
}
