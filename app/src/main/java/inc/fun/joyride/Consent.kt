package inc.`fun`.joyride

/**
 * A server's model also reads the screen, so what it wants is not proof that the user asked for it. Halo reads every
 * call and message back and waits for a yes. Only a plain "call Dana" runs without that question.
 */
internal object Consent {
    private val call = Regex("^(?:(?:hey|hi|ok|okay|halo|please|can you|could you|היי|בבקשה|אתה יכול|את יכולה|תוכל|תוכלי) )*" +
        "(?:(?:call|phone|ring|dial) (?:my )?|(?:תתקשר|תתקשרי|התקשר|התקשרי|להתקשר|תחייג|תחייגי|חייג|חייגי|לחייג) (?:ל ?|אל ))" +
        "(.+?)(?: (?:please|now|right now|for me|בבקשה|עכשיו))*$")

    /** Whether [speech] is nothing but a request to call [who], in the words that were heard. */
    fun plainCall(who: String, speech: String): Boolean {
        val heard = call.find(Names.words(speech).joinToString(" "))?.groupValues?.get(1) ?: return false
        val number = PhoneActions.dialable(who)?.filter(Char::isDigit)
        return if (number != null) heard.replace(" ", "") == number else heard == Names.words(who).joinToString(" ")
    }

    // ponytail: the two languages Halo asks in. Add words here when Halo asks in more.
    private val yes = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay", "correct", "exactly", "right", "do", "go", "ahead", "course",
        "כן", "בטח", "נכון", "אוקיי", "אוקי", "בסדר", "סבבה", "יאללה", "בדיוק")
    private val no = setOf("no", "nope", "not", "dont", "don", "never", "nevermind", "forget", "stop", "cancel", "wait",
        "לא", "אל", "עזוב", "עזבי", "תעזוב", "תעזבי", "תשכח", "תשכחי", "עצור", "עצרי", "רגע", "בטל", "בטלי", "תבטל", "תבטלי")
    private val extra = setOf("please", "thanks", "it", "of", "for", "that", "thats", "mind", "t", "now", "her", "him", "them",
        "בבקשה", "תודה", "את", "זה", "עכשיו", "לה", "לו", "להם", "אליה", "אליו", "אליהם")
    private val calling = setOf("call", "תתקשר", "תתקשרי", "להתקשר")
    private val sending = setOf("send", "text", "message", "תשלח", "תשלחי", "שלח", "שלחי", "לשלוח")

    /** Whether [speech] is only a yes. With any other word it is a new request. */
    fun agrees(speech: String, toCall: Boolean): Boolean {
        val said = Names.words(speech)
        val sure = yes + if (toCall) calling else sending
        return said.any(sure::contains) && said.all { it in sure || it in extra }
    }

    /** Whether [speech] is only a no. */
    fun refuses(speech: String) = Names.words(speech).let { said ->
        said.any(no::contains) && said.all { it in no || it in extra || it in yes || it in calling || it in sending }
    }
}
