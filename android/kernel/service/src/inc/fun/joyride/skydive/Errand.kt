package inc.`fun`.joyride.skydive

/** What the user wants done, until all of it is done. It says which words belong together. It never decides about a call, a text or a note. */
internal class Errand {
    companion object {
        // Everything that is kept goes out with each picture.
        private const val KEPT = 6_000
        // What such a command takes, and how it ends.
        private val COMMAND = setOf("go_home", "go_back", "open_app", "reply", "done")
        private val CONTACT = setOf("call", "sms", "whatsapp")
        // What a user can want in the middle of something else.
        private val ASIDE = setOf("remember", "forget", "offer_to_remember", "save_workflow", "delete_workflow", "change_setting")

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
    /** Only what the user said themselves for this, without anything from a page or a model. */
    val own: List<String> get() = spoken
    private val spoken = mutableListOf<String>()
    fun said(text: String) { if (text.isNotBlank()) spoken.add(text) }
    // Whether the newest words came to something that was not finished.
    private var joined = false
    /** What the model took from one app for another. It is from the screen, so it is never logged. */
    val kept: List<String> get() = notes
    private val notes = mutableListOf<String>()

    // Whether nothing was done since then but a command such as "go home".
    private var aside = false
    /** With [more], these words go on with the last errand. [command]: they are only something like "go home", which is done at once. */
    fun begin(words: String, more: Boolean, command: Boolean = false) {
        aside = more && command
        this.words = words
        joined = more
        open = true
        waiting = false
        if (!more) { notes.clear(); spoken.clear() }
    }

    /** The user said no to it, or it is under way. */
    fun close() { open = false }
    /** What was under way got cancelled, because the user wants it in another way. */
    fun reopen() { open = words.isNotEmpty() }
    /** The user stopped it, or said no to it. Nothing of it may come back. */
    fun end() {
        begin("", more = false)
        open = false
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
        if (call.name !in COMMAND) aside = false
        when {
            // A question in the middle of it went to the side that answers those. The rest is still left.
            call.name == "discuss" && outcome == "finished" -> open = joined
            outcome == "finished" -> {
                waiting = call.name == "reply" && call.waits
                // "Go home" in the middle of copying is done, and the copying is not.
                open = waiting || aside && call.name != "close"
                if (waiting) asked(call.text("text"))
            }
            // It was all that the user wanted, or it came in between. Then the rest is still left.
            call.name in ASIDE -> if (first && !joined && !over && (outcome == "said" || outcome == "stopped")) open = false
            // An unclear name, a missing message and a question that the user has not answered are not the end.
            call.name in CONTACT && outcome == "stopped" -> { open = !announced; if (open) asked(told) }
            outcome == "stopped" -> open = true
            !over -> open = true
        }
    }

    /**
     * How far this is, for the voice and for the side that answers questions, which can be other providers. It has only what the user said
     * themselves, and nothing from the screen, a model or a workflow. Empty when nothing of it is left. ponytail: no steps yet.
     */
    fun progress(): String = if (!open || spoken.isEmpty()) "" else (spoken.take(1) + spoken.drop(1).takeLast(4)).joinToString(", then ", "The user asked: ") { "\"${line(it).take(300)}\"" } +
        if (waiting) ". It waits for the user's answer." else ". It is not finished."

    /** False when there is no more room. */
    fun keep(text: String): Boolean {
        if (text !in notes && notes.sumOf(String::length) + text.length > KEPT) return false
        if (text !in notes) notes.add(text)
        return true
    }
    /** Removes what was used. "all" is everything. */
    fun drop(text: String) = if (text.lowercase() == "all") notes.isNotEmpty().also { notes.clear() } else notes.remove(text)
}
