package inc.`fun`.joyride.skydive

/** Which of the user's sentences began with a phone screen. A request can arrive after a newer sentence began, and it names its own. */
internal class Sentences {
    /** Whether the phone was without a screen at any time in this session. Without a watch it never is, and then nothing here counts as locked. */
    var shut = false
    private val open = mutableSetOf<String>()

    fun began(id: String, away: Boolean) { if (!away && id.isNotEmpty()) open.add(id) }

    /** Whether something from [turns] could have begun on a locked phone. One that nobody knows could be from before an unlock. */
    fun locked(turns: List<String>) = shut && !open.containsAll(turns)
}
