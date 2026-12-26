package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Instant
import inc.`fun`.joyride.Names
import inc.`fun`.joyride.PhoneActions
import org.json.JSONArray
import org.json.JSONObject

/**
 * Decides what a GPT-Live event means for Halo. The voice model hands over work in its own words, so those never count as
 * the user's. Only the transcript of the user's turn can answer a question from Halo.
 */
internal class LiveTurns(private val asking: () -> Boolean,
    /** Whether a call or text was announced and is about to run. */
    private val pending: () -> Boolean, private val closes: (String) -> Boolean,
    /** Work to do, with what the user really said, or an empty text when that is not known. Both are empty when an answer was not understood. */
    private val work: (request: String, said: String) -> Unit, private val send: (JSONObject) -> Unit,
    private val later: (Long, () -> Unit) -> Unit,
    /** Whether the user talks now. */
    private val talks: (Boolean) -> Unit,
    /** Whether some words are a yes to the card that is on the screen, or null without one. */
    private val card: () -> ((String) -> Boolean)?,
    /** Says once more that the card needs a tap. */
    private val remind: () -> Unit,
    private val waitingForApp: () -> Boolean = { false },
    private val announcementText: () -> Unit = {},
    /** Runs when a line from [read] is over. */
    private val idle: () -> Unit) {
    companion object {
        private const val LONGEST = 500
        // The service reads anything without a channel aloud, so what must stay silent needs this one.
        private const val SILENT = "commentary"
        private const val SPOKEN = "speakable"
        // The end of a sentence can still be playing this long after its last words arrived as text. In recorded calls it was mostly half a second,
        // and up to one. The service told 0.6 to 2.4 seconds late that the user talks, so a yes after the message is rarely too early. One that began
        // up to about two seconds before its end can count. The microphone would know better, but it also hears Halo's own voice.
        const val TAIL_MS = 1_000L
        // A line that it has not begun by then does not come any more.
        private const val BEGIN_MS = 3_000L
        // A sentence whose end never arrives.
        private const val END_MS = 5_000L
        // Words that never arrive hold nothing up for longer, and what waits for them is cancelled.
        private const val LOST_MS = 10_000L
        // Sentences whose request never came.
        private const val KEPT = 20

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
    /** The user's newest sentence is over, and its words are known. */
    var passed: () -> Unit = {}
    /** Whether some words of the user only ask how far Halo is with something. */
    var observes: (String) -> Boolean = { false }
    /** How far that is. */
    var update: () -> String = { "" }
    /** The user's words that the next work comes from, when they went on after them. These belong to the task, and agree to nothing. */
    var recalls: (String) -> Unit = {}
    /** The user began the turn with this ID. */
    var begins: (String) -> Unit = {}
    /** What is dealt with next comes from these turns. A handover that names none has an empty ID here. */
    var about: (List<String>) -> Unit = {}
    // Turns that only asked this. The voice model can answer it from the last update, or hand it over, also much later.
    private val looks = mutableSetOf<String>()
    // Whether [waiting] is a request that waits for the end of its sentence. It usually arrives a second before that, and the user can go on with "and tell me the time".
    private var early = false
    private var talking = false
    // Whether the user has said anything yet. What the voice model asks before that is its greeting.
    private var greeted = false
    // Turns whose work began already.
    private val working = mutableSetOf<String>()
    private val started get() = turn in working
    private var turn = ""
    // Turns that are over, so nothing more of them can come.
    private val ended = mutableSetOf<String>()
    // Turns that Halo dealt with as a whole sentence. The voice model can hand them over again, also much later.
    private val dealt = mutableSetOf<String>()
    // Turns whose request began before their sentence ended, and the parts that began.
    private val released = mutableMapOf<String, List<String>>()
    // Sentences that a newer one followed before their words arrived.
    private class Unknown(val id: String)
    private val unknown = mutableListOf<Unknown>()
    /** Whether the words of an older sentence are still missing. They can be a "no", so nothing goes out before them. */
    val overdue get() = unknown.isNotEmpty()
    // Which request waits, because a turn can be without an ID.
    private var holds = 0

    // The user's words by turn, until a request takes them. Its request can come long after a sentence, and must not get those of another one.
    private val said = mutableMapOf<String, String>()
    // Whether the voice asked something since the newest sentence began. What the user said before that is no answer to it.
    private var questioned = false
    private var waiting: Pair<String, String>? = null
    // The turns that [waiting] named, and the one that the sentence which just ended named.
    private var waitsFrom = emptyList<String>()
    private var own = ""
    // Nobody knows which sentence words without an ID are from, or whether they come twice. They cancel what waits, even a "thanks", and agree to nothing.
    private var nameless = false
    // What came already, and its words. An event that comes twice says nothing new, and an old yes must not answer the next question.
    private val came = mutableMapOf<String, String>()
    // The user's turn was already dealt with, so the voice model's own request for it is a repeat.
    private var handled = false
    private var earlyDrawing: String? = null
    // Whether the user began to talk after the question.
    private var begun = false
    private var current: String? = null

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
        if (told != null) {
            val before = reading
            val mine = Reading(line, message, told).also { reading = it }
            before?.told?.invoke(false)
            later(8_000L + line.length * 100L) { finish(mine, mine.open) }
        }
        // Without an order it takes the line for something the user said, and says nothing before the user has spoken.
        append(current, SPOKEN, "Read this to the user now, word for word, and add nothing: \"$line\"")
    }

    /** The line that is being read is not needed any more. The service cannot stop it, so it goes on unheard. */
    fun cut() { reading?.cut = true }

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

    private fun heardModel(kind: String, text: String) {
        // Nobody hears the rest of a question that was already answered by touch.
        if ('?' in text && greeted && !quiet) { questioned = true; said.keys.retainAll { it == turn }; asked() }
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

    /** A sentence ended again with other words, such as "no, wait" after "thanks". Nobody knows which are right, so neither agrees to anything. */
    private fun corrected(id: String, text: String) {
        val started = id in working || id in dealt
        said.remove(id)
        // A handover of it that is still to come starts nothing.
        dealt.add(id)
        about(listOf(id))
        when {
            pending() -> { work("", ""); if (talking) talks(true) }
            // This takes the place of what the old words began, so a call that is being prepared for them stops.
            started -> work(if (text.isEmpty()) "(Nobody knows any more what the user's last request was. Do nothing for it, and ask them to say it again.)"
                else "$text\n(These words correct the user's last request. Leave out what they no longer ask for, and don't repeat what is already done.)", "")
            Consent.objects(text) && closes(text) -> work(text, "")
            else -> return
        }
        // A sentence that began under the old question answers no question that comes of the new words.
        begun = false
    }

    fun event(event: JSONObject) {
        val what = event.optString("type")
        // Android reads a null as the word "null". It would be the ID of every sentence, and all but the first would count as repeats.
        for (part in listOf("turn", "item")) event.optJSONObject(part)?.run { for (key in listOf("id", "text", "transcript", "target", "user_bidi_turn_id")) if (isNull(key)) remove(key) }
        event.optJSONObject("turn")?.takeIf { it.optString("role") == "user" }?.let {
            val id = it.optString("id")
            val text = it.optString("transcript").trim()
            if (id.isEmpty()) return@let
            val before = came.put("$what $id", text) ?: return@let
            // Only capitals and the end can differ, because "+44" is another number than "44".
            fun plain(words: String) = words.lowercase().trimEnd('.', '!')
            if (what == "turn.done" && plain(before) != plain(text)) corrected(id, text)
            return
        }
        when (what) {
            "turn.created" -> if (event.optJSONObject("turn")?.optString("role") == "user") {
                // The end of the last sentence never came.
                if (early) release()
                handled = false
                working.remove("")
                ended.remove("")
                looks.remove("")
                greeted = true
                // Without an ID, it stands only for the last turn.
                dealt.remove("")
                released.remove("")
                earlyDrawing = null
                if (talking) Unknown(turn).let { mine ->
                    unknown.add(mine)
                    later(LOST_MS) { if (unknown.remove(mine) && pending()) { work("", ""); if (talking) talks(true) } }
                }
                talking = true
                if (questioned) said.remove(turn)
                questioned = false
                // Without an ID, words from an earlier turn would be what the user says now.
                said.remove("")
                if (said.size > KEPT) said.remove(said.keys.first())
                turn = event.optJSONObject("turn")!!.optString("id")
                talks(true)
                begins(turn)
                // Work that waited for words from an earlier turn has nothing to do with this one.
                waiting?.let { drop(it.first) }
                waiting = null
                begun = asking()
                // It stops talking when the user does.
                reading?.let { if (it.cut) finish(it, false) else it.turn++ }
            } else heardModel("turn.created", "")
            "turn.done" -> event.optJSONObject("turn")?.let {
                if (it.optString("role") == "user") {
                    reading?.let(::expire)
                    own = it.optString("id")
                    about(listOf(own))
                    val id = own.ifEmpty { turn }
                    val text = it.optString("transcript").trim()
                    ended.add(id)
                    nameless = own.isEmpty()
                    if (id != turn || !talking) unknown.remove(unknown.firstOrNull { old -> old.id == id })
                    // Before anything else, because these words answer nothing, stop nothing and begin nothing.
                    if (observes(text) && !(nameless && pending())) {
                        if (id == turn) talking = false
                        observed(id)
                        if (id == turn) talks(false)
                        return
                    }
                    looks.remove(id)
                    // A newer sentence has begun, and can be over too, so nobody knows what this one was about. It is never a yes, and it can be a no.
                    if ((id != turn || nameless) && (pending() || asking() || card() != null)) {
                        dealt.add(id)
                        if (id == turn) talking = false
                        // That cancels what waits, and the user can still be talking.
                        if (pending()) { work("", ""); if (talking) talks(true) } else unsettle()
                        if (id == turn) talks(false)
                        return
                    }
                    if (id == turn) talking = false
                    heard(text, id)
                    // Until here, late words of the question could still turn it around.
                    // A question that is still open stays guarded, because what the voice model says next can turn it around too.
                    if (!asking() && (last?.question != false || !pending())) last = null
                    if (id == turn && text.isNotEmpty()) passed()
                    // The user can still be saying the newer sentence, and that can be a "no".
                    if (id == turn) talks(false)
                } else heardModel("turn.done", "")
            }
            "output_transcript.added" -> heardModel("text", event.optJSONObject("item")?.optString("text").orEmpty())
            "delegation.created" -> event.optJSONObject("item")?.let { item ->
                val parts = item.optJSONArray("content") ?: JSONArray()
                val text = (0 until parts.length()).joinToString(" ") { parts.optJSONObject(it)?.optString("text").orEmpty() }.trim()
                val id = item.optString("id")
                if (id.isEmpty() || item.optString("target", "client") != "client") return
                // It can come 15 seconds after its sentence, when the user has already said something else.
                val named = item.optString("user_bidi_turn_id")
                about(listOf(named))
                val from = named.ifEmpty { turn }
                when {
                    // The sentence can still go on, so only the same request again is a repeat.
                    from in looks && from !in dealt -> { dealt.add(from); if (card() != null || pending()) drop(id) else tell(id) }
                    handled || from in dealt || released[from]?.any { same(it, text) } == true -> drop(id)
                    // It can arrive before the words it came from. Only those can answer the question.
                    asking() || pending() || talking && (card() != null || waitingForApp()) -> { hold(id, text, named); early = false }
                    talking && !started && from == turn && (early || !PhoneActions.draws(text)) -> {
                        // The request can come in two parts. The whole sentence decides, or both parts when its end never comes.
                        val before = waiting?.second.takeIf { early }.orEmpty()
                        hold(id, if (within(before, text)) text else if (within(text, before)) before else "$before\n$text", named)
                        // Another one in its place does not get more time.
                        if (!early) (++holds).let { mine -> later(END_MS) { if (early && holds == mine) release() } }
                        early = true
                    }
                    else -> start(id, text, from)
                }
            }
        }
    }

    /** The user only asked how far Halo is. A card stays, and so does a call or text that was announced. */
    private fun observed(id: String) {
        looks.add(id)
        // It could be about an older question, so a later yes needs a tap.
        if (id != turn) return unsettle()
        early = false
        val held = waiting.also { waiting = null }
        if (held != null) dealt.add(id)
        if (card() != null) {
            held?.let { drop(it.first) }
            return if (reading == null && !(asking() && last != null)) remind() else unsettle()
        }
        // More words now would spoil what is being announced.
        if (held != null) if (pending()) drop(held.first) else tell(held.first)
    }

    private fun tell(id: String) {
        if (quiet) held.add { tell(id) } else append(id, SPOKEN, "Tell the user in one short sentence how far this is, and only what stands here: ${update()}")
    }

    /** The end of the turn [id]. Halo never saw one that ended only after the next one began, so that only has to be safe. */
    private fun heard(text: String, id: String) {
        val older = id != turn
        // The request that waits belongs to the new sentence. This one still arrives by itself.
        if (older && waiting != null && !closes(text)) { said[id] = text; return }
        // Halo opened Maps or began to draw already, before the end of this sentence.
        if ((PhoneActions.appRequest(text, null) != null || PhoneActions.draws(text)) && released[id]?.any { same(it, text) } == true && !asking() && !pending() && card() == null) {
            dealt.add(id)
            if (!older) { waiting?.let { drop(it.first) }; waiting = null; early = false }
            return
        }
        val alone = !older && !started && simple(text)
        // The model does it already, so a repeat must not do it once more.
        // For "open", what follows can also be more than a name, such as "the clock and tell me the time".
        val repeat = !older && started && (Instant.read(text)?.let { it.verb != "open" } == true || released[turn]?.any { same(it, text) } == true)
        // A part of it began in the middle of this sentence, and the rest is still missing. The voice model may never hand that over.
        val drawn = earlyDrawing?.takeIf { !older && turn !in released && within(it, text) && PhoneActions.drawingSubject(text) != it }
        if (drawn != null) released[turn] = listOf("draw $drawn")
        val rest = !older && !repeat && turn in released && turn !in dealt
        if (repeat) dealt.add(turn)
        if (early && !alone && !asking() && !pending() && card() == null && !closes(text)) {
            if (text.isEmpty()) return release()
            // The voice model had heard only the beginning, so the whole sentence goes to work, and the rest it hands over is a repeat.
            dealt.add(turn)
            said[turn] = if (nameless) "" else text
            return release(both(text, waiting?.second))
        }
        early = false
        // Something was said that nobody understood, so a later yes could be about that.
        if (text.isEmpty()) {
            // Even a late handoff can suggest a web search when the user meant the phone.
            if (!older && waitingForApp() && !pending() && !asking() && card() == null) {
                handled = true
                append(waiting?.first, SPOKEN, "Ask the user to repeat what they said. Do nothing else.")
            } else waiting?.let { drop(it.first) }
            waiting = null
            if (pending() || asking() && begun) { handled = true; work("", "") } else unsettle()
            return
        }
        val open = asking()
        // An announced call or text hears it also when the user began before that, such as "actually, call Robert".
        val answer = open && begun || pending()
        val held = waiting.also { waiting = null }
        if (answer || closes(text) || alone) {
            // A repeat of this sentence is dropped, also when it comes much later. An earlier request that comes late is not, but after an answer or a goodbye
            // it still is until the next sentence begins.
            dealt.add(id)
            // An older one says nothing about what the user says now, so a request in that still counts.
            if (!alone && !older) handled = true
            said.remove(id)
            // An early handoff can already be drawing this. A correction still replaces it.
            if (!answer && held == null && earlyDrawing != null && earlyDrawing == PhoneActions.drawingSubject(text)) return
            current?.let(::drop)
            current = held?.first
            // The rest of the question that they just answered.
            val answered = reading?.takeIf { it.open }
            // "Don't forget ..." has a no in it. The user went on since then, so it only counts as a no when it is nothing else.
            val no = Consent.refuses(text, true) || Consent.refuses(text, false) || Consent.closes(text)
            val past = !no && (nameless || older && Consent.objects(text))
            if (past) recalls(text)
            work(text, if (past) "" else text)
            answered?.let { finish(it, false) }
            return
        }
        // Too early for a yes, or one that needs a tap by now. It is no request either. As one it would take away the card that the user can still tap.
        if (card()?.invoke(text) == true) {
            handled = true
            dealt.add(id)
            held?.let { drop(it.first) }
            return if (reading == null && !(open && last != null)) remind() else unsettle()
        }
        if (rest) {
            dealt.add(id)
            said.remove(id)
            current?.takeIf { it != held?.first }?.let(::drop)
            current = held?.first
            if (held != null) about(waitsFrom + own)
            // They began before an open question, so they are no answer to it.
            if (open || nameless) recalls(text)
            return work(missing(both(text, held?.second), turn), if (open || nameless) "" else text)
        }
        // Words that began before the end of the question can not answer it. They can change it, such as "no, make it ten minutes".
        said[id] = if (open || nameless) "" else text
        if (held != null) { about(waitsFrom + own); start(held.first, held.second, waitsFrom.last().ifEmpty { turn }) } else unsettle()
    }

    /** A later yes could be about something else than the open question, so that needs a tap now. */
    private fun unsettle() {
        if (asking()) last?.let { last = null; it.told(false) }
        // Also when it was about to open. Otherwise it would open after a "no", and the next yes would count for it.
        reading?.takeIf { it.soon != null }?.let { finish(it, false) }
    }

    /** Whether [part] stands in [whole], word for word. */
    private fun within(part: String, whole: String) = " ${Names.words(part).joinToString(" ")} ".let { it.isBlank() || it in " ${Names.words(whole).joinToString(" ")} " }
    /** Whether both ask for the same, such as "open the clock" and "open the Clock app, please". */
    private fun same(a: String, b: String): Boolean {
        val one = Instant.read(a)
        val two = Instant.read(b)
        // "Notes For Me" can be another app than "Notes". Taking a repeat for something new only costs time.
        fun mine(wish: Instant) = " for me" in wish.names.last()
        return Names.words(a) == Names.words(b) || PhoneActions.appRequest(a, null) != null && PhoneActions.appRequest(b, null) != null || one != null && one.verb == two?.verb && (one.verb != "open" || Instant.same(one.app, two.app) && mine(one) == mine(two))
    }

    private fun hold(id: String, text: String, named: String) {
        waiting?.let { drop(it.first) }
        waitsFrom = if (early) waitsFrom + named else listOf(named)
        waiting = id to text
    }

    private fun both(own: String, model: String?) = if (model.isNullOrEmpty()) own else "$own\n(The voice model understood: $model)"
    /** A timer or a text of the first part must not run twice. */
    private fun missing(request: String, from: String) = released[from]?.let { parts ->
        "$request\n(Halo already began with the first part of this sentence:" + parts.filter { '\n' !in it }.distinct().joinToString("") { "\n- $it" } + "\nDon't do that again, only what is still missing.)" } ?: request

    /** Starts the request that waited for the end of its sentence. */
    private fun release(text: String? = null) {
        early = false
        // Another request asked something meanwhile. Without the user's words this would only take the card away, so it goes on waiting for them.
        if (text == null && (asking() || pending() || card() != null)) return
        val (id, request) = waiting ?: return
        waiting = null
        about(if (text == null) waitsFrom else waitsFrom + own)
        start(id, text ?: request)
        // As a whole too, because one part can have a line break in it.
        released[turn] = request.lines() + request
    }

    private fun start(id: String, text: String, from: String = turn) {
        // Older words can not be about a card that came after them.
        val words = if (from == turn || card() == null) said[from].orEmpty() else ""
        // The user's own words are not known yet, and this only asks how far Halo is. Whatever else they say still counts.
        if (words.isEmpty() && observes(text)) {
            looks.add(from)
            return tell(id)
        }
        working.add(from)
        current?.let(::drop)
        current = id
        if (talking) earlyDrawing = PhoneActions.drawingSubject(text)
        // The whole sentence goes to work here, so whatever else comes for it is a repeat. Without its words, a second half can still come.
        if (from.isNotEmpty() && from in ended && words.isNotEmpty()) dealt.add(from)
        val request = text.ifEmpty { words }
        // The user went on after an older sentence, such as with "no, wait". The model learns its words, but they agree to nothing.
        if (from == turn || words.isEmpty()) work(missing(request, from), words)
        else { recalls(words); work(missing("$request\n(In the user's own words: $words)", from), "") }
        // Without the user's words, the same part again is a repeat, and another part is not.
        if (from in released || from.isNotEmpty() && from !in dealt && (from != turn || !talking)) released[from] = released[from].orEmpty() + request.lines() + request
        said.remove(from)
    }

    private fun drop(id: String) = append(id, SILENT, "Halo has this already. Say nothing about it.")

    private fun append(id: String?, channel: String, text: String) {
        for (part in chunks(text)) send(JSONObject().put("type", if (id == null) "session.context.append" else "delegation.context.append").apply {
            if (id != null) put("delegation_item_id", id)
            put("channel", channel)
            put("content", content(part))
        })
    }

    /** An answer to what the user asked, in the model's own voice and words. */
    fun speak(text: String) { if (quiet) held.add { speak(text) } else { last = null; append(current, SPOKEN, text) } }

    /** Something the model should know but not say. */
    fun note(text: String) = append(null, SILENT, text)

    /** The work is over, also when there was nothing to say. */
    fun done() {
        current?.let { append(it, SILENT, "This request is over. Say nothing more about it now. It doesn't mean that everything worked.") }
        current = null
    }
}
