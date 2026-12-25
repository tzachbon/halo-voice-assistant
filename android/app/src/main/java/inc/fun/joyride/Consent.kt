package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Critical

/**
 * A server's model also reads the screen, so what it wants is not proof that the user asked for it. Halo reads every
 * call and message back and waits for a yes. Only a plain "call Dana" runs without that question.
 */
internal object Consent {
    private val call = Regex("^(?:(?:hey|hi|ok|okay|halo|please|can you|could you|היי|בבקשה|אתה יכול|את יכולה|תוכל|תוכלי) )*" +
        "(?:(?:call|phone|ring|dial) (?:my )?|(?:תתקשר|תתקשרי|התקשר|התקשרי|להתקשר|תחייג|תחייגי|חייג|חייגי|לחייג) (?:ל ?|אל ))" +
        "(.+?)(?: (?:please|now|right now|for me|בבקשה|עכשיו))*$")

    private const val ASK = "^(?:(?:hey|hi|ok|okay|halo|please|and|also|can you|could you|i want you to|היי|הלו|בבקשה|וגם|אתה יכול|את יכולה|תוכל|תוכלי) )*"
    // Only these may stand before the note. A "not" or "never" there would turn it around.
    private const val REMEMBER = ASK + "(?:remember|memorize|(?:don ?t|do not) forget|keep in mind|תזכור|תזכרי|זכור|זכרי|לזכור|אל תשכח|אל תשכחי)(?: (?:that|i|im|am|my|the|a|an|את|אני|שאני|ש))* "
    private const val REST = "(?: (?:and|please|thanks|thank you|בבקשה|תודה|ו\\S+)(?: .+)?)?$"

    /**
     * Whether [speech] itself asks Halo to remember [note]. A task can take many steps after "remember that I'm vegan and find me
     * a restaurant", and a page can ask for another note meanwhile. So the note has to be what the user said right after "remember", in plain characters.
     */
    fun remembers(speech: String, note: String): Boolean {
        val said = Names.words(speech).joinToString(" ")
        val words = Names.words(note).joinToString(" ")
        return words.isNotEmpty() && Regex(REMEMBER + Regex.escape(words) + REST).matches(said) && note.all { it.isLetterOrDigit() || it in " .,!?'’׳\"״:;()-" }
    }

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
    private const val YES = "yes|yeah|yep|yup|sure|ok|okay|of course|absolutely|definitely|go ahead(?: and)?|(?:i )?(?:approve|approved|confirm|agree)|כן|בטח|ברור|אוקיי|אוקי|בסדר|סבבה|יאללה|קדימה|(?:אני )?(?:מאשר|מאשרת|מסכים|מסכימה)"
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

    private const val IT = "(?: (?:it|that|this|for it))?"
    private const val PRESS = "(?:tap|press|confirm|approve)$IT|approved|looks good|sounds good|(?:תלחץ|תלחצי|לחץ|לחצי|ללחוץ|תאשר|תאשרי|לאשר)(?: (?:את זה|על זה))?"
    private const val KEEP = "(?:save|remember|keep)$IT|(?:תשמור|תשמרי|שמור|שמרי|לשמור|תזכור|תזכרי|לזכור)(?: את זה)?"
    private val toDelete = agreement("$PRESS|(?:delete|remove)$IT|(?:תמחק|תמחקי|למחוק)(?: את זה)?")
    /** Whether [speech] is only a yes to deleting something of Halo's own. "Keep it" and "send it" are none. */
    fun deletes(speech: String) = toDelete.matches(Names.words(speech).joinToString(" "))

    private val toKeep = agreement(KEEP)
    private val toChange = agreement("$KEEP|(?:change|update|replace)$IT|(?:תשנה|תשני|שנה|שני|לשנות|תעדכן|תעדכני|לעדכן)(?: את זה)?")
    /** The same for something that Halo offered to save, or with [change] to replace. */
    fun keeps(speech: String, change: Boolean = false) = (if (change) toChange else toKeep).matches(Names.words(speech).joinToString(" "))

    /** What a yes can call the person that was read aloud: the whole name or its first word. Never what the server called them. */
    fun names(read: String) = listOfNotNull(read, Names.words(read).firstOrNull())

    /** Whether [speech] is only a yes to contacting one of [names]. With anything else in it, such as another name, it is a new request. */
    fun agrees(speech: String, call: Boolean, names: List<String>): Boolean {
        val found = (if (call) toCall else toSend).find(Names.words(speech).joinToString(" ")) ?: return false
        val said = found.groupValues.drop(1).firstOrNull(String::isNotEmpty) ?: return true
        return names.any { said == Names.words(it).joinToString(" ") && dial(it) == dial(speech) }
    }

    private val hebrew = Regex("\\p{InHebrew}")
    private val plain = setOf("כן", "בבקשה", "תודה", "רבה")
    /**
     * Whether [speech] can be a yes when the small Hebrew model on the phone wrote it down. It can lose a "no", so "yes, but don't send"
     * could become "yes, send". So in Hebrew only a bare yes counts, with nothing in it that a lost word could have turned around.
     * ponytail: "yes... no" can still come out as a bare yes. Only a better Hebrew model solves that, so the settings recommend a tap.
     */
    fun certain(speech: String) = !hebrew.containsMatchIn(speech) || Names.words(speech).all(plain::contains)

    /** Whether [speech] may have been meant as a yes, although it is not [certain]. */
    fun unsure(speech: String) = !certain(speech) && Names.words(speech).firstOrNull() == "כן"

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

    private val callOn = agreement(CALL)
    private val sendOn = agreement(SEND)
    private val glad = "yes yeah yep ok okay sure thanks thank you great good perfect nice cool please go ahead mm hmm mhm uh huh כן תודה רבה אוקיי אוקי מעולה יופי סבבה טוב בסדר".split(' ').toSet()

    /**
     * Whether a call or text that was just announced may still run after [speech]. Anything new stops it, such as "call Robert instead",
     * because stopping it by mistake is better than the other way around. [line] is what Halo
     * said, and the microphone can pick up its beginning. The rest of it can be a message with any words in it.
     */
    fun lets(speech: String, line: String, call: Boolean): Boolean {
        val said = Names.words(speech)
        if (said.isEmpty()) return false
        return (if (call) callOn else sendOn).matches(said.joinToString(" ")) || said.all(glad::contains) || said.size > 1 && Names.words(line).take(said.size) == said
    }

    /** Whether there is a no in it at all. */
    fun objects(speech: String) = Names.words(speech).any(no::contains)

    /** Whether [speech] is only a no. "No, call her" after a question about a text is a new request. */
    fun refuses(speech: String, call: Boolean) = Names.words(speech).let { said ->
        said.any(no::contains) && said.all { it in no || it in extra || it in (if (call) calling else sending) }
    }
}
