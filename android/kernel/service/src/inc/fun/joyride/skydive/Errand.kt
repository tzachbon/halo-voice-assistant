package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Names
import inc.`fun`.joyride.QuickActions

/** What the user wants done, until all of it is done. It says which words belong together. It never decides about a call, a text or a note. */
internal class Errand {
    companion object {
        // Everything that is kept goes out with each picture.
        private const val KEPT = 6_000
        // How much of the request stays: its beginning, which is what the user wanted first, and the newest corrections.
        private const val GOAL = 2_000
        private const val NEWEST = 4_000
        private const val PARTS = 12
        private const val PART = 160
        private val LIST = setOf("plan", "mark")
        // What can show that a part of the task is done.
        private val PROOF = setOf("tap", "tap_critical", "swipe", "draw", "zoom", "type_text", "go_back", "go_home", "open_app", "read_screen")
        // These say themselves whether they worked, so no picture has to show it.
        private val SURE = QuickActions.NAMES + "calendar_read"
        // What a part calls the thing that such a tool does. Without one of these words, the model decides which part it was.
        private val CALLED = mapOf("set_timer" to listOf("timer", "timers", "טיימר"), "set_alarm" to listOf("alarm", "wake", "מעורר"),
            "flashlight" to listOf("flashlight", "torch", "פנס"), "volume" to listOf("volume", "ווליום"))
        // What can stand beside a name in a part that is only a text to that person.
        private val TEXTING = Obstacle.messaging + setOf("a", "the", "to", "הודעה")
        /** Whether the task can go on without a picture after [tools], because what they did needs no screen. */
        fun blind(tools: List<String>) = tools.any { it != "reply" } && tools.all { it in SURE || it in LIST || it == "done" || it == "reply" }
        // What such a command takes, and how it ends.
        private val COMMAND = setOf("go_home", "go_back", "open_app", "reply", "done")
        private val CONTACT = setOf("call", "sms", "whatsapp")
        private const val HANDED = " was handed to Android"
        private fun reaches(text: String) = Names.words(text).any { it in Obstacle.messaging || Critical.of(it) }
        /** Whether the user's words [text] ask for a call or a message. */
        fun contacts(text: String) = reaches(text) || Consent.calls(text)
        /** Whether both can be the same person. The model says "Dana Levi" for "Dana" sometimes. "Levi" alone can be anyone of that family. */
        private fun same(one: String, other: String): Boolean {
            val (a, b) = Names.words(one) to Names.words(other)
            return a.isNotEmpty() && b.isNotEmpty() && a[0] == b[0] && (a.containsAll(b) || b.containsAll(a))
        }
        // What follows these is what a message says, or where something is from, and not who gets it.
        private val ABOUT = setOf("that", "about", "because", "על")
        private val FROM = setOf("of", "from", "של")
        // What a user can want in the middle of something else.
        private val ASIDE = setOf("remember", "forget", "offer_to_remember", "save_workflow", "delete_workflow", "change_setting", "calendar_add")

        /** On one line, without letters that nobody sees, so a text from a page can never look like the next line of a request, such as "Then the user said: ...". */
        fun line(text: String) = text.replace(ToolCall.tags, "").replace(Regex("[\\s\\p{Z}\\p{Cc}]+"), " ").replace('"', '\'').trim()
    }

    /** The user's own request with everything they added to it. */
    var words = ""
        private set
    /** Whether something of it is left. Then what the user says next belongs to it. */
    var open = false
        private set
    /** Whether the model asked something that only the user can answer, so Halo does not go on by itself. */
    var waiting = false
        private set
    /** Whether it waits because the user said "wait", and not because of a question. */
    var paused = false
        private set
    /** Only what the user said themselves for this, without anything from a page or a model. */
    val own: List<String> get() = spoken
    private val spoken = mutableListOf<String>()
    fun said(text: String) {
        if (text.isBlank()) return
        if (Consent.resumes(text)) midway = false
        spoken.add(text)
        if (parts.isNotEmpty()) revised = true
        if (joined) corrected = true
        refused = null
        unclear = ""
    }
    // Whether the newest words came to something that was not finished.
    private var joined = false
    /** What the model took from one app for another. It is from the screen, so it is never logged. */
    val kept: List<String> get() = notes
    private val notes = mutableListOf<String>()

