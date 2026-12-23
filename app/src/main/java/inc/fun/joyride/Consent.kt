package inc.`fun`.joyride

/**
 * A server's model also reads the screen, so what it wants is not proof that the user asked for it. Halo reads every
 * call and message back and waits for a yes. Only a plain "call Dana" runs without that question.
 */
internal object Consent {
    private val call = Regex("^(?:(?:hey|hi|ok|okay|halo|please|can you|could you|היי|בבקשה|אתה יכול|את יכולה|תוכל|תוכלי) )*" +
        "(?:(?:call|phone|ring|dial) (?:my )?|(?:תתקשר|תתקשרי|התקשר|התקשרי|להתקשר|תחייג|תחייגי|חייג|חייגי|לחייג) (?:ל ?|אל ))" +
        "(.+?)(?: (?:please|now|right now|for me|בבקשה|עכשיו))*$")

    /** "*123#" is not 123. */
    private fun dial(text: String) = text.filter { it.isDigit() || it in "+*#" }

    /** Whether [speech] is nothing but a request to call [who], in the words that were heard. */
    fun plainCall(who: String, speech: String): Boolean {
        val heard = call.find(Names.words(speech).joinToString(" "))?.groupValues?.get(1) ?: return false
        if (dial(who) != dial(speech)) return false
        val number = PhoneActions.dialable(who)?.filter(Char::isDigit)
        return if (number != null) heard.replace(" ", "") == number else heard == Names.words(who).joinToString(" ")
    }

    // ponytail: the two languages Halo asks in. Add phrases here when Halo asks in more.
    private const val YES = "yes|yeah|yep|yup|sure|ok|okay|of course|absolutely|definitely|go ahead(?: and)?|כן|בטח|ברור|אוקיי|אוקי|בסדר|סבבה|יאללה|קדימה|מאשר|מאשרת"
    // "Correct" and "right" are a yes only at the end, unlike in "correct it".
    private const val END = "(?:that ?s |thats )?(?:correct|right|exactly)|נכון|בדיוק"
    private const val DO = "do (?:it|that)|go for it"
    private const val SEND = "send(?: (?:it|that|her|him|them|the message|the text))?|(?:text|message) (?:her|him|them)|" +
        "(?:תשלח|תשלחי|שלח|שלחי|לשלוח)(?: (?:את זה|את ההודעה|לה|לו|להם))?"
    private const val CALL = "call(?: (?:her|him|them))?|(?:תתקשר|תתקשרי|התקשר|התקשרי|להתקשר)(?: (?:אליה|אליו|אליהם|לה|לו|להם))?"
    private const val POLITE = "please|thanks|thank you|now|right now|בבקשה|תודה רבה|תודה|עכשיו"
    // The name that was read back can be part of the yes, as in "yes, call Dana".
    private fun agreement(action: String) = Regex("^(?:(?:please|בבקשה) )?(?:(?:$YES) )*(?:$END|(?:$YES|$DO|$action)(?: (?:$POLITE))*)$")

    private val toCall = agreement("$CALL|call (.+?)|(?:תתקשר|תתקשרי|התקשר|התקשרי) (?:ל ?|אל )(.+?)")
    private val toSend = agreement("$SEND|send (?:it|that|the message) to (.+?)|(?:text|message) (.+?)|(?:תשלח|תשלחי|שלח|שלחי) (?:ל ?|אל )(.+?)")

    private const val PRESS = "(?:tap|press|submit|pay|buy|order|book|post|publish|delete|remove|confirm|approve|send|call)(?: (?:it|that|this|for it))?|approved|" +
        "looks good|sounds good|(?:תלחץ|תלחצי|לחץ|לחצי|ללחוץ|תשלם|תשלמי|לשלם|תקנה|תקני|לקנות|תזמין|תזמיני|להזמין|תמחק|תמחקי|למחוק|תפרסם|תפרסמי|לפרסם|" +
        "תגיש|תגישי|להגיש|תאשר|תאשרי|לאשר|תשלח|תשלחי|לשלוח)(?: (?:את זה|על זה))?"
    private val toPress = agreement(PRESS)

