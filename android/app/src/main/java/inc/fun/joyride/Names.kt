package inc.`fun`.joyride

/** Finds names that sound like what was heard, also between Hebrew and English spelling. */
internal object Names {
    /** Close enough to use. Calls and texts still read the real name aloud first. */
    const val CLOSE = .75f
    /** Close enough to ask about. */
    const val MAYBE = .5f
    /** Two names this near each other are a question, not a choice. */
    const val TIE = .1f

    private val double = Regex("(.)\\1+")
    private val between = Regex("[^\\p{L}\\p{N}]+")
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
        return text.replace(double, "$1")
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

    /** How a word can sound, with and without its vowels. */
    private fun sounds(word: String) = (if ('ו' in word) listOf("o", "b") else listOf("")).map { vav ->
        sound(word, vav).let { it to it.filterNot { letter -> letter in "aeiou" } }
    }

    // Vowels are heard wrong most often, and Hebrew hardly writes them, so consonants count twice.
    private fun alike(a: List<Pair<String, String>>, b: List<Pair<String, String>>) =
        a.maxOf { one -> b.maxOf { two -> (near(one.first, two.first) + 2 * near(one.second, two.second)) / 3 } }

    // "Dana's" is not "Dana", and a Hebrew name can have such a mark inside.
    private val inside = Regex("(?<=\\p{L})['’׳](?=\\p{L})")

    fun words(text: String) = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        .filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
        .replace(inside, "").split(between).filter(String::isNotEmpty)

    private val known = java.util.concurrent.ConcurrentHashMap<String, Pair<List<List<Pair<String, String>>>, List<Pair<String, String>>>>()

    /** Works out the sounds of [name] once, because that is the slow part. */
    fun learn(name: String) = known.getOrPut(name) { words(name).let { it.map(::sounds) to sounds(it.joinToString("")) } }

    /**
     * What the user can call [person], when that is who they meant with [request]: the words in it that sound like the name. With none, as in
     * "call my wife", it can be any of its words. With "text Dana and Robert", Robert is no word for Dana.
     */
    fun called(person: String, request: String): Set<String> {
        val all = words(request)
        val near = all.filter { word -> listOf(word, word.removePrefix("ל")).any { it.length > 1 && scorer(it)(person) >= CLOSE } }
        return (words(person) + near.ifEmpty { all }).toSet()
    }

    /** Scores names from 0 to 1 against [heard]. Every word that was heard has to fit. Extra words in a name cost a little. */
    fun scorer(heard: String): (String) -> Float {
        val wanted = words(heard)
        val each = wanted.map(::sounds)
        val joined = sounds(wanted.joinToString(""))
        return { name ->
            val (found, whole) = learn(name)
            if (wanted.isEmpty() || found.isEmpty()) 0f else maxOf(alike(joined, whole),
                each.map { word -> found.maxOf { alike(word, it) } }.average().toFloat() - .02f * maxOf(0, found.size - wanted.size))
        }
    }
}
