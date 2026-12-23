package inc.`fun`.joyride

/**
 * Whether the user asked to contact someone. A server's model also reads the screen, so what it wants is not proof.
 * Anything this doesn't allow is a question for the user.
 */
internal class Consent {
    private var request = ""
    // The name can come before the message, so an unfinished request counts for one more answer.
    private var earlier = ""
    private var finished = false
    // Halo's last question, and the action it was about.
    private var question = ""
    private var about = ""
    // Someone already allowed, when only the message was missing.
    private var open = ""

    /** The user said [text]. [line] is what Halo said last. */
    fun heard(text: String, line: String) {
        val no = refuses(text)
        question = if (no || !line.endsWith("?")) "" else line
        if (question.isEmpty()) open = ""
        earlier = if (no || finished) "" else request
        request = text
        finished = false
    }

    fun allows(verb: String, who: String) = asks(verb, who, request) || asks(verb, who, earlier) || "$verb $who" == open ||
        verb == about && within(who, question) && (agrees(request) || Names.words(who).any { part -> Names.words(request).any { Names.same(part, it) } })

    /** The action ran, or Halo said [line] instead, such as a question. */
    fun ran(verb: String, who: String, line: String) {
        about = verb
        finished = !line.endsWith("?")
        open = if (finished) "" else "$verb $who"
    }

    /** Halo asks whether to do it. */
    fun asked(verb: String) {
        about = verb
        open = ""
    }

    companion object {
        private val call = setOf("call", "phone", "ring", "dial", "give",
            "תתקשר", "תתקשרי", "התקשר", "התקשרי", "להתקשר", "תחייג", "תחייגי", "חייג", "חייגי", "לחייג", "תצלצל", "תצלצלי", "צלצל", "צלצלי", "לצלצל")
        private val write = setOf("text", "message", "sms", "whatsapp", "send", "tell", "write", "reply", "answer", "let",
            "תשלח", "תשלחי", "שלח", "שלחי", "לשלוח", "תכתוב", "תכתבי", "כתוב", "כתבי", "לכתוב", "תגיד", "תגידי", "להגיד", "תענה", "תעני", "לענות",
            "תסמס", "תסמסי", "סמס", "לסמס")
        // What can stand between "send" and a name.
        private val filler = setOf("a", "an", "the", "my", "to", "up", "text", "message", "sms", "whatsapp", "on", "please", "quick", "back",
            "הודעה", "הודעת", "סמס", "וואטסאפ", "ווטסאפ", "טקסט", "אל", "את", "בבקשה")
        // After these, "call" and "text" are things or refusals, as in "read the text to Dana" and "don't call Dana".
        private val before = setOf("a", "an", "the", "my", "his", "her", "their", "your", "this", "that", "last", "missed", "from",
            "t", "dont", "not", "never", "אל", "לא", "בלי")

        /** Whether [speech] tells Halo to call or write to [who], such as "send a message to Dana". */
        fun asks(verb: String, who: String, speech: String): Boolean {
            val said = Names.words(speech)
            val wanted = Names.words(who).dropWhile { it in filler }
            if (wanted.isEmpty()) return false
            val number = PhoneActions.dialable(who)?.filter(Char::isDigit)
            val verbs = if (verb == "call") call else write
            return said.indices.any { i ->
                if ((said[i] !in verbs && said[i].removePrefix("ו") !in verbs) || said.getOrNull(i - 1) in before) return@any false
                var at = i + 1
                while (at < said.size) {
                    if (number != null) {
                        if (said.drop(at).takeWhile { it.all(Char::isDigit) }.joinToString("") == number) return@any true
                    } else if (at + wanted.size <= said.size && wanted.indices.all { Names.same(wanted[it], said[at + it]) }) return@any true
                    if (said[at] !in filler) break
                    at++
                }
                false
            }
        }

        private fun within(who: String, line: String) = Names.words(who).let { parts -> parts.isNotEmpty() && Names.words(line).containsAll(parts) }

        // ponytail: only the languages Halo asks in. In another language, Halo asks again.
        private val yes = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay", "correct", "exactly",
            "כן", "בטח", "נכון", "אוקיי", "אוקי", "בסדר", "סבבה", "יאללה", "בדיוק")
        private val no = setOf("no", "nope", "not", "don", "dont", "never", "nevermind", "stop", "cancel", "wait",
            "לא", "אל", "עזוב", "עזבי", "עצור", "עצרי", "רגע", "בטל", "תבטל", "תבטלי")

        fun refuses(speech: String) = Names.words(speech).any(no::contains)
        /** Whether [speech] starts with a yes and has no refusal in it. */
        fun agrees(speech: String) = Names.words(speech).firstOrNull() in yes && !refuses(speech)
    }
}
