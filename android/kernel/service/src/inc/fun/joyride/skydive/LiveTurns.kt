package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Names
import org.json.JSONArray
import org.json.JSONObject

/**
 * Decides what a GPT-Live event means for Halo. A handover from the voice model only says that it waits for something for one
 * sentence of the user. Its own text is never read. Work starts with the finished transcript of that sentence, once, and only
 * such a transcript can answer a question from Halo. [Sorter] says which sentences start work.
 */
internal class LiveTurns(
    /** What is true when a sentence begins. Its ID can come later. */
    private val stamp: (String) -> Turn,
    /** The question that the user can answer now. */
    private val open: () -> Any?,
    /** Whether a call or text was announced and is about to run. */
    private val pending: () -> Boolean, private val closes: (String) -> Boolean,
    /** An answer, a stop or a goodbye, for Halo to act on. It is empty when an answer was not understood. */
    private val work: (Request) -> Unit,
    /** Any other finished sentence. Halo sorts it. */
    private val sort: (Request) -> Unit,
    /** The voice model waits for something for the sentence with this ID, which is over. */
    private val handed: (String) -> Unit,
    /** Whether nothing will come from Halo for that sentence any more. */
    private val silent: (String) -> Boolean,
    /** Gets what the user and the voice model say. */
    private val said: Said,
    /** The voice model waits for something, but the sentence had no words. */
    private val again: () -> Unit,
    private val send: (JSONObject) -> Unit,
    private val later: (Long, () -> Unit) -> Unit,
    /** Whether the user talks now. */
    private val talks: (Boolean) -> Unit,
    /** Whether some words are a yes to the card that is on the screen, or null when there is none that this sentence can be about. */
    private val card: (Turn) -> ((String) -> Boolean)?,
    /** Says once more that the card needs a tap. */
    private val remind: () -> Unit,
    /** Whether that sentence only lets an answer go on that the user interrupted. Then nobody has to sort it. */
    private val goOn: (String) -> Boolean = { false },
    /** The words of the voice model, as they come. */
    private val voice: (String) -> Unit = {},
    /** Whether an app that the user asked for was missing. Then a sentence without words can be about that, and nothing else may take its place, such as a search on the web. */
    private val waitingForApp: () -> Boolean = { false },
    /** Runs with each word of news, because its sound comes later. */
    private val announcementText: () -> Unit = {},
    /** Runs when a line from [read] is over, or the voice model stops talking. */
    private val idle: () -> Unit) {
    companion object {
        private const val LONGEST = 500
        // How many finished sentences can still end again with other words. What the service repeats of an older one does nothing.
        private const val KEPT = 20
        // The service reads anything without a channel aloud, so what must stay silent needs this one.
        private const val SILENT = "commentary"
        private const val SPOKEN = "speakable"
        // The end of a sentence can still be playing this long after its last words arrived as text. In recorded calls it was mostly half a second,
        // and up to one. The service told 0.6 to 2.4 seconds late that the user talks, so a yes after the message is rarely too early. One that began
        // up to about two seconds before its end can count. The microphone would know better, but it also hears Halo's own voice.
        const val TAIL_MS = 1_000L
        // A line that it has not begun by then does not come any more.
        private const val BEGIN_MS = 3_000L
        // A first word that no sentence follows does not hold back a call for longer. The same goes for a sentence whose words never arrive, once the
        // next one began. What waits for those is cancelled.
        private const val LOST_MS = 10_000L
        // Without a new word for this long, the voice model has stopped, although its end never came. The user gets twice as long.
        private const val STILL_MS = 5_000L

        /** Closes a handover. Halo takes care of it. */
        const val HAS = "Halo has this. Go on talking, and say nothing about the result until you are told."
        /** Closes a handover that came too late for Halo to do anything. */
        const val NOTHING = "Halo has nothing to add here. If you have not answered this yet, answer it yourself now."

        // What it may put around a line. Anything else could change what the user agrees to.
        private const val BEFORE = "ok|okay|sure|alright|all right|right|great|perfect|got it|of course|no problem|so|well|and|im|i am|just|בסדר|אוקיי|אוקי|סבבה|טוב|בטח|הנה|אז|אני"
        private const val AFTER = "now|right now|for you|please|עכשיו|בבקשה"
        private const val NUMBER = "zero|oh|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|" +
            "twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|million|" +
            "[ובלהמכש]{0,2}(?:אפס|אחד|אחת|שתיים|שניים|שתי|שני|שלוש|שלושה|ארבע|ארבעה|חמש|חמישה|שש|שישה|שבע|שבעה|שמונה|תשע|תשעה|עשר|עשרה|עשרים|שלושים|ארבעים|חמישים|" +
            "שישים|שבעים|שמונים|תשעים|מאה|מאתיים|מאות|אלף|אלפיים|אלפים|חצי|רבע)"
        // These only belong to a number between two others, so none of them stands for one.
        private const val JOIN = "and|point|double|נקודה"
        private const val SAID = "(?:(?:point|double|נקודה) )?(?:$NUMBER)(?= |$)(?: (?:(?:$JOIN) )?(?:$NUMBER)(?= |$))*+"

        private val number = Regex(NUMBER)
        private val join = Regex(JOIN)
        private val prefix = Regex("[ובלהמכש]{1,2}")
        private val coins = listOf("dollars" to "\\$|dollars?|usd|דולרים|דולר", "shekels" to "₪|shekels?|nis|ils|שקלים|שקל|ש[\"״]ח", "euros" to "€|euros?|eur|אירו|יורו", "pounds" to "£|pounds?|gbp")
            .map { (word, all) -> Regex("(?<!\\p{L})(?:$all)(?!\\p{L})", RegexOption.IGNORE_CASE) to " $word " }

        /** Writes amounts in one way. The point stays, because "1.00" is not "100". */
        private fun even(text: String): String {
            var next = text.replace(Regex("([\\$€£₪])\\s*([.,]?\\d(?:[\\d.,]*\\d)?)")) { "${it.groupValues[2]} ${it.groupValues[1]}" }
            for ((coin, word) in coins) next = next.replace(coin, word)
            return next.replace(Regex("(?<=\\d),(?=\\d{3}(?!\\d))"), "").replace(Regex("(?<!\\p{L})[.,](?=\\d)"), " point ").replace("%", " percent ")
                // "10mg" is a number and a unit.
                .replace(Regex("(?<=\\d)(?=\\p{L})|(?<=\\p{L})(?=\\d)"), " ")
        }

        // Emoji, also "1\uFE0F\u20E3" and "\u203C", signs such as "<", and the minus in "-20". A plus is said or belongs to a phone number.
        private val unsaid = Regex("(?!\\+)[\\p{So}\\p{Sm}\\p{Me}\\x{FE0F}\\x{203C}\\x{2049}]")
        // "5 - 6 people" and "050-123" have none.
        private val minus = Regex("(?<![\\p{L}\\p{N}]|\\p{N}\\s)[-\\x{2010}-\\x{2014}\\x{2212}]\\s?\\p{Sc}?\\s?[.,]?\\d")
        /** Whether a voice could leave something out of [text] that changes what it means. */
        fun silent(text: String) = unsaid.containsMatchIn(text) || minus.containsMatchIn(text)
        /** Whether the user has to see the question [line] about [text], because a voice can leave some of it out. All of a "?" can stay unsaid, also when it is a field or a line of its own. */
        fun seen(line: String, text: String) = silent(line) || text.lines().any { it.isNotBlank() && Names.words(it).isEmpty() }

        // Buttons that an app draws as text: back, close and menu.
        private val drawn = Regex("[\\x{2190}-\\x{21FF}\\x{27F0}-\\x{27FF}\\x{2900}-\\x{297F}\\x{2B00}-\\x{2B11}\\x{D7}\\x{25C0}\\x{25C1}\\x{2794}\\x{1F519}\\x{2715}\\x{2716}\\x{2630}\\x{2261}\\x{22EE}\\x{22EF}\\x{FE0E}\\x{FE0F}\\s]+")
        /** Whether [text] can be the name of a chat: a voice says something for it, or the question about it needs a tap. */
        fun titles(text: String) = Names.words(text).isNotEmpty() || silent(text) && !drawn.matches(text)

        private val numbers = Regex("(?<![^ ])(?:$SAID|\\d+)(?= |$)(?: (?:$SAID|\\d+)(?= |$))*+")
        /** The words of [text], with every number as the same sign. The voice says "ten" for "10". */
        private fun spoken(text: String) = Names.words(even(text)).joinToString(" ").replace(numbers, "#").split(' ').filter(String::isNotEmpty)

        /** How a part of a line with digits in it can be written. Only a phone number can be grouped in another way. */
        private fun digits(part: String): String {
            val words = Names.words(part)
            val all = words.joinToString("")
            if (all.length >= 7 && all.all(Char::isDigit)) return all.toList().joinToString(" ?")
            return words.joinToString(" ") { word -> Regex("\\d+|\\D+").findAll(word).joinToString(" ?") { Regex.escape(it.value) } }
                // "ב-10" is also written as one word.
                .replace(Regex("(?<=\\p{L}\\\\E) (?=\\\\Q\\d)"), " ?")
        }

        /**
         * Whether [said] ends with [line], word for word.
         * ponytail: a number that is said in words only has to be a number. The card shows the right one.
         */
        fun covers(line: String, said: String): Boolean {
            val parts = even(line).split(Regex("\\s+")).flatMap { part ->
                val all = Names.words(part)
                // Words beside a number, such as in "10-year", have to be said. A Hebrew "ב-10" is one word when it is spoken.
                if (all.any { it.any(Char::isDigit) } && (all.all { it.all(Char::isDigit) } || all.size == 2 && prefix.matches(all[0]))) listOf(part) else all
            }
            val words = mutableListOf<String>()
            var at = 0
            while (at < parts.size) {
                if (parts[at].none(Char::isDigit)) { words.add(Regex.escape(parts[at++])); continue }
                // Numbers in a row are one group. Said as words they never end inside it, so nothing has to be tried twice.
                val run = parts.drop(at).takeWhile { it.any(Char::isDigit) || number.matches(it) || join.matches(it) }.dropLastWhile(join::matches)
                at += run.size
                words.add("(?:" + run.joinToString(" ") { if (it.any(Char::isDigit)) digits(it) else if (it == "point") "(?:point|נקודה)" else Regex.escape(it) } +
                    "|$SAID)")
            }
            if (words.isEmpty()) return false
            // Words are compared without signs, so one that the voice added has to be looked for, such as "<5" for "5".
            if (silent(said) && !silent(line)) return false
            val whole = Regex("(?:(?:$BEFORE) )*" + words.joinToString(" ") + "(?: (?:$AFTER))?")
            val heard = even(said)
            // It can still be finishing another sentence when it begins with this one.
            val starts = listOf(0) + Regex("[.!?][\"”’]*\\s+").findAll(heard).map { it.range.last + 1 }
            return starts.any { whole.matches(Names.words(heard.substring(it)).joinToString(" ")) }
        }

        /**
         * How far [said] is in the question [line] about a message: true from the first word of "Should I send it?" on, because the user knows who gets what
         * by then. False before that, or when something else follows. Null when the last word can still go on. With [ended], nothing more of that sentence comes.
         */
        fun asks(line: String, said: String, ended: Boolean): Boolean? {
            val end = listOf(Phrases.sendIt.english, Phrases.sendIt.hebrew).firstOrNull { line.endsWith(" $it") } ?: return false
            val message = line.removeSuffix(end)
            // The voice may add "for you" at the end.
            val ends = (listOf("") + AFTER.split('|')).map { Names.words("$end $it") }
            val last = Names.words(said).lastOrNull() ?: return null
            // It can also leave the question out. Then "I'm late now" is another message than "I'm late".
            if (ended && last == Names.words(message).lastOrNull() && covers(message, said)) return true
            // This runs for every few words, and most of them are not about the end.
            val near = ends.filter { all -> all.any { it.startsWith(last) } }
            // Most ends begin alike, so each beginning is only looked at once.
            fun upTo(heard: String, more: Int, fits: (String) -> Boolean) = near.flatMap { all -> all.indices.filter { fits(all[it]) }.map { all.take(it + more).joinToString(" ") } }
                .distinct().any { covers(message + it, heard) }
            if (upTo(said, 1) { it == last }) return true
            // "No." is not the beginning of "now".
            return if (said.last().isLetterOrDigit() && upTo(said.substringBeforeLast(' ', ""), 0) { it.startsWith(last) }) null else false
        }

        /** Whether a sentence stopped at "no". It could have been the beginning of "now". Any other half word was only cut off. */
        private fun denies(said: String) = Names.words(said).lastOrNull() == "no"

        fun content(text: String): JSONArray = JSONArray().put(JSONObject().put("type", "input_text").put("text", text))

        /** A long address can be more than fits. No letter takes more than four bytes. */
        private fun fitting(word: String): List<String> {
            if (word.toByteArray().size <= LONGEST) return listOf(word)
            return word.codePoints().toArray().toList().chunked(LONGEST / 4).map { part -> String(part.toIntArray(), 0, part.size) }
        }

        /** The service takes at most 500 bytes at a time. */
        fun chunks(text: String): List<String> {
            val all = mutableListOf(StringBuilder())
            for (word in text.split(' ').flatMap(::fitting)) {
                val next = if (all.last().isEmpty()) word else " $word"
                if (all.last().isNotEmpty() && (all.last().toString() + next).toByteArray().size > LONGEST) all.add(StringBuilder(word))
                else all.last().append(next)
            }
            return all.map { it.toString() }
        }
    }

    /** Whether Halo can do this at once, without a model. It is done only when that is all the user said. */
    var simple: (String) -> Boolean = { false }
    /** The voice model asked the user something in its own words, so what comes next can be the answer. */
    var asked: () -> Unit = {}
    /** The user begins a sentence. Once for each, unlike [talks]. */
    var begins: () -> Unit = {}
    /** The user's newest sentence is over, and its words are known. */
    var passed: (Turn) -> Unit = {}
    /** A sentence of the user ended again, with other words. */
    var revised: () -> Unit = {}
    /** Whether some words are a plain no to the card on the screen, also while its question is still being read. */
    var denies: (Turn, String) -> Boolean = { _, _ -> false }
    /** Whether some words are a no to a card that another one has replaced since. */
    var outdated: (Turn, String) -> Boolean = { _, _ -> false }
    /** Whether some words of the user only ask how far Halo is with something. */
    var observes: (String) -> Boolean = { false }
    // Whether the user has said anything yet. What the voice model asks before that is its greeting.
    private var greeted = false

    /** One sentence of the user. */
    private class Sentence(val turn: Turn) {
        // Null until the sentence is over.
        var words: String? = null
        // Whether it was dealt with without being sorted, so another handover for it is a repeat.
        var used = false
        // What arrived of it so far.
        val heard = StringBuilder()
        var muted = false
        // Whether Halo gave it up already. Its end can still come.
        var left = false
        // Whether the user took it back before its words arrived.
        var back = false
    }
    // The newest one. When the next one begins, nothing starts from an older one any more.
    private var now: Sentence? = null
    /** The first words of a sentence that has no ID yet. They come before that, and what was true then counts for all of it. */
    private class Word(val turn: Turn) {
        val heard = StringBuilder()
        var muted = false
        // The user agreed to something by touch after a mute, so this can't take that back.
        var left = false
    }
    private var word: Word? = null
    private val unfinished get() = now?.takeIf { it.words == null }
    // Those that a newer one followed before their words arrived. Such words can be a "no", so each still holds back a call and a text.
    private val older = mutableListOf<Sentence>()
    /** Whether the words of an older sentence are still missing. */
    val overdue get() = older.isNotEmpty()
    // Whether the user is saying something now.
    private val speaks get() = word != null || unfinished?.muted == false
    // Every sentence that began, the words of those that are over, and those that the voice model handed over before they began.
    private val known = mutableSetOf<String>()
    private val ended = mutableMapOf<String, Pair<Turn, String>>()
    private val ahead = mutableSetOf<String>()
    // Those that arrived too late for anything.
    private val dropped = mutableSetOf<String>()

    /** A line of Halo's that the voice model reads now. */
    private class Reading(val line: String, val message: Boolean, val told: (Boolean) -> Unit) {
        var said = ""
        var cut = false
        // Changes when the user or the voice model begins or ends a sentence.
        var turn = 0
        val covered get() = covers(line, said)
        // Whether the user has heard who gets what, so a yes already counts, or all of the news.
        var open = false
        // Set once that much arrived as text. The voice can still be saying the end of the message then.
        var soon: Any? = null
        val question get() = line.endsWith("?")
        /** Whether all of it was said and it can be answered. Text arrives before its sound, so the end of a short question is no sooner than [soon]. */
        val over get() = covered && (soon == null || open || cut)
        /** Nothing was said yet that could turn it around. */
        fun holds(ended: Boolean) = covered || open && (asks(true) ?: !(ended && denies(said)))
        /** A note can end like the question about a message, and nobody has heard it before its end. */
        fun asks(ended: Boolean) = if (message) asks(line, said, ended) else false
    }
    private var reading: Reading? = null
    // The line that was just read. More words after it can turn it around, such as "or should I cancel?".
    private var last: Reading? = null
    // What to say once the voice model has finished a line that nobody needs any more.
    private val held = mutableListOf<() -> Unit>()

    /** What the voice model says now. Its first words come before the [id]. */
    private class Talk(var id: String = "", var unheard: Boolean = false) { val words = StringBuilder() }
    private var talk: Talk? = null
    // Something that it should say now, and has not begun.
    private var due: Any? = null
    // Nobody waits for the end of these turns any more, so it must not end the next one.
    private val gone = mutableSetOf<String>()

    /** Whether it talks, or is about to. Nothing else can be said until it is done, because it can't be stopped. */
    val talking get() = talk != null || due != null || quiet

    private fun expect() {
        val mine = Any().also { due = it }
        later(BEGIN_MS) { if (due === mine) { due = null; idle() } }
    }

    /** It said [text], or began a turn. */
    private fun says(text: String) {
        due = null
        val mine = talk ?: Talk().also { talk = it }
        if (quiet) mine.unheard = true
        mine.words.append(text)
        val length = mine.words.length
        later(STILL_MS) { if (talk === mine && mine.words.length == length) { lose(mine); idle() } }
    }

    /** Its end got lost. */
    private fun lose(mine: Talk) {
        if (talk === mine) talk = null
        if (mine.id.isNotEmpty()) gone.add(mine.id)
        said.close(Said.Who.HALO, mine.id, if (mine.unheard) "" else mine.words.toString())
    }

    private fun voices(turn: JSONObject) {
        val id = turn.optString("id")
        talk?.let { if (it.id.isNotEmpty() && it.id != id) lose(it) }
        // It repeats the words that came before it.
        says(if (talk == null) turn.optString("transcript") else "")
        talk!!.id = id
        said.open(Said.Who.HALO, id)
        heardModel("turn.created", "")
    }

    private fun ends(turn: JSONObject) {
        val id = turn.optString("id")
        if (id in gone) return
        val mine = talk
        if (mine == null || mine.id.isEmpty() || mine.id == id) { talk = null; due = null }
        // What the user did not hear was not said.
        said.close(Said.Who.HALO, id, if (quiet || mine?.unheard == true) "" else turn.optString("transcript").ifEmpty { mine?.words?.toString().orEmpty() })
        heardModel("turn.done", "")
        idle()
    }

    /** Whether a line is being read that the user still needs. */
    val busy get() = reading?.cut == false
    /** Whether the voice model must not be heard, because it still reads a question that was already answered by touch. */
    val quiet get() = reading?.cut == true

    /**
     * Reads one of Halo's own [line]s aloud. [told] learns whether the user really heard it. It learns so again with each further word after news.
     * [message]: it asks whether to send a message, so a yes can come before its end.
     */
    fun read(line: String, message: Boolean = false, told: ((Boolean) -> Unit)? = null) {
        if (quiet) { held.add { read(line, message, told) }; return }
        last = null
        if ('?' in line) { counted.add(Asked(line)); if (counted.size > 8) counted.removeAt(0) }
        if (told != null) {
            val old = reading
            val mine = Reading(line, message, told).also { reading = it }
            old?.told?.invoke(false)
            later(8_000L + line.length * 100L) { finish(mine, mine.open) }
        }
        // Without an order it takes the line for something the user said, and says nothing before the user has spoken.
        append(null, SPOKEN, "Read this to the user now, word for word, and add nothing: \"$line\"")
        expect()
    }

    /** The line that is being read is not needed any more. The service cannot stop it, so it goes on unheard. */
    fun cut() { reading?.let { it.cut = true; talk?.unheard = true } }

    private fun finish(mine: Reading, ok: Boolean) {
        if (reading !== mine) return
        reading = null
        if (ok) mine.open = true
        if (!mine.cut) mine.told(ok)
        // News in other words can go on for longer than Halo waits, and the time to cancel begins after its last one.
        if ((ok || !mine.question) && !mine.cut && reading == null) last = mine
        held.toList().also { held.clear() }.forEach { it() }
        idle()
    }

    /** A line of Halo's own with a question in it. It counts from the moment Halo has it read, and the user can answer before the voice is at its end. */
    private class Asked(line: String) {
        private val all = spoken(line)
        private val end = spoken(line.substringBeforeLast('?').split(Regex("[.!?]\\s+")).last())
        private val heard = StringBuilder()
        /** The user began to talk since the voice began with it. */
        var answered = false
            private set
        fun hears(text: String) {
            heard.append(text)
            if (heard.length > LONGEST * 4) heard.delete(0, heard.length - LONGEST * 4)
        }
        /** Whether the last words of the voice are the beginning of it, or more. */
        fun began() { if (!answered) answered = spoken(heard.toString()).let { said -> said.indices.any { at -> said.drop(at).let { it == all.take(it.size) } } || over } }
        /** Whether the voice is at its question mark now. It can come in several turns. */
        val over get() = end.isNotEmpty() && spoken(heard.toString().substringBeforeLast('?')).takeLast(end.size) == end
    }
    private val counted = mutableListOf<Asked>()
    private fun began() { counted.forEach(Asked::began); begins() }
    /** Whether the voice is only at the end of a question that the user has answered. Without this, it would be open again. */
    private fun repeats(): Boolean {
        val mine = counted.indexOfLast { it.over }
        if (mine < 0) return false
        val answered = counted[mine].answered
        counted.subList(0, mine + 1).clear()
        return answered
    }

    private fun heardModel(kind: String, text: String) {
        // Nobody hears the rest of a question that was already answered by touch.
        counted.forEach { it.hears(text.ifEmpty { " " }) }
        if ('?' in text && !quiet && !repeats() && greeted) asked()
        // The voice's next sentence is not about news that the user already heard. It can be the news, when the voice took long to begin.
        if (kind == "turn.created" && reading == null) last?.takeIf { !it.question }?.let { if (it.open) last = null else it.said = "" }
        val mine = reading ?: return last?.let {
            it.said += text
            val holds = it.holds(kind != "text")
            // A question is closed now. News can go on, and the time to cancel it begins after its last word, also after a harmless "now".
            if (it.question && !holds) last = null
            if (holds) it.open = true
            if (!holds || !it.question && Names.words(text).isNotEmpty()) it.told(holds)
        } ?: Unit
        if (kind == "text") {
            mine.said += text
            if (mine.cut) return
            if (!mine.question && text.isNotBlank()) announcementText()
            opens(mine, false)
            if (reading !== mine || !mine.covered) return
            // The user can answer a question while its last word is still playing.
            if (!mine.question) mine.said.let { all -> later(TAIL_MS) { if (mine.said == all) finish(mine, true) } }
            else if (mine.over && mine.said.trimEnd().endsWith("?")) finish(mine, true)
            return
        }
        // A new voice turn can start without a leading space after "One moment."
        if (kind == "turn.created" && mine.said.lastOrNull() in listOf('.', '!', '?')) mine.said += " "
        mine.turn++
        if (kind == "turn.done" && !mine.cut && !mine.covered) opens(mine, true)
        if (reading !== mine) return
        if (kind == "turn.done") if (mine.over) finish(mine, true) else expire(mine)
    }

    /** The user can say yes as soon as they know who gets what. Anything but the rest of the question after that can turn it around. */
    private fun opens(mine: Reading, ended: Boolean) {
        val asks = mine.asks(ended) ?: if (ended && denies(mine.said)) false else return
        if (mine.open) { if (!asks) finish(mine, false) }
        else if (!asks) mine.soon = null
        else if (mine.soon == null) {
            val soon = Any().also { mine.soon = it }
            later(TAIL_MS) {
                if (reading !== mine || mine.soon !== soon || mine.cut) return@later
                mine.open = true
                if (mine.covered && mine.said.trimEnd().endsWith("?")) finish(mine, true) else mine.told(true)
            }
        }
    }

    /** That was another sentence, or not what the line says. The line counts as unread unless someone goes on talking. */
    private fun expire(mine: Reading) {
        val turn = ++mine.turn
        later(BEGIN_MS) { if (mine.turn == turn) finish(mine, mine.open) }
    }

    fun event(event: JSONObject) {
        // Android reads a null as the word "null". It would be the ID of every sentence, and all but the first would count as repeats.
        for (part in listOf("turn", "item")) event.optJSONObject(part)?.run { for (key in listOf("id", "text", "transcript", "user_bidi_turn_id", "target")) if (isNull(key)) remove(key) }
        when (event.optString("type")) {
            "input_transcript.added" -> if (word == null && unfinished == null) {
                began()
                talks(true)
                val mine = Word(stamp("")).also { word = it }
                mine.heard.append(event.words)
                later(LOST_MS) { lose(mine) }
            } else unfinished?.let { it.heard.append(event.words); wait(it) } ?: word?.heard?.append(event.words)
            "turn.created" -> if (event.optJSONObject("turn")?.optString("role") == "user") {
                val id = event.getJSONObject("turn").optString("id")
                // The service sent it again.
                if (id.isNotEmpty() && id in known) return
                unfinished?.takeUnless { it.left }?.let { mine ->
                    older.add(mine)
                    later(LOST_MS) { if (older.remove(mine)) abandon(mine) }
                }
                greeted = true
                // Before the stamp, so that it always counts this sentence too.
                if (word == null) { began(); talks(true) }
                now = Sentence(word?.turn?.also { it.named(id) } ?: stamp(id)).also { it.muted = word?.muted == true; it.left = word?.left == true }
                known.add(id)
                if (ahead.remove(id)) now!!.turn.handed = true
                word = null
                said.open(Said.Who.YOU, id)
                now!!.let { it.heard.append(event.getJSONObject("turn").optString("transcript")); wait(it) }
                // It stops talking when the user does.
                reading?.let { if (it.cut) finish(it, false) else it.turn++ }
            } else event.optJSONObject("turn")?.let(::voices)
            "turn.done" -> event.optJSONObject("turn")?.let {
                if (it.optString("role") == "user") {
                    val id = it.optString("id")
                    val text = it.optString("transcript").trim()
                    if (id in gone) return
                    ended[id]?.let { (turn, words) ->
                        // Other words for the same sentence can be a correction, such as "no, wait" after "thanks". They take back what waits or is being prepared.
                        // Nobody knows which are right, so neither agrees to anything. Only capitals and the end can differ, because "+44" is another number than "44".
                        fun plain(all: String) = all.lowercase().trimEnd('.', '!')
                        if (plain(words) != plain(text)) { turn.overtake(); said.unclear(id); revised(); if (pending() || text.isNotEmpty() && (closes(text) || denies(turn, text))) late(null, id, text, turn) }
                        return
                    }
                    val mine = unfinished?.takeIf { now -> now.turn.id == id }
                    val before = if (mine == null) older.firstOrNull { old -> old.turn.id == id } else null
                    if (mine == null && before == null && now?.turn?.id == id && id.isNotEmpty()) return
                    if (id.isNotEmpty()) (mine ?: before)?.let {
                        ended[id] = it.turn to text
                        if (ended.size > KEPT) ended.keys.first().let { old -> ended.remove(old); gone.add(old) }
                    }
                    // Nobody knows which sentence words without an ID are from, or whether they come twice. They cancel what waits, even a "thanks", and agree to nothing.
                    if (id.isEmpty()) mine?.turn?.overtake()
                    reading?.let(::expire)
                    said.close(Said.Who.YOU, id, text)
                    if (mine != null) heard(mine, text) else late(before, id, text)
                    // Until here, late words of the question could still turn it around.
                    // A question that is still open stays guarded, because what the voice model says next can turn it around too.
                    settle()
                    if (mine != null && text.isNotEmpty()) passed(mine.turn)
                    // The user can already be saying the next sentence, and that can be a "no". Halo let go of it with this one, so that has to hold again.
                    talks(speaks)
                } else ends(it)
            }
            "output_transcript.added" -> event.words.let { voice(it); says(it); heardModel("text", it) }
            "delegation.created" -> event.optJSONObject("item")?.let { item ->
                val id = item.optString("id")
                if (id.isEmpty() || item.optString("target", "client") != "client") return
                val turn = item.optString("user_bidi_turn_id")
                // At once, so no line of Halo's can end up with the wrong one.
                append(id, SILENT, if (turn in dropped || silent(turn)) NOTHING else HAS)
                if (turn.isNotEmpty() && turn !in known) ahead.add(turn)
                val mine = (older + listOfNotNull(now)).firstOrNull { turn.isNotEmpty() && it.turn.id == turn } ?: return
                val words = mine.words
                // It can arrive before the sentence is over, and the end can still take everything back.
                if (words == null) mine.turn.handed = true else if (words.isEmpty()) missing(mine) else handed(turn)
            }
        }
    }

    private fun heard(mine: Sentence, text: String) {
        mine.words = text
        // "Call Dana", "no, wait", and only then the words of the first one.
        if (text.isNotEmpty() && (closes(text) || Consent.drops(text))) for (each in older) each.back = true
        // An announced call or text hears it also when the user began before that, such as "actually, call Robert".
        // Words that could be from another sentence answer no card, and cancel what waits, even a "thanks".
        val mixed = mine.turn.overtaken
        val stop = closes(text)
        if (mixed && (pending() || !stop && (open() != null || card(mine.turn) != null))) {
            mine.used = true
            if (!pending()) unsettle() else {
                val own = stop && !Consent.closes(text)
                work(Request(mine.turn, null, if (own) text else "", late = true))
                if (own && Consent.corrects(text)) return
            }
            return mine.turn.leave()
        }
        if (!mixed && outdated(mine.turn, text)) {
            mine.used = true
            return mine.turn.leave()
        }
        val answer = !mixed && (mine.turn.answers(open()) || denies(mine.turn, text)) || pending()
        if (answer || text.isNotEmpty() && closes(text)) {
            mine.used = true
            // The rest of the question that they just answered, or stopped just before it opened.
            val rest = reading?.takeIf { it.soon != null }
            work(Request(mine.turn, null, text))
            if (text.isEmpty()) mine.turn.leave()
            rest?.let { finish(it, false) }
            return
        }
        if (goOn(text)) return on(mine)
        // Too early for a yes, or one that needs a tap by now. It is no request either. As one it would take away the card that the user can still tap.
        if (card(mine.turn)?.invoke(text) == true) {
            mine.used = true
            mine.turn.leave()
            return if (reading == null && !(open() != null && last != null)) remind() else unsettle()
        }
        // Words that began before the end of the question can not answer it. They can change it, such as "no, make it ten minutes".
        // The same goes for something that nobody understood.
        unsettle()
        if (text.isNotEmpty()) {
            val request = Request(mine.turn, null, text)
            if (!simple(text)) return sort(request)
            mine.used = true
            return work(request)
        }
        mine.turn.leave()
        if (mine.turn.handed || waitingForApp()) missing(mine)
    }

    private val JSONObject.words get() = optJSONObject("item")?.optString("text").orEmpty()

    /** The voice model usually says the rest of what it was reading by itself now, so nothing else may be sent before that. */
    private fun on(mine: Sentence) {
        mine.used = true
        expect()
        mine.turn.leave()
    }

    /** A sentence without a new word for this long is given up. */
    private fun wait(mine: Sentence) {
        val length = mine.heard.length
        // An older one has its own time.
        fun still() = now === mine && mine.words == null && mine.heard.length == length
        // Twice the time of the voice model, because people think while they talk.
        later(STILL_MS) { if (still()) later(STILL_MS) { if (still()) lose(mine) } }
    }

    /** No sentence followed these first words. They could have been the beginning of a "no", so what waits is cancelled before they let go of it. */
    private fun lose(mine: Word) {
        if (word !== mine) return
        word = null
        if (goOn(mine.heard.toString())) expect()
        else if (!mine.left && pending()) work(Request(mine.turn, null, "", late = true))
        mine.turn.leave()
        if (!speaks) talks(false)
    }

    /** Its end got lost, so nobody understood it. */
    private fun lose(mine: Sentence) {
        val words = mine.heard.toString()
        mine.words = ""
        if (mine.turn.id.isNotEmpty()) gone.add(mine.turn.id)
        said.close(Said.Who.YOU, mine.turn.id, words)
        if (mine.muted) return abandon(mine)
        reading?.let(::expire)
        if (goOn(words)) on(mine) else {
            val asked = open() != null || pending()
            work(Request(mine.turn, null, ""))
            mine.turn.leave()
            if (asked) mine.used = true else if (mine.turn.handed) missing(mine)
        }
        settle()
        talks(false)
    }

    /**
     * The words of this sentence never came, while the user already said something else or after a mute. They could have been a "no", so what
     * waits is cancelled, and only then does this one let go of it.
     */
    private fun abandon(mine: Sentence) {
        val cancels = !mine.left
        mine.left = true
        if (now !== mine && mine.turn.id.isNotEmpty()) { gone.add(mine.turn.id); dropped.add(mine.turn.id) }
        // Otherwise nobody would learn what is said after it.
        said.close(Said.Who.YOU, mine.turn.id, mine.heard.toString())
        if (cancels && pending()) work(Request(mine.turn, null, "", late = true))
        // The voice model was told that Halo has it.
        else if (now !== mine && !mine.muted && !mine.back && mine.turn.handed) missing(mine)
        mine.turn.leave()
        // What the user is saying now keeps its own hold.
        if (!speaks) talks(false)
    }

    /** These words come after the user already began to say something else. They can stop something or be a request, but never agree to anything. [mine] is null when nobody waited for them, and [again] is there when they replace other words. */
    private fun late(mine: Sentence?, id: String, text: String, again: Turn? = null) {
        mine?.let(older::remove)
        val turn = mine?.turn ?: again ?: stamp(id).also { it.unseen() }
        val stop = closes(text)
        // A no is safe also when it comes late, as long as it is clear what it is for. A yes never is.
        if (!pending() && outdated(turn, text)) {
            if (id.isNotEmpty()) dropped.add(id)
            return turn.leave()
        }
        if (!pending() && denies(turn, text)) {
            turn.overtake()
            return work(Request(turn, null, text, late = true))
        }
        // After a goodbye an announced text would still go out, while the user is already saying something else.
        val bye = pending() && Consent.closes(text)
        // They only asked how far Halo is, so what waits still goes out. A later yes could be about that question.
        val asks = !stop && observes(text) && !((id.isEmpty() || again != null) && pending())
        if (asks) unsettle()
        else if (stop || open() != null || pending()) {
            turn.after = unfinished?.turn ?: word?.turn
            // "Don't add milk, add oat milk" stops at once, and the rest is a request.
            val more = Consent.corrects(text)
            if (stop && !bye && more && mine?.back != true) {
                turn.overtake()
                return work(Request(turn, null, text, late = true))
            }
            work(Request(turn, null, if (stop && !bye && !more) text else "", late = true))
        }
        // A late "yes" was about something that nobody knows any more.
        if (mine != null && (asks || !stop && open() == null && !pending() && text.isNotEmpty() && !Consent.goOn(text) && !mine.back && turn.after == null)) {
            turn.overtake()
            return sort(Request(turn, null, text))
        }
        if (id.isNotEmpty() && (!stop || bye || Consent.corrects(text))) dropped.add(id)
        if (mine != null && text.isEmpty() && !mine.back && turn.handed && turn.after == null) missing(mine)
        turn.leave()
    }

    /** The voice model waits for something, and nobody knows what the user said. */
    private fun missing(mine: Sentence) {
        if (mine.used) return
        mine.used = true
        // An open question and an announced call have their own answer to that.
        if (open() == null && !pending()) again()
    }

    /** The microphone closed, so the end of what the user is saying may never come. If it still does, it comes soon. */
    fun rest() {
        unfinished?.let { mine -> mine.muted = true; later(BEGIN_MS) { if (now === mine && mine.words == null) abandon(mine) } }
        word?.let { mine -> mine.muted = true; later(BEGIN_MS) { lose(mine) } }
    }

    /** The user agreed by touch. What they said before a mute is older than that, so when its end never comes, it takes nothing back. */
    fun tapped() {
        unfinished?.takeIf { it.muted }?.let { it.left = true; it.turn.leave() }
        word?.takeIf { it.muted }?.let { it.left = true; it.turn.leave() }
    }

    /** A sentence is over, so nothing turns the last question around any more. News still can, until what it says is out. */
    private fun settle() { if (open() == null && (last?.question != false || !pending())) last = null }

    /** A later yes could be about something else than the open question, so that needs a tap now. */
    private fun unsettle() {
        if (open() != null) last?.let { last = null; it.told(false) }
        // Also when it was about to open. Otherwise it would open after a "no", and the next yes would count for it.
        reading?.takeIf { it.soon != null }?.let { finish(it, false) }
    }

    private fun append(id: String?, channel: String, text: String) {
        for (part in chunks(text)) send(JSONObject().put("type", if (id == null) "session.context.append" else "delegation.context.append").apply {
            if (id != null) put("delegation_item_id", id)
            put("channel", channel)
            put("content", content(part))
        })
    }

    /** Something the model should know but not say. */
    fun note(text: String) = append(null, SILENT, text)
}