    // Whether nothing was done since then but a command such as "go home".
    private var aside = false
    /** Whether some of it was asked for, or agreed to, on a locked phone. Then all of it stays without the screen, until the user asks for something new. */
    var locked = false
        private set
    fun lock() { locked = true }

    /** With [more], these words go on with the last errand. [command]: they are only something like "go home", which is done at once. [locked]: they are from a locked phone. */
    fun begin(words: String, more: Boolean, command: Boolean = false, locked: Boolean = false) {
        aside = more && command
        if (!more) clear()
        if (locked) lock()
        this.words = if (words.length <= GOAL + NEWEST) words else words.take(GOAL) + "\n(Some of what was said in between is left out here.)\n" + words.takeLast(NEWEST).substringAfter('\n')
        // What was interrupted was not seen to work.
        if (acted) lost()
        held = 0
        revised = false
        acted = false; shows = false; pressed = false; read = false; missed = false; warned = false
        halted = false
        joined = more
        open = true
        underway = false
        waiting = false
        paused = false
    }

    private fun clear() {
        task++
        locked = false
        words = ""
        contact = ""
        whom = ""
        midway = false
        since = 0
        first = 0
        refused = null
        unclear = ""
        proven = false
        sure = 0
        saved = 0
        found = 0
        held = 0
        revised = false
        corrected = false
        for (each in listOf(notes, spoken, parts, ran, sent, got, unsent, paid)) each.clear()
    }

