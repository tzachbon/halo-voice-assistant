package inc.`fun`.joyride

import android.content.Context
import org.json.JSONArray

/** What the user asked Halo to remember. It is shared with ChatGPT, or the user's own server, when a session starts, and synced for a Halo user. See [HaloUser]. */
internal class Memory(context: Context) {
    private val store = context.getSharedPreferences("memory", Context.MODE_PRIVATE)

    /** Empty until the user saves one. */
    var name: String
        get() = store.getString("name", null).orEmpty()
        set(value) = store.edit().putString("name", value.trim().take(40)).apply()

    var notes: List<String>
        get() = JSONArray(store.getString("notes", "[]")).let { all -> List(all.length(), all::getString) }
        set(value) = store.edit().putString("notes", JSONArray(value).toString()).apply()

    /** False when there is no room left. */
    fun remember(note: String): Boolean {
        val next = remember(notes, note) ?: return false
        notes = next
        return true
    }

    /** The same in the place of [old]. */
    fun replace(old: String, note: String): Boolean {
        notes = replace(notes, old, note) ?: return false
        return true
    }

    /** The forgotten note, or null if nothing or more than one thing matches. */
    fun forget(words: String): String? {
        val note = match(notes, words) ?: return null
        notes = notes - note
        return note
    }

    companion object {
        // Every note is sent with every session, so keep the total small.
        const val MAX_CHARS = 3_000

        /** Nobody can see these on a card, so they are never saved. */
        val unseen = Regex("[\\p{Cf}\\x{E0100}-\\x{E01EF}\\x{FE00}-\\x{FE0F}\\x{3164}\\x{2800}]")
        fun clean(text: String) = text.replace(unseen, "").replace(Regex("\\s+"), " ").trim()

        private val filler = setOf("i", "im", "am", "that")
        /** "I'm vegan" and "I am vegan." are the same note. Every sign stays, because "O+" is not "O-". */
        private fun key(note: String) = clean(note).lowercase().replace(Regex("['’]"), "").trimEnd('.', ',', '!').split(' ').let { all -> all.filterNot(filler::contains).ifEmpty { all } }

        /** With [note] in the place of [old], or null when [old] is gone or there is no room. */
        fun replace(notes: List<String>, old: String, note: String) = if (old in notes) remember(notes - old, note) else null

        fun remember(notes: List<String>, raw: String): List<String>? {
            val note = clean(raw)
            val next = notes.filterNot { key(it) == key(note) } + note
            return next.takeIf { note.isNotEmpty() && next.sumOf(String::length) <= MAX_CHARS }
        }

        /** The user's [edited] notes, with what Halo remembered or forgot since [before] while the form was open. */
        fun merge(before: List<String>, edited: List<String>, now: List<String>) = edited - (before - now.toSet()).toSet() + (now - before.toSet())

        fun match(notes: List<String>, raw: String): String? {
            val words = clean(raw)
            if (words.isEmpty()) return null
            return notes.firstOrNull { it.equals(words, ignoreCase = true) }
                ?: notes.singleOrNull { it.contains(words, ignoreCase = true) }
        }
    }
}
