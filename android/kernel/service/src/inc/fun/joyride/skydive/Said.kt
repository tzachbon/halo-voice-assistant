package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Names

/**
 * What was said in this session, in the order in which it began. It is kept only in memory, and nothing of it goes into the log.
 * A line gets its place when someone begins to talk, and its text when they are done.
 */
internal class Said {
    enum class Who(val label: String) { YOU("You"), HALO("Halo") }
    data class Source(val title: String, val url: String)

    class Line(val who: Who, val id: String) {
        /** Null while it is being said, and empty when nothing came of it. */
        var text: String? = null
            internal set
        /** Where an answer comes from. */
        var sources = emptyList<Source>()
            internal set
        override fun toString() = "${who.label}: $text"
    }

    companion object {
        /** Whether [said] has at least half of the words of [line]. */
        fun half(line: String, said: String): Boolean {
            val words = Names.words(line)
            val heard = Names.words(said).toMutableList()
            return words.isNotEmpty() && words.count(heard::remove) * 2 >= words.size
        }
    }

    private val lines = mutableListOf<Line>()
    // The answer that is being read, as long as no line has got its sources.
    private var cited: Pair<List<String>, List<Source>>? = null

    /** Someone begins to talk. The line stays open until [close]. */
    fun open(who: Who, id: String) { lines.add(Line(who, id)) }

    /** They are done. An empty [text] leaves the line out. A line is closed only once, so what comes later with its [id] is ignored. */
    fun close(who: Who, id: String, text: String) {
        val mine = lines.lastOrNull { it.who == who && it.id == id && it.text == null }
            ?: if (id.isNotEmpty() && lines.any { it.who == who && it.id == id }) return else Line(who, id).also(lines::add)
        val clean = text.trim().replace(Regex("\\s+"), " ")
        mine.text = clean
        if (who == Who.HALO) cited?.takeIf { (pieces) -> pieces.any { half(it, clean) } }?.let { (_, sources) ->
            cited = null
            mine.sources = sources
        }
    }

    /** A whole line at once. */
    fun add(who: Who, text: String) = close(who, "", text)

    /** The [sources] of the answer that begins now go to the first line of Halo's with at least half of the words of one of its [pieces], and to no other. */
    fun cite(pieces: List<String>, sources: List<Source>) { cited = pieces to sources }

    /** Up to here everything is finished. [since] goes on from it the next time. */
    val mark get() = lines.indexOfFirst { it.text == null }.let { if (it < 0) lines.size else it }

    /** The finished lines from [mark] on, up to the first one that is still open. Of more than [limit] characters, the newest lines are kept. */
    fun since(mark: Int, limit: Int): List<Line> {
        var left = limit
        return lines.subList(minOf(mark, this.mark), this.mark).filter { !it.text.isNullOrEmpty() }
            .takeLastWhile { left -= it.toString().length; left >= 0 }
    }

    /** The newest finished lines that began before the user's sentence with this [id], at most [count]. */
    fun before(id: String, count: Int): List<Line> {
        val end = lines.indexOfLast { it.who == Who.YOU && it.id == id }
        return (if (end < 0) lines else lines.subList(0, end)).filter { !it.text.isNullOrEmpty() }.takeLast(count)
    }
}