    /** The user said no to it, and then nothing of it stays. Or it is under way. */
    fun close(announced: Boolean = false) {
        if (!announced && (open || underway)) halted = true
        open = false
        waiting = false
        paused = false
        underway = announced
        if (!announced) clear()
    }
    /** Whether the user stopped the last one before it was finished. */
    var halted = false
        private set
    /** Changes with every new task, so what comes late about an older one changes nothing here. */
    var task = 0
        private set
    /** What was under way got cancelled, because the user wants it in another way or nobody knows what they said. */
    fun reopen() { if (underway) { open = true; underway = false } }
    /** The user said "wait". It goes on when they say "go on" or ask for something. [asked]: Halo had just asked them something, so they only think about that. */
    fun pause(asked: Boolean = false) {
        if (!open) return
        if (!asked && !waiting) { midway = true; since = spoken.size; first = since }
        waiting = true
        paused = true
    }
    // Whether the user held it in the middle of the work, and has not said "go on". What they ask for then can be something in between.
    private var midway = false
    // The same without anything that came in between.
    private var first = 0
    // How much the user had said for it until then.
    private var since = 0
    /** Whether the user held it in the middle of the work, and it is still there. */
    val interrupted get() = midway && (open || underway)
    /** What the user asked for in between, when that is a call or a message. */
    val between get() = if (interrupted) spoken.drop(since).lastOrNull(::contacts) else null
    /** The words of all that the user asked for in between, because a no can name any of it. */
    val about get() = if (interrupted) spoken.drop(since).flatMap(Names::words).toSet() else emptySet()
    /** Who the last call or message is for, as the model said it. */
    val recipient get() = Names.words(whom)
    /** Whether the call or message that Halo asks about now can be something in between, and not a part of what the user held. */
    val besides get() = between != null
    /**
     * The user said no to a call or message. True when it only came in between. Then the task is held as before, and that is not done or offered
     * again. [asked] has the user's own words for it while it is still being prepared, because until then nobody knows more.
     */
    fun decline(asked: String? = null, who: Set<String> = emptySet()): Boolean {
        if (if (asked == null) !besides else !interrupted) return false
        val said = asked ?: between.orEmpty()
        refused = Refused(if (contact.isEmpty() || unclear.isEmpty() && asked != null) Consent.calls(said) else contact.startsWith("call"), Names.words(said).toSet() + recipient + who)
        unclear = ""
        words += "\n(The user then said no to ${asked?.let { "\"${line(it)}\"" } ?: contact.removeSuffix(HANDED).ifEmpty { "that" }}. Never do or offer that again, unless they ask for it anew.)"
        open = true
        underway = false
        waiting = true
        paused = true
        since = spoken.size
        return true
    }
    private class Refused(val call: Boolean, val who: Set<String>)
    // The call or message in between that the user said no to last, until they ask for something.
    private var refused: Refused? = null
    /**
     * Whether [said] is that no once more, such as "don't send it" after "no". When what they held is a call or message too, only a name that is
     * not in there tells the two apart. Without one it can be about all of it, so it ends everything.
     */
    fun repeats(said: String): Boolean {
        val it = refused?.takeIf { interrupted && waiting } ?: return false
        if (!Consent.forbids(said, it.call, it.who)) return false
        val held = spoken.take(first)
        return held.none { Obstacle.reaches(it) } || Consent.names(said, it.who - held.flatMap(Names::words).toSet())
    }
    // Halo's question about the last call or message, such as "Which one?", until the user goes on.
    private var unclear = ""
    /** What the user asked for in between while Halo still needs something for it, such as which Dana. */
    val unsure get() = between?.takeIf { open && unclear.isNotEmpty() }
    /** The words of that question, because it names people. */
    val named get() = Names.words(unclear).toSet()
    /** Whether [said] names more than one of them, such as "don't call Dana Levi, Dana Cohen". Then the last one is who they want. */
    fun picks(said: String): Boolean {
        if (Names.words(said).any { it == "or" || it == "או" }) return false
        val all = Names.words(said).map { if (it in named) it else it.removePrefix("ל") }.filter { Consent.names(it, named) }
        return all.size > 1 && " ${all.joinToString(" ")} " !in " ${Names.words(unclear).joinToString(" ")} "
    }
    /** Whether it is closed only because its call or text was about to go out. Nobody knows yet whether it did. */
    var underway = false
        private set(value) { field = value; if (value) latest++ }
    // Changes with every call or text that is announced, so the result of an earlier one doesn't count for it.
    private var latest = 0

    /** The user held it, and the text that they asked for in between is on its way. */
    val inBetween get() = underway && midway
    /** Whether what the user says next belongs to this. A text can be on its way while other parts are left, or in the middle of a task that the user held. */
    val goes get() = open || inBetween || underway && left.isNotEmpty() && last(whom) == null

    private enum class State { LEFT, DONE, FAILED, DROPPED }
    private class Part(val text: String, var state: State = State.LEFT)
    // The model's own words, so they go to no one else, and never into the log.
    private val parts = mutableListOf<Part>()
    private val left get() = parts.filter { it.state == State.LEFT || it.state == State.FAILED }
    /** How many parts of the task are done, of how many. */
    val done get() = parts.count { it.state == State.DONE } to parts.count { it.state != State.DROPPED }
    // What came of the actions since the last picture.
    private var acted = false
    // Whether the next picture can show that one of them worked. A press that the user agreed to has counted already.
    private var shows = false
    private var pressed = false
    private var read = false
    private var missed = false
    // Whether the newest picture confirms the last actions, so one part can be done now.
    private var proven = false
    // How many actions said themselves that they worked. Each shows that one part is done.
    private var sure = 0
    // The same for a note, a setting and an event. Such a part can name someone whose text failed.
    private var saved = 0
    // The same for what was only read, such as the calendar.
    private var found = 0
    // That from before the last action on the screen. It counts again once a picture shows that this one worked.
    private var held = 0
    // Whether this is the first answer to new words of the user, so a part can be off the list now.
    private var revised = false
    // Whether the user added to this or corrected it.
    private var corrected = false
    // Whether the model already heard that it ends too early.
    private var warned = false
    // Calls, texts and presses that can't be taken back.
    private val ran = mutableListOf<String>()
    private var contact = ""
    private var whom = ""
    // What a tool did for a part that names it, such as "timer", until that part is marked.
    private val sent = mutableListOf<String>()
    // Who got a message that no part was marked for yet, and whose text Android did not send.
    private val got = mutableListOf<String>()
    private val unsent = mutableSetOf<String>()
    // Parts that are surely the text that went out, although the list has only the first name.
    private val paid = mutableSetOf<Part>()
    /** Whether [part] is about [who]. "לדנה" is "to דנה". */
    private fun names(part: Part, who: String) = Names.words(who).let { name -> name.isNotEmpty() && Names.words(part.text).let { all -> name.all { it in all || "ל$it" in all } } }
    /** Whether [part] is a message to [who]. "Open the page of Dana" is none, and "text Robert that Dana is late" is one to Robert. A part can also be only a name. */
    private fun takes(part: Part, who: String): Boolean {
        val name = Names.words(who)
        val all = Names.words(part.text)
        if (name.isEmpty() || !Obstacle.reaches(part.text, calls = false) && !all.all { it in TEXTING || it in name || it.removePrefix("ל") in name }) return false
        var from = false
        val to = all.takeWhile { it !in ABOUT }.filter { word ->
            if (word in FROM) from = true else if (word == "to" || word == "and" || word.startsWith("ל") && word.length > 2) from = false
            !from
        }
        return name.all { it in to || "ל$it" in to }
    }
    /**
     * Whether a text to [who] that failed can be the one of [part]. The list can say "text Dana" for "Dana Levi", unless another text on it has the
     * whole name. This only ever holds a part back. "Text Levi" can be someone else, so what went out counts only by the whole name, see [names].
     */
    private fun lacks(part: Part, who: String) = names(part, who) || reaches(part) && left.none { it !== part && Obstacle.reaches(it.text, calls = false) && names(it, who) } &&
        Names.words(who).any { word -> word !in TEXTING && Names.words(part.text).let { word in it || "ל$word" in it } }
    /** Whether [part] can be a text or a call. */
    private fun reaches(part: Part) = reaches(part.text)
    /**
     * A message to [who] went out. It counts for the part with that name, or for the one whose text failed before. While another message is left, or
     * when it came in [between], it counts for nothing else: "text Levi" can be someone else than Dana Levi, and the model then has to look once more.
     */
    private fun arrived(who: String, between: Boolean) {
        val name = Names.words(who)
        // "Text Dana" and "text Dana Levi" on one list are two people, so one is no second try for the other.
        val again = unsent.filter { old -> Names.words(old) == name || !between && same(old, who) && !(parts.any { takes(it, who) } && parts.any { takes(it, old) && !takes(it, who) }) }
        unsent.removeAll(again.toSet())
        val short = left.filter { part -> reaches(part) && Names.words(part.text).let { all -> all.all { it.removePrefix("ל").let { word -> it in TEXTING || word in name } } && all.any { it.removePrefix("ל") == name.firstOrNull() } } }
        when {
            parts.any { takes(it, who) } -> got.add(who)
            again.any { old -> parts.any { takes(it, old) } } -> got.add(again.first { old -> parts.any { takes(it, old) } })
            !between && short.size == 1 -> paid.add(short[0])
            between || left.any { reaches(it) || names(it, who) } -> got.add(who)
            else -> sure++
        }
    }
    /** The only part that is left, when it is surely a text to [who] and to nobody else. */
    private fun last(who: String) = left.singleOrNull()?.takeIf { part -> names(part, who) &&
        Names.words(part.text).all { it in TEXTING || it in Names.words(who) || it.removePrefix("ל") in Names.words(who) } }

    /** Adds parts to the list. It takes nothing off, so a correction can't lose the others. False when there is no more room. */
    fun plan(all: List<String>): Boolean {
        val new = all.map { line(it).take(PART) }.filter { text -> text.isNotEmpty() && parts.none { it.text.equals(text, true) && it.state != State.DROPPED } }.distinctBy { it.lowercase() }
        // What is over leaves room, but not without end.
        if (left.size + new.size > PARTS || parts.size + new.size > PARTS * 3) return false
        new.forEach { parts.add(Part(it)) }
        return true
    }

    /** Changes the part with this [number], as in [known]. Why it didn't, or null when it did. The reasons are logged, so none has words of a part. */
    fun mark(number: Int, state: String, blind: Boolean = false): String? {
        val part = parts.getOrNull(number - 1)?.takeIf { it.state != State.DROPPED } ?: return "there is no such part on the list"
        if (part.state == State.DONE) return if (state == "done") null else "that part is done already"
        when (state) {
            "done" -> {
                val mine = got.filter { takes(part, it) }.distinct()
                val thing = sent.firstOrNull { names(part, it) }
                // What went out for exactly this part says more than a failure that only sounds like it.
                val lacks = unsent.any { old -> mine.none { same(it, old) } && (names(part, old) || mine.isEmpty() && lacks(part, old)) }
                if (lacks && (saved == 0 || reaches(part))) return "that call or message did not go out, and what else worked does not count for it"
                if (lacks) saved-- else if (mine.isNotEmpty()) mine.forEach(got::remove) else if (thing != null) sent.remove(thing) else if (paid.remove(part)) {} else if (sure > 0) sure-- else if (saved > 0) saved-- else if (found > 0) found-- else if (!proven) return if (blind && got.isNotEmpty() && reaches(part)) "a message went out, but not to exactly the name in this part. Leave the part as it is, and tell the user who got the message" else if (blind) "nothing shows that this part is done, and each action that worked counts for one part only. Mark it as failed if it can't be done now, and go on with the rest" else "no new picture confirms it, and each one confirms only one part. If it is done already, don't do it again: look closely or use read_screen, and mark it after that" else proven = false
                part.state = State.DONE
            }
            "failed" -> part.state = State.FAILED
            "dropped" -> if (revised) part.state = State.DROPPED else return "that is only possible in the first answer after the user took it back"
            else -> return "state is done, failed or dropped"
        }
        return null
    }

    /**
     * Why the model may not end this yet, or null when it may. It hears that only once after the user's words, so the second time always counts.
     * A simple request has no list and no correction, so it ends at once. After an action that changed nothing, the model already heard so.
     */
    fun early(): String? = when {
        warned || aside -> null
        parts.any { it.state == State.LEFT } -> "parts of the list are still open. Do them, or mark each one, and then end"
        acted && (parts.isNotEmpty() || corrected) -> "you did not see yet what your last action did. Compare the next picture with the whole request and every correction. " +
            "Do only what is still missing, never again what is done, and then end"
        else -> null
    }.also { if (it != null) warned = true }

    /** A new picture arrived. [changed]: it shows that the last actions did something. */
    fun looked(changed: Boolean) {
        proven = if (missed) false else if (read) true else if (shows) changed else proven
        if (proven) found += held
        held = 0
        revised = false
        acted = false; shows = false; pressed = false; read = false; missed = false
    }

    /** Something that needs no picture worked, such as a saved note. It shows that one part is done. */
    fun proved() { saved++ }

    /** An action was interrupted, so nobody knows whether it worked. */
    fun lost() { proven = false }

    /**
     * Halo pressed a button that sends to [who], after the user's yes: [what] must never happen again by itself. It shows that one part is done, and
     * the picture after it shows nothing more. A text to the same person that failed before went out this way. When the page didn't say who it
     * is, that is sure only if no other message is left to send.
     */
    fun did(what: String, who: String = "") {
        ran.add(line(what))
        pressed = true
        if (who.isNotBlank()) return arrived(who, midway)
        sure++
        unsent.singleOrNull()?.let { one -> if (left.none { reaches(it) && !names(it, one) }) unsent.clear() }
    }

    /**
     * The text that was announced goes to Android now. The function that this returns learns whether it went out, and tells whether Halo has to go on
     * with other parts. A text of an older task changes nothing here.
     */
    fun sending(): (Boolean) -> Boolean {
        val mine = task
        val number = ++latest
        val who = whom
        val between = midway
        val what = contact.ifEmpty { "a message was handed to Android" }
        ran.add(what)
        return result@{ ok ->
            if (mine != task) return@result false
            // A second try that didn't go out changes nothing.
            if (!ok) { ran.remove(what); unsent.add(who) }
            // The user went on meanwhile, maybe with another text. The model learns it with the next picture, and marks the part.
            if (!underway || number != latest) { if (ok) arrived(who, between); return@result false }
            underway = false
            val last = last(who)
            if (ok && last != null) { last.state = State.DONE; unsent.removeAll { same(it, who) } } else if (ok) arrived(who, between)
            open = !ok || left.isNotEmpty() || midway
            if (!ok && midway) words += "\n(That message did not go out, and the user knows. Don't send it again, unless they ask for it.)"
            // The model looks once whether anything is left.
            if (ok) midway = false
            ok && open
        }
    }

    /** Whether [what] was done in this task, or is being done. */
    fun happened(what: String) = what in ran

    /** The user agreed to put [what] in the calendar. The function that this returns learns whether it is there. One of an older task changes nothing here. */
    fun adding(what: String): (Boolean) -> Unit {
        val mine = task
        ran.add(what)
        return { ok ->
            // The model marks the part, because only it knows which one this was.
            if (mine == task) { if (ok) saved++ else ran.remove(what) }
        }
    }

    /** The list for the model that does the work. It goes out with each picture, so it outlasts the conversation that is kept. */
    val known get() = (if (parts.isEmpty()) "" else {
        val next = parts.indexOfFirst { it.state == State.LEFT }
        "\nThe parts of this task:" + parts.withIndex().joinToString("") { (i, part) ->
            "\n${i + 1}. ${part.text} (${if (i == next) "now" else part.state.name.lowercase()})" }
    }) + if (ran.isEmpty()) "" else "\nThis already happened, so never do it again:" + ran.joinToString("") { "\n- $it" }

    /**
     * How far this is, for the voice and for the side that answers questions, which can be other providers. It has only what the user said
     * themselves, and numbers: nothing from the screen, a model or a workflow. Empty when nothing of it is left.
     */
    fun progress(): String {
        if (!open && !underway) return ""
        val asked = if (spoken.isEmpty()) "The user asked for something" else
            (spoken.take(1) + spoken.drop(1).takeLast(4)).joinToString(", then ", "The user asked: ") { "\"${line(it).take(300)}\"" }
        val (done, all) = done
        val failed = parts.count { it.state == State.FAILED }
        return asked + (if (all == 0) "" else ". $done of $all parts are done") + (if (failed == 0) "" else ". $failed could not be done") + when {
            !open -> ". Its call or message was announced, and it is not known yet whether it went out."
            paused -> ". The user told Halo to wait, so it goes on when they say so."
            waiting -> ". It waits for the user's answer."
            else -> ". It is not finished."
        }
    }

    /** For later rounds: the newest words can also be about something else, and only the model can tell. */
    val hint get() = if (joined) "\n(If the user's last words here want something else instead, leave the rest.)" else ""

    /** What Halo said to the user, so the answer can be understood later too. */
    private fun asked(question: String) { if (question.isNotBlank()) words += "\n(Then Halo said: \"${line(question)}\")" }

    /**
     * [call] ended with [outcome]. [first]: it was in the first answer to the user's words. [over]: something before it ended the turn already.
     * [announced]: a call or text is about to run. [told]: what Halo said about it.
     */
    fun after(call: ToolCall, outcome: String, first: Boolean, over: Boolean, announced: Boolean, told: String) {
        if (call.name in LIST) return
        if (call.name !in COMMAND) aside = false
        val counted = pressed && call.name in PROOF && outcome == "done"
        if (counted) pressed = false
        if (call.name in PROOF && !counted) { held += found; found = 0 }
        when {
            counted -> acted = true
            call.name in SURE -> if (listOf("failed", "stopped", "skipped").none(outcome::startsWith)) {
                val thing = CALLED[call.name]?.firstOrNull { word -> left.count { names(it, word) } > sent.count(word::equals) }
                if (thing != null) sent.add(thing) else if (call.name == "calendar_read") found++ else sure++
            }
            call.name !in PROOF -> {}
            outcome != "done" && call.name != "read_screen" || outcome.startsWith("failed") -> missed = true
            call.name == "read_screen" -> read = true
            else -> { acted = true; shows = true }
        }
        if (call.name in CONTACT) {
            whom = line(call.text("who"))
            contact = "${call.name} to $whom$HANDED"
            unclear = if (outcome == "stopped" && !announced) told else ""
        }
        when {
            // A question in the middle of it went to the side that answers those. The rest is still left.
            call.name == "discuss" && outcome == "finished" -> open = joined
            outcome == "finished" -> {
                waiting = call.name == "reply" && call.waits
                paused = false
                // "Go home" in the middle of copying is done, and the copying is not.
                open = waiting || aside && call.name != "close"
                if (waiting) asked(call.text("text"))
            }
            // It was all that the user wanted, or it came in between. Then the rest is still left, and so are the parts of a list.
            call.name in ASIDE -> if (first && !joined && !over && left.isEmpty() && (outcome == "said" || outcome == "stopped")) open = false
            // An unclear name, a missing message and a question that the user has not answered are not the end.
            call.name in CONTACT && outcome == "stopped" -> { open = !announced; underway = announced; if (open) asked(told) }
            outcome == "stopped" -> open = true
            !over -> open = true
        }
    }

    /** False when there is no more room. */
    fun keep(text: String): Boolean {
        if (text !in notes && notes.sumOf(String::length) + text.length > KEPT) return false
        if (text !in notes) notes.add(text)
        return true
    }
    /** Removes what was used. "all" is everything. */
    fun drop(text: String) = if (text.lowercase() == "all") notes.isNotEmpty().also { notes.clear() } else notes.remove(text)
}
