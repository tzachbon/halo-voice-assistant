package inc.`fun`.joyride

/** Finds names that sound like what was heard, also between Hebrew and English spelling. */
internal object Names {
    /** Close enough to use. Calls and texts still read the real name aloud first. */
    const val CLOSE = .75f
    /** Close enough to ask about. */
    const val MAYBE = .5f
    /** Two names this near each other are a question, not a choice. */
    const val TIE = .1f

    private val hebrew = mapOf('א' to "a", 'ב' to "b", 'ג' to "g", 'ד' to "d", 'ה' to "a", 'ז' to "z", 'ח' to "k", 'ט' to "t",
        'י' to "i", 'כ' to "k", 'ך' to "k", 'ל' to "l", 'מ' to "m", 'ם' to "m", 'נ' to "n", 'ן' to "n", 'ס' to "s", 'ע' to "a",
        'פ' to "b", 'ף' to "b", 'צ' to "s", 'ץ' to "s", 'ק' to "k", 'ר' to "r", 'ש' to "s", 'ת' to "t")
    private val latin = listOf("sch" to "s", "sh" to "s", "ch" to "k", "kh" to "k", "ck" to "k", "ph" to "b", "th" to "t", "tz" to "s",
        "ts" to "s", "x" to "ks", "c" to "k", "q" to "k", "j" to "g", "v" to "b", "w" to "b", "p" to "b", "f" to "b", "y" to "i", "h" to "")

    /** One rough spelling per sound. The Hebrew letter vav is a vowel in some names and a V in others. */
    private fun sound(word: String, vav: String): String {
        var text = word
        for ((from, to) in latin) text = text.replace(from, to)
        text = text.replace("וו", "b").map { if (it == 'ו') vav else hebrew[it] ?: it.toString() }.joinToString("")
        return text.replace(Regex("(.)\\1+"), "$1")
    }

    private fun near(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty()) return if (a == b) 1f else 0f
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1)
            next[0] = i + 1
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
            row = next
        }
        return 1f - row[b.length].toFloat() / maxOf(a.length, b.length)
    }

    // Vowels are heard wrong most often, and Hebrew hardly writes them, so consonants count twice.
    private fun alike(a: String, b: String) = listOf("o", "b").maxOf { x -> listOf("o", "b").maxOf { y ->
        val one = sound(a, x)
        val two = sound(b, y)
        fun bones(text: String) = text.filterNot { it in "aeiou" }
        (near(one, two) + 2 * near(bones(one), bones(two))) / 3
    } }

    private fun words(text: String) = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        .filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
        .split(Regex("[^\\p{L}\\p{N}]+")).filter(String::isNotEmpty)

    /** Whether any part of [who] was said in [speech]. */
    fun mentioned(who: String, speech: String): Boolean {
        val heard = words(speech)
        return words(who).any { part -> part.length > 1 && heard.any { word ->
            // Hebrew joins "to" and "the" to the name.
            maxOf(alike(part, word), if (word.length > 2 && word[0] in "לאהו") alike(part, word.drop(1)) else 0f) >= CLOSE
        } }
    }

    /** From 0 to 1. Every word that was heard has to fit. Extra words in [name] cost a little. */
    fun score(heard: String, name: String): Float {
        val wanted = words(heard)
        val found = words(name)
        if (wanted.isEmpty() || found.isEmpty()) return 0f
        val each = wanted.map { word -> found.maxOf { alike(word, it) } }.average().toFloat() - .02f * maxOf(0, found.size - wanted.size)
        return maxOf(each, alike(wanted.joinToString(""), found.joinToString("")))
    }
}
