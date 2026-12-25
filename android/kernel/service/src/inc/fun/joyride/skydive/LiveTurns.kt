package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Instant
import inc.`fun`.joyride.Names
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
    /** Runs when a line from [read] is over. */
    private val idle: () -> Unit) {
    companion object {
        private const val LONGEST = 500
        // The service reads anything without a channel aloud, so what must stay silent needs this one.
        private const val SILENT = "commentary"
        private const val SPOKEN = "speakable"
        // The end of a sentence can still be playing this long after its last words arrived as text.
        private const val TAIL_MS = 1_000L
        // A line that it has not begun by then does not come any more.
        private const val BEGIN_MS = 3_000L
        // A sentence whose end never arrives.
        private const val END_MS = 5_000L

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
    // What it says now, and the last line it was given to read.
    private var voiced = ""
    private var own = ""
    // Whether [waiting] is a request that waits for the end of its sentence. It usually arrives a second before that, and the user can go on with "and tell me the time".
    private var early = false
    private var talking = false
    // Whether the user has said anything yet. What the voice model asks before that is its greeting.
    private var greeted = false
    // Whether work for this turn began already.
    private var started = false
    private var turn = ""
    // Whether that work began in the middle of a long sentence, so the rest of it is still missing.
    private var half = false
    // What of this sentence began already.
    private var partly = ""
    // Turns that Halo dealt with as a whole sentence. The voice model can hand them over again, also much later.
    private val dealt = mutableSetOf<String>()
    // A turn whose request began before its sentence ended, and that request.
    private var released: Pair<String, Instant?>? = null

    private var said = ""
    // The turn that [said] is from.
    private var whose = ""
    private var waiting: Pair<String, String>? = null
    // The user's turn was already dealt with, so the voice model's own request for it is a repeat.
    private var handled = false
    // Whether the user began to talk after the question.
    private var begun = false
    private var current: String? = null

    /** A line of Halo's that the voice model reads now. */
    private class Reading(val line: String, val told: (Boolean) -> Unit) {
        var said = ""
        var cut = false
        // Changes when the user or the voice model begins or ends a sentence.
        var turn = 0
        val covered get() = covers(line, said)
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

    /** Reads one of Halo's own [line]s aloud. [told] learns whether the user really heard it. */
    fun read(line: String, told: ((Boolean) -> Unit)? = null) {
        if (quiet) { held.add { read(line, told) }; return }
        own = line
        last = null
        if (told != null) {
            val before = reading
            val mine = Reading(line, told).also { reading = it }
            before?.told?.invoke(false)
            later(8_000L + line.length * 100L) { finish(mine, false) }
        }
        // Without an order it takes the line for something the user said, and says nothing before the user has spoken.
        append(current, SPOKEN, "Read this to the user now, word for word, and add nothing: \"$line\"")
    }

    /** The line that is being read is not needed any more. The service cannot stop it, so it goes on unheard. */
    fun cut() { reading?.cut = true }

    private fun finish(mine: Reading, ok: Boolean) {
        if (reading !== mine) return
        reading = null
        if (!mine.cut) mine.told(ok)
        if (ok && !mine.cut && reading == null) last = mine
        held.toList().also { held.clear() }.forEach { it() }
        idle()
    }

    private fun heardModel(kind: String, text: String) {
        voiced = if (kind == "turn.created") "" else voiced + text
        // Halo knows about its own questions, and the greeting is none.
        if ('?' in text && greeted && !covers(own, voiced)) asked()
        val mine = reading ?: return last?.let {
            it.said += text
            if (!it.covered) { last = null; it.told(false) }
            // Only a question stays open after its sentence.
            else if (kind == "turn.done" && !it.line.endsWith("?")) last = null
        } ?: Unit
        if (kind == "text") {
            mine.said += text
            if (mine.cut || !mine.covered) return
            // The user can answer a question while its last word is still playing.
            if (!mine.line.endsWith("?")) later(TAIL_MS) { if (mine.covered) finish(mine, true) }
            else if (mine.said.trimEnd().endsWith("?")) finish(mine, true)
            return
        }
        mine.turn++
        if (kind == "turn.done") if (mine.covered) finish(mine, true) else expire(mine)
    }

    /** That was another sentence, or not what the line says. The line counts as unread unless someone goes on talking. */
    private fun expire(mine: Reading) {
        val turn = ++mine.turn
        later(BEGIN_MS) { if (mine.turn == turn) finish(mine, false) }
    }

    fun event(event: JSONObject) {
        when (event.optString("type")) {
            "turn.created" -> if (event.optJSONObject("turn")?.optString("role") == "user") {
                // The end of the last sentence never came.
                if (early) release()
                handled = false
                started = false
                half = false
                partly = ""
                greeted = true
                // Without an ID, it stands only for the last turn.
                dealt.remove("")
                if (released?.first == "") released = null
                talking = true
                turn = event.optJSONObject("turn")!!.optString("id")
                talks(true)
                // Work that waited for words from an earlier turn has nothing to do with this one.
                waiting?.let { drop(it.first) }
                waiting = null
                // Words from an earlier turn are not what the user says now.
                said = ""
                begun = asking()
                // It stops talking when the user does.
                reading?.let { if (it.cut) finish(it, false) else it.turn++ }
            } else heardModel("turn.created", "")
            "turn.done" -> event.optJSONObject("turn")?.let {
                if (it.optString("role") == "user") {
                    reading?.let(::expire)
                    val older = it.optString("id").ifEmpty { turn } != turn
                    if (!older) talking = false
                    heard(it.optString("transcript").trim(), older, it.optString("id").ifEmpty { turn })
                    // Until here, late words of the question could still turn it around.
                    // A question that is still open stays guarded, because what the voice model says next can turn it around too.
                    if (!asking()) last = null
                    talks(false)
                } else heardModel("turn.done", "")
            }
            "output_transcript.added" -> heardModel("text", event.optJSONObject("item")?.optString("text").orEmpty())
            "delegation.created" -> event.optJSONObject("item")?.let { item ->
                val parts = item.optJSONArray("content") ?: JSONArray()
                val text = (0 until parts.length()).joinToString(" ") { parts.optJSONObject(it)?.optString("text").orEmpty() }.trim()
                val id = item.optString("id")
                if (id.isEmpty() || item.optString("target", "client") != "client") return
                val from = item.optString("user_bidi_turn_id").ifEmpty { turn }
                // It can come 15 seconds after its sentence, when the user has already said something else.
                val late = from != turn
                when {
                    // The sentence can still go on, so only the same request again is a repeat.
                    handled || from in dealt || released != null && released == from to Instant.read(text) -> drop(id)
                    // It can arrive before the words it came from. Only those can answer the question.
                    asking() || pending() -> { hold(id, text); early = false }
                    talking && !started && !late -> {
                        hold(id, text)
                        // Another one in its place does not get more time.
                        if (!early) later(END_MS) { if (early && turn == from) { half = true; release() } }
                        early = true
                    }
                    else -> {
                        // This one says more about the same sentence.
                        if (early && !late) { waiting?.let { drop(it.first) }; waiting = null; early = false }
                        start(id, text, from)
                    }
                }
            }
        }
    }

    /** [older] is a sentence that ended only after the next one began. Halo never saw that happen, so it only has to be safe. */
    private fun heard(text: String, older: Boolean, from: String) {
        // The request that waits belongs to the new sentence. This one still arrives by itself.
        if (older && early && !closes(text)) return
        val alone = !older && !started && simple(text)
        if (early && !alone && !asking() && !pending() && !closes(text)) {
            if (text.isEmpty()) return release()
            // The voice model had heard only the beginning, so the whole sentence goes to work, and the rest it hands over is a repeat.
            dealt.add(turn)
            said = text
            whose = turn
            return release(waiting?.second?.let { if (simple(it)) "$text\n(The voice model understood: $it)" else it })
        }
        early = false
        // Something was said that nobody understood, so a later yes could be about that.
        if (text.isEmpty()) {
            waiting?.let { drop(it.first) }
            waiting = null
            if (pending() || asking() && begun) { handled = true; work("", "") } else unsettle()
            return
        }
        val open = asking()
        // An announced call or text hears it also when the user began before that, such as "actually, call Robert".
        val answer = open && begun || pending()
        val held = waiting.also { waiting = null }
        val rest = half && !older && !simple(text)
        if (answer || closes(text) || alone || rest) {
            // Only a repeat of this sentence is dropped, not an earlier request that comes late.
            if (!alone && !rest) handled = true
            dealt.add(from)
            said = ""
            current?.takeIf { it != held?.first }?.let(::drop)
            current = held?.first
            // What the voice model hands over can hold more than this sentence. An answer counts only in the user's own words.
            return work(if (answer || alone) text else if (rest) missing(text) else held?.second.orEmpty().ifEmpty { text }, text)
        }
        // Words that began before the end of the question can not answer it. They can change it, such as "no, make it ten minutes".
        said = if (open) "" else text
        whose = from
        if (held != null) start(held.first, held.second) else if (open) unsettle()
    }

    /** A later yes could be about something else than the open question, so that needs a tap now. */
    private fun unsettle() {
        if (asking()) last?.let { last = null; it.told(false) }
    }

    private fun hold(id: String, text: String) {
        waiting?.let { drop(it.first) }
        waiting = id to text
    }

    /** Starts the request that waited for the end of its sentence. */
    private fun release(text: String? = null) {
        early = false
        val (id, request) = waiting ?: return
        waiting = null
        released = turn to Instant.read(request)
        // Without the end of the sentence, more of it can still come.
        start(id, text ?: request, turn, whole = text != null)
    }

    /** [from] is the sentence that it came from, and only the words of that one are the user's own. */
    private fun start(id: String, text: String, from: String = turn, whole: Boolean = true) {
        if (from == turn) started = true
        if (whole && from.isNotEmpty()) dealt.add(from)
        val words = if (from == whose) said else ""
        if (from == whose) said = ""
        current?.let(::drop)
        current = id
        val request = text.ifEmpty { words }
        work(if (from == turn) missing(request) else request, words)
        if (half && from == turn) partly += "\n- $request"
    }

    /** A timer or a text of the first part must not run twice. */
    private fun missing(request: String) = if (partly.isEmpty()) request else
        "$request\n(Halo already began with the first part of this sentence:$partly\nDon't do that again, only what is still missing.)"

    private fun drop(id: String) = append(id, SILENT, "Halo already took care of this. Say nothing about it.")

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
        current?.let { append(it, SILENT, "This is finished. Say nothing more about it.") }
        current = null
    }
}