    private val toSave = agreement("(?:save|remember|keep|delete|remove)(?: (?:it|that|this))?|(?:תשמור|תשמרי|שמור|שמרי|לשמור|תזכור|תזכרי|לזכור|תמחק|תמחקי|למחוק)(?: את זה)?")

    /** Whether [speech] is only a yes to pressing the button that Halo asked about, or with [saves] to keeping or deleting something of its own. */
    fun approves(speech: String, saves: Boolean = false) = (if (saves) toSave else toPress).matches(Names.words(speech).joinToString(" "))

    /** What a yes can call the person that was read aloud: the whole name or its first word. Never what the server called them. */
    fun names(read: String) = listOfNotNull(read, Names.words(read).firstOrNull())

    /** Whether [speech] is only a yes to contacting one of [names]. With anything else in it, such as another name, it is a new request. */
    fun agrees(speech: String, call: Boolean, names: List<String>): Boolean {
        val found = (if (call) toCall else toSend).find(Names.words(speech).joinToString(" ")) ?: return false
        val said = found.groupValues.drop(1).firstOrNull(String::isNotEmpty) ?: return true
        return names.any { said == Names.words(it).joinToString(" ") && dial(it) == dial(speech) }
    }

    private val goodbye = Regex("^(?:(?:ok|okay|thanks|thank you|please|אוקיי|אוקי|תודה|טוב) )*(?:(?:close|stop|exit|goodbye|good bye|bye)(?: now)? halo|" +
        "close|goodbye|good bye|bye|bye bye|(?:תסגור|תסגרי|סגור|סגרי|תעצור|ביי|להתראות) (?:את )?(?:halo|הלו|היילו)|" +
        "תיסגר|תיסגרי|תסגור|תסגרי|סגור|ביי|ביי ביי|להתראות)(?: (?:please|thanks|thank you|בבקשה|תודה))*$")

    /** Whether [speech] only asks Halo to close. */
    fun closes(speech: String) = goodbye.matches(Names.words(speech).joinToString(" "))

    private val bye = setOf("goodbye", "bye", "ביי", "להתראות")

    /** Whether a goodbye takes leave, rather than telling Halo to stop. */
    fun parts(speech: String) = Names.words(speech).any(bye::contains)

    private val no = setOf("no", "nope", "not", "dont", "don", "never", "nevermind", "forget", "stop", "cancel", "wait",
        "לא", "אל", "עזוב", "עזבי", "תעזוב", "תעזבי", "תשכח", "תשכחי", "עצור", "עצרי", "רגע", "בטל", "בטלי", "תבטל", "תבטלי")
    private val extra = setOf("please", "thanks", "thank", "you", "it", "that", "this", "mind", "t", "now", "do", "her", "him", "them",
        "yes", "yeah", "ok", "okay", "actually", "save", "remember", "keep", "תשמור", "תשמרי", "לשמור", "תזכור", "תזכרי", "בבקשה", "תודה", "את", "זה", "עכשיו", "לה", "לו", "להם", "אליה", "אליו", "אליהם", "כן", "רבה")
    private val calling = setOf("call", "תתקשר", "תתקשרי", "להתקשר")
    private val sending = setOf("send", "text", "message", "תשלח", "תשלחי", "לשלוח")

    private val pressing = setOf("tap", "press", "submit", "pay", "buy", "order", "book", "post", "publish", "delete", "remove", "confirm", "send", "call",
        "תלחץ", "תלחצי", "ללחוץ", "תשלם", "תשלמי", "לשלם", "תקנה", "תקני", "תזמין", "תזמיני", "תמחק", "תמחקי", "תפרסם", "תפרסמי", "תאשר", "תאשרי", "תשלח", "תשלחי", "על")

    /** The same for a no. */
    fun declines(speech: String) = Names.words(speech).let { said -> said.any(no::contains) && said.all { it in no || it in extra || it in pressing } }

    /** Whether [speech] is only a no. "No, call her" after a question about a text is a new request. */
    fun refuses(speech: String, call: Boolean) = Names.words(speech).let { said ->
        said.any(no::contains) && said.all { it in no || it in extra || it in (if (call) calling else sending) }
    }
}
