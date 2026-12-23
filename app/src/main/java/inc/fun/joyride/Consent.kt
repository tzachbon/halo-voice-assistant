package inc.`fun`.joyride

/**
 * Whether the user asked to contact someone. A server's model also reads the screen, so what it wants is not proof.
 * Only a direct request counts, such as "call Dana", or the answer to Halo's own question. Halo asks about anything else.
 */
internal class Consent {
    /** [choices] are the people Halo named, and none when it needs a number. [message] means only the text is missing. */
    private class Question(val verb: String, val who: String, val choices: List<String>, val message: Boolean)

    private var request = ""
    private var question: Question? = null
    // Halo asked it in this turn. It counts for the next thing the user says, and for nothing after that.
    private var next: Question? = null

    /** Halo asked something in this turn. */
    val waiting get() = next != null

    fun heard(text: String) {
        request = text
        question = next
        next = null
    }

    fun asking(verb: String, who: String, choices: List<String> = listOf(who), message: Boolean = false) {
        next = Question(verb, who, choices, message)
    }

    /** The person to contact, or null when Halo has to ask first. A request or an answer counts once. */
    fun allows(verb: String, who: String): String? {
        val person = question?.takeIf { it.verb == verb }?.let { answer(it, who) } ?: who.takeIf { asks(verb, who, request) } ?: return null
        question = null
        request = ""
        return person
    }

    private fun answer(asked: Question, who: String): String? {
        val said = Names.words(request)
        val same = Names.words(who) == Names.words(asked.who)
        if (asked.message) return who.takeIf { same && said.isNotEmpty() && said[0] !in no }
        if (said.any(no::contains)) return null
        val rest = said.filter { it !in yes && it !in extra }
        if (asked.choices.isEmpty()) return who.takeIf { rest.isNotEmpty() && digits(who) == rest.joinToString("") }
        val person = (if (rest.isEmpty()) asked.choices.takeIf { said.any(yes::contains) }.orEmpty()
            else asked.choices.filter { choice -> Names.words(choice).let { parts -> rest.all { it in parts || it.removePrefix("ל") in parts } } }).singleOrNull()
        // The model can repeat the name the user said first, or part of the chosen one.
        val meant = asked.choices.filter { Names.words(it).containsAll(Names.words(who)) }
        return person?.takeIf { same || meant == listOf(it) }
    }

    companion object {
        private const val POLITE = "(?:(?:hey|hi|ok|okay|halo|please|just|can you|could you|will you|would you|" +
            "היי|הלו|בבקשה|אתה יכול|את יכולה|תוכל|תוכלי) )*"
        private const val CALL = "(?:call|phone|ring|dial) (?:my )?"
        private const val CALL_HE = "(?:תתקשר|תתקשרי|התקשר|התקשרי|להתקשר|תחייג|תחייגי|חייג|חייגי|לחייג|תצלצל|תצלצלי|לצלצל) (?:ל ?|אל )?"
        private const val KIND = "(?:text message|whatsapp message|sms message|text|message|whatsapp|sms)"
        private const val SEND_HE = "(?:תשלח|תשלחי|שלח|שלחי|לשלוח) "
        private const val KIND_HE = "(?:הודעת וואטסאפ|הודעת ווטסאפ|הודעת טקסט|הודעה|סמס|וואטסאפ|ווטסאפ)"
        private const val END = "(?: (?:please|now|right now|for me|back|בבקשה|עכשיו))*$"

        private fun digits(who: String) = PhoneActions.dialable(who)?.filter(Char::isDigit)

        /** Whether [speech] is a direct request to call or write to [who]. The name has to be the one that was heard. */
        fun asks(verb: String, who: String, speech: String): Boolean {
            val name = Names.words(who).joinToString(" ")
            if (name.isEmpty()) return false
            val person = digits(who)?.let { it.toList().joinToString(" ?") + "(?! ?[0-9])" } ?: Regex.escape(name)
            val request = if (verb == "call") "(?:$CALL|$CALL_HE)$person$END"
                // Not "text Dana's boss" or "the text Dana sent".
                else "(?:$KIND (?:my )?$person|send (?:a |an )?(?:quick )?$KIND to (?:my )?$person|send (?:my )?$person (?:a |an )?(?:quick )?$KIND|" +
                    "$SEND_HE$KIND_HE (?:ל ?|אל )$person|$SEND_HE(?:ל ?|אל )$person $KIND_HE)(?! (?:sent|wrote)(?: |$))(?: |$)"
            return Regex("^$POLITE$request").containsMatchIn(Names.words(speech).joinToString(" "))
        }

        // ponytail: only the languages Halo asks in. In another language, saying the name works too.
        private val yes = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay", "correct", "exactly",
            "כן", "בטח", "נכון", "אוקיי", "אוקי", "בסדר", "סבבה", "יאללה", "בדיוק")
        private val no = setOf("no", "nope", "not", "don", "dont", "never", "nevermind", "stop", "cancel", "wait",
            "לא", "אל", "עזוב", "עזבי", "עצור", "עצרי", "רגע", "בטל", "תבטל", "תבטלי")
        // Words that add nothing to a yes or a name.
        private val extra = setOf("please", "thanks", "do", "it", "go", "ahead", "call", "text", "message", "to", "that", "one", "the", "i", "meant",
            "בבקשה", "תודה", "תתקשר", "תתקשרי", "תשלח", "תשלחי", "התכוונתי")
    }
}
