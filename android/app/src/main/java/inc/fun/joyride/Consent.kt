package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Critical

/**
 * A server's model also reads the screen, so what it wants is not proof that the user asked for it. Halo reads every
 * call and message back and waits for a yes. Only a plain "call Dana" runs without that question.
 */
internal object Consent {
    // Whatever asks for a call also takes one back.
    private const val DIAL = "call|phone|ring|dial"
    private const val DIAL_HEBREW = "תתקשר|תתקשרי|התקשר|התקשרי|להתקשר|תחייג|תחייגי|חייג|חייגי|לחייג"
    private val call = Regex("^(?:(?:hey|hi|ok|okay|halo|please|can you|could you|היי|בבקשה|אתה יכול|את יכולה|תוכל|תוכלי) )*" +
        "(?:(?:$DIAL) (?:my )?|(?:$DIAL_HEBREW) (?:ל ?|אל ))" +
        "(.+?)(?: (?:please|now|right now|for me|בבקשה|עכשיו))*$")

    private const val ASK = "^(?:(?:hey|hi|ok|okay|halo|please|and|also|can you|could you|i want you to|היי|הלו|בבקשה|וגם|אתה יכול|את יכולה|תוכל|תוכלי) )*"
    // Only these may stand before the note. A "not" or "never" there would turn it around.
    private const val REMEMBER = ASK + "(?:remember|memorize|(?:don ?t|do not) forget|keep in mind|תזכור|תזכרי|זכור|זכרי|לזכור|אל תשכח|אל תשכחי)(?: (?:that|i|im|am|my|the|a|an|את|אני|שאני|ש))* "
    // The note has to go on to the end. "42 and a half" is not 42.
    private const val REST = "(?: (?:please|thanks|thank you|בבקשה|תודה))*$"

    /**
     * What to save when [speech] itself asks Halo to remember [note], or null. A task can take many steps after "remember that I'm vegan and find me
     * a restaurant", and a page can ask for another note meanwhile. So the note has to be what the user said right after "remember".
     * It is saved with the user's own capitals and signs, because "5 mW" is not "5 MW" and a code can end with "!".
     * ponytail: a "?" at the end is dropped, because it mostly belongs to "can you remember ...?".
     */
    fun remembers(speech: String, note: String): String? {
        val said = plain(speech)
        val wanted = plain(note)
        if (Names.words(wanted).isEmpty()) return null
        // Letter for letter and all at one place, because -50 is not 50, "O+" is not "O-" and "50 \u20aa" is not "50".
        return said.indices.firstOrNull { at ->
            val before = said.substring(0, at)
            val after = said.drop(at + wanted.length)
            said.startsWith(wanted, at, ignoreCase = true) && before.endsWith(" ") && before.all { it.isLetter() || it in " ,.!?'" } && after.matches(Regex("[.,!?;:]*(?: \\p{L}.*)?")) &&
                Regex(REMEMBER).matches(Names.words(before).joinToString(" ", postfix = " ")) && Regex(REST).matches(Names.words(after).joinToString("") { " $it" })
        }?.let { said.substring(it, it + wanted.length) + spaced(speech).drop(it + wanted.length).takeWhile { sign -> sign == '!' } }
    }

    private fun spaced(text: String) = text.replace('’', '\'').replace(Regex("\\s+"), " ").trim()
    private fun plain(text: String) = spaced(text).trimEnd('.', ',', '!', '?')

    /** "*123#" is not 123. */
    private fun dial(text: String) = text.filter { it.isDigit() || it in "+*#" }

    /** Whether [word] asks for a call. "Phone" can also be the thing. */
    fun dials(word: String) = word in calling
    /** Whether [speech] is a request to call someone, whoever that is. */
    fun calls(speech: String) = call.containsMatchIn(Names.words(speech).joinToString(" "))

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
    // What people add when they have to say it twice: "send, I said".
    private const val AGAIN = "i said|אמרתי"
    // The name that was read back can be part of the yes, as in "yes, call Dana".
    private fun agreement(action: String) = Regex("^(?:(?:please|בבקשה|$AGAIN) )?(?:(?:$YES) )*(?:$END|(?:$YES|$DO|$action)(?: (?:$POLITE))*)(?: (?:$AGAIN))?$")

    private val toCall = agreement("$CALL|call (.+?)|(?:תתקשר|תתקשרי|התקשר|התקשרי) (?:ל ?|אל )(.+?)")
    private val toSend = agreement("$SEND|send (?:it|that|the message) to (.+?)|(?:text|message) (.+?)|(?:תשלח|תשלחי|שלח|שלחי) (?:ל ?|אל )(.+?)")

    private const val IT = "(?: (?:it|that|this|for it))?"
    private const val PRESS = "(?:tap|press) the button|(?:תלחץ|תלחצי|לחץ|לחצי|ללחוץ) על הכפתור|(?:tap|press|confirm|approve)$IT|approved|looks good|sounds good|(?:תלחץ|תלחצי|לחץ|לחצי|ללחוץ|תאשר|תאשרי|לאשר)(?: (?:את זה|על זה))?"
    private const val KEEP = "(?:save|remember|keep)$IT|(?:תשמור|תשמרי|שמור|שמרי|לשמור|תזכור|תזכרי|לזכור)(?: את זה)?"
    private val toDelete = agreement("$PRESS|(?:delete|remove)$IT|(?:תמחק|תמחקי|למחוק)(?: את זה)?")
    /** Whether [speech] is only a yes to deleting something of Halo's own. "Keep it" and "send it" are none. */
    fun deletes(speech: String) = toDelete.matches(Names.words(speech).joinToString(" "))

    private val toPress = agreement(PRESS)
    /** Whether [speech] is only a yes to pressing the button that Halo asked about. */
    fun presses(speech: String) = toPress.matches(Names.words(speech).joinToString(" "))

    private val toKeep = agreement(KEEP)
    private val toAdd = agreement("$KEEP|(?:add|schedule)$IT|(?:תוסיף|תוסיפי|הוסף|הוסיפי|להוסיף)(?: את זה)?")
    /** Whether [speech] is only a yes to putting something in the calendar. */
    fun adds(speech: String) = toAdd.matches(Names.words(speech).joinToString(" "))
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
     * A "thanks" alone is none, because it could have been "no, thanks".
     * ponytail: "yes... no" can still come out as a bare yes. Only a better Hebrew model solves that, so the settings recommend a tap.
     */
    fun certain(speech: String) = !hebrew.containsMatchIn(speech) || Names.words(speech).let { "כן" in it && it.all(plain::contains) }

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
    private val calling = "$DIAL|$DIAL_HEBREW".split('|').toSet()
    // ponytail: "don't let her know" is not in here, because "don't let it stop" is no refusal.
    private val sending = setOf("send", "text", "message", "write", "tell", "whatsapp", "sms", "תשלח", "תשלחי", "שלח", "שלחי", "לשלוח", "תכתוב", "תכתבי", "כתוב", "כתבי", "לכתוב",
        "תגיד", "תגידי", "להגיד", "תסמס", "תסמסי", "לסמס")

    private val pressing = setOf("tap", "press", "submit", "pay", "buy", "order", "book", "post", "publish", "delete", "remove", "confirm", "send", "call",
        "add", "schedule", "change", "update", "replace", "תוסיף", "תוסיפי", "להוסיף", "תשנה", "תשני", "לשנות", "button", "the", "הכפתור", "תלחץ", "תלחצי", "ללחוץ", "תשלם", "תשלמי", "לשלם", "תקנה", "תקני", "תזמין", "תזמיני", "תמחק", "תמחקי", "תפרסם", "תפרסמי", "תאשר", "תאשרי", "תשלח", "תשלחי", "על")

    private val again = no.joinToString("|").let { Regex("^((?:$it) (?:(?:$it|${extra.joinToString("|")}) )*)(?:$AGAIN) (?=(?:$it)(?: |$))|^(?:$AGAIN) | (?:$AGAIN)$") }
    /** "I said no" and "no thanks, I said stop" are only a no. "No, I said send it" and "text her I said no" are not, so they stay as they are. */
    private fun once(speech: String) = Names.words(speech).joinToString(" ").replace(again) { it.groupValues[1] }.split(' ')

    // What a refused verb can be about, such as "the button". None of them is a no or a request by itself.
    private val things = setOf("to", "the", "a", "an", "or", "או", "button", "הכפתור", "על", "הודעה", "ההודעה")
    private val saving = setOf("save", "remember", "keep", "תשמור", "תשמרי", "לשמור", "תזכור", "תזכרי")
    private val donts = setOf("not", "dont", "don", "never", "אל")
    // They change nothing, unless they come right after a "not": "don't just send it" and "not so" are no refusals.
    private val fillers = Regex("oh|just|well|um+|uh+|uhm|erm?|ah|hm+|so|and|right|alright|sorry|halo|hey|אה+|אמ+|אז|טוב|בעצם|סליחה|אמרתי|הלו|היילו|היי|אוקיי|אוקי")
    // What asks for something, so it is never a name, also when the user's request had that word: "don't text her, call her" after "text Dana to call me".
    private val wanting = setOf("instead", "use", "make", "only", "but", "then", "במקום", "רק", "אבל", "אלא")
    private fun asksFor(word: String) = word in acting || word in saving || word in wanting
    /**
     * Whether [said] is only a no. One of the [verbs] belongs to it only right after its own "don't", or as in "לא להתקשר". "No, call her" and
     * "לא, תחייגי אליה" ask for something else. [about]: names and other words that a refused verb can have with it.
     */
    private fun negates(said: List<String>, verbs: Set<String>, about: Set<String> = emptySet()): Boolean {
        var refused = false
        var before: String? = null
        for ((i, word) in said.withIndex()) {
            val next = said.getOrNull(i + 1)
            when {
                word == "do" && next == "not" -> {}
                // "Don't send the message", and not "don't call, text her".
                refused && (word == "message" || word == "text") && before in setOf("the", "a", "this", "that") && next !in setOf("her", "him", "them") -> {}
                word in verbs && word !in things || word in saving || word == "do" ->
                    if (before in donts || before == "לא" && word.startsWith("ל")) refused = true else return false
                word in no || word in extra -> {}
                (word == "hold" || word == "hang") && next == "on" || word == "on" && (before == "hold" || before == "hang") || word == "all" && next == "right" || fillers.matches(word) -> if (before in donts || before == "לא" && word == "טוב") return false
                refused && (word in things || !asksFor(word) && (word in about || word.removePrefix("ל") in about)) -> {}
                else -> return false
            }
            if (word != "t" && word != "you") before = word
        }
        return said.any(no::contains)
    }

    /** The same for a no. */
    fun declines(speech: String) = negates(once(speech), pressing)

    // ponytail: a list of verbs, because "don't you think" and "don't worry" stop nothing. Add the ones that users miss.
    // "על" belongs to a button there, and "אל על" is an airline.
    private val acting = calling + sending + pressing - "על" + setOf("open", "close", "start", "play", "do", "go", "continue", "phone", "ring", "dial", "type", "write", "save", "change", "set", "turn",
        "click", "touch", "swipe", "scroll", "draw", "reply", "tell", "email", "whatsapp", "contact", "forward", "share", "transfer", "upload", "install", "add", "תפתח", "תפתחי", "תסגור", "תסגרי", "תפעיל", "תפעילי", "תעשה", "תעשי", "תמשיך", "תמשיכי", "תחייג", "תחייגי", "תקליד", "תקלידי",
        "תכתוב", "תכתבי", "תשמור", "תשמרי", "תשנה", "תשני", "תגלול", "תגללי", "תיגע", "תיגעי", "תעביר", "תעבירי", "תשתף", "תשתפי", "תגיד", "תגידי")
    private const val STOP = "stop|cancel|never ?mind|forget it|עצור|עצרי|תעצור|תעצרי|בטל|בטלי|תבטל|תבטלי|תפסיק|תפסיקי|עזוב|עזבי|תעזוב|תעזבי"
    // These can also take back what was said before them.
    private const val BACK = "no|wait|actually|sorry|לא|רגע|בעצם|סליחה"
    private const val POLITELY = "please|halo|hey|ok|okay|yes|yeah|oh|just|well|i said|thanks|thank you|can you|could you|you can|um+|uh+|uhm|erm?|ah|hm+|so|and|now|right|alright|all right|בבקשה|תודה|אמרתי|הלו|היילו|היי|אוקיי|אוקי|כן|אה+|אמ+|אז|טוב|עכשיו"
    private const val SOFT = "$POLITELY|hold on|hang on"
    private const val FILLER = "$BACK|nope|$SOFT"
    private const val ON = "go on|go ahead|keep going|carry on|continue|resume|תמשיך|תמשיכי|המשך|המשיכי|להמשיך|הלאה"
    private val first = "^(?:(?:$FILLER) )*+(?:$STOP|(?:dont|don t|do not|never|אל) (?:${acting.joinToString("|")}))"
    // Some words are in both lists. Without "*+", a long row of them would be tried in every combination.
    // These ask for something, unless a "don't" stands before them: "cancel, and remember this".
    private const val ASKS = "save|remember|keep|do|תשמור|תשמרי|לשמור|תזכור|תזכרי"
    private val rest = "(?: (?:(?:dont|don t|do not|never|אל) (?:$ASKS)|do not|$FILLER|${(no + extra - ASKS.split('|').toSet()).joinToString("|")})(?= |$))*+$"
    private val stopFirst = Regex("$first(?: .*)?$")
    private val stopOnly = Regex(first + rest)
    // What a stop can name and still mean all of it. "Stop the music" and "cancel everything on Friday" name something else.
    private const val WHOLE = "everything|it all|all of (?:it|this|that)|all(?: (?:the |your |my |of the )?tasks)?|my request|(?:the|this|that) (?:whole )?(?:task|thing|job|work)|the rest|working|doing (?:it|this|that)|what (?:youre|you are|halo is) (?:doing|working on)|" +
        "(?:את |עם )?(?:הכל|הכול|זה|המשימה(?: הז(?:את|ו))?|העבודה|כל זה|כל המשימה|כל המשימות|כל העבודה)|(?:את )?מה ש(?:אתה|את) (?:עושה|עושים)|לעבוד"
    private const val SOON = "for me|for now|at once|immediately|right away|straight away|right there|מיד|מייד|כבר|בשבילי|לא צריך"
    private const val MYSELF = "(?:ill|i will|i can|let me|i want to|id rather) (?:do|finish|handle) (?:it|this|that|the rest|everything)(?: (?:myself|by myself|on my own|instead|later))?|i changed my mind|" +
        "אני (?:כבר )?(?:אעשה|אסיים)(?: את)? (?:זה|השאר|הכל)(?: (?:לבד|בעצמי|אחר כך))?"
    private const val LEAD = "i want you to|i need you to|you should|you have to|you need to|would you|thats enough|enough|מספיק|די"
    private val stopWhole = Regex("^(?:(?:$FILLER|$LEAD|$ON) )*+(?:$STOP|forget(?: about)?(?= (?:it|(?:the|this|that) (?:whole )?(?:task|thing|job|work))(?: |$))|אני רוצה ש(?:תפסיק|תפסיקי|תעצור|תעצרי))" +
        "(?: (?:$WHOLE))?(?: (?:$SOON))?(?:(?: (?:$FILLER)(?= ))*+ (?:$MYSELF))?$rest")
    // Alone these take something back too, unlike a no, which can answer a question. Not "pause", which is mostly for the music, and not "a minute", which can be for a timer.
    private val hold = Regex("^(?:(?:$FILLER|$ON) ){0,20}(?:wait|hold on|hang on|(?:give me )?(?:just )?(?:a|one) (?:second|sec|moment)|give me (?:just )?(?:a|one) minute|" +
        "(?:רק )?(?:רגע(?: אחד)?|(?:שנייה|שניה)(?: אחת)?)|(?:תן|תני) לי (?:רק )?(?:רגע|שנייה|שניה|דקה)(?: אחת| אחד)?|חכה|חכי|תחכה|תחכי)" +
        "(?: (?:just )?(?:a|one) (?:second|sec|moment|minute)| שנייה| שניה| דקה)?(?: let me (?:think|see|check|look)| (?:תן|תני) לי (?:לחשוב|לבדוק|לראות))?$rest")
    // "Stop for a second" goes on after that.
    private val brief = Regex("(?:^|(?<= ))(?:stop (?:for )?(?:just )?(?:a|one) (?:second|sec|moment|minute)|(?:עצור|עצרי|תעצור|תעצרי|תפסיק|תפסיקי) (?:ל?רגע|ל?שנייה|ל?שניה|ל?דקה)(?: אחת| אחד)?)(?= |$)")
    private fun holds(words: String) = hold.matches(brief.replace(words, "wait"))
    // "Don't!" too, but "don't stop" and "don't wait" mean the opposite, so only these may follow.
    private const val NOT = "(?:dont|don t|do not|אל)(?: (?:no|please|halo|ok|okay|thanks|thank you|now|right now|actually|sorry|בבקשה|תודה|עכשיו|הלו)(?= |$))*+$"
    private val dont = Regex("^(?:(?:$FILLER) )*+$NOT|(?:^| )(?:$BACK) (?:(?:$FILLER) )*+$NOT")
    private val stopLast = Regex("(?:^| )(?:$BACK) (?:(?:$FILLER) )*+(?:$STOP)$rest")

    /** Whether [speech] ends what Halo is doing: "stop", "don't call Dana, text her" or "call Dana, no, stop". A no alone can answer something else. */
    fun halts(speech: String) = Names.words(speech).joinToString(" ").let { stopFirst.matches(it) || stopWhole.matches(it) || stopLast.containsMatchIn(it) || holds(it) || dont.containsMatchIn(it) }

    /** Whether nothing is left to do after that stop, unlike after "stop the music". */
    fun onlyHalts(speech: String) = Names.words(speech).let { said -> said.joinToString(" ").let(::onlyStops) || ceases(said) }
    private fun onlyStops(words: String) = stopOnly.matches(words) || stopWhole.matches(words) || stopLast.containsMatchIn(words) || holds(words) || dont.containsMatchIn(words)

    private const val NEVER = "(?:dont|don t|do not|never|אל)"
    // ponytail: up to four words for what must not be done, such as a name. Longer ones go to the model, as before.
    private val refusals = Regex("(?:(?:^| )$NEVER (?:${(calling + sending).joinToString("|")})(?= |$)(?: (?:(?:the|a|this|that) (?:message|text|call)|(?!(?:$NEVER|${(acting - things + saving + wanting).joinToString("|")})(?: |$))[^ ]+)){0,4}+){1,3}")
    /** Whether [said] is a stop for everything, and then only says what must not be done: "stop, don't call Dana". With anything else after it, that is what they want. */
    private fun ceases(said: List<String>) = (1..minOf(said.size - 2, 8)).any { at ->
        said[at] in donts + "do" && said.take(at).any(ending::contains) && refusals.matches(said.drop(at).joinToString(" ")) &&
            said.take(at).joinToString(" ").let { onlyStops(it) && !holds(it) } ||
            // "Don't send it, stop everything". Each of the two ends everything also by itself. A name in it needs [ceases] with that name.
            ends(said, at) && said.take(at).joinToString(" ").let { refusals.matches(it) && onlyStops(it) }
    }
    /** Whether [said] from [at] on is only a stop for everything. "Stop the music" is none. */
    private fun ends(said: List<String>, at: Int) = said.drop(at).let { rest -> rest.any(ending::contains) && rest.joinToString(" ").let { onlyStops(it) && !holds(it) } }

    private val bare = Regex("^(?:(?:$FILLER) )*+(?:stop|עצור|עצרי|תעצור|תעצרי|תפסיק|תפסיקי)(?: (?:$FILLER)(?= |$))*+$")
    /** Whether [speech] is a stop that can also mean something that is done already, such as "cancel that" or "never mind". A bare "stop" can't. */
    fun undoes(speech: String) = onlyHalts(speech) && !pauses(speech) && !bare.matches(Names.words(speech).joinToString(" "))

    private val myself = Regex("(?:^| )(?:$MYSELF)(?: |$)")
    /** Whether [speech] says why nobody has to do it, as in "never mind, I'll do it myself". That can also be what a message says. */
    fun leaves(speech: String) = myself.containsMatchIn(Names.words(speech).joinToString(" "))

    /** Whether [speech] begins like a stop and goes on, such as "don't add milk, add oat milk". That changes what Halo does, and ends nothing. */
    fun corrects(speech: String) = halts(speech) && !onlyHalts(speech)

    /** Whether [speech] is only a "wait", without any no. */
    fun pauses(speech: String) = brief.replace(Names.words(speech).joinToString(" "), "wait").let { said -> hold.matches(said) && said.split(' ').none { it in no && it != "wait" && it != "רגע" } }

    // "Don't stop" is only made of words that also say no, and it means the opposite.
    private val goes = Regex("(?:^| )(?:dont|don t|do not|never|אל) (?:stop|cancel|wait|forget|תבטל|תבטלי|תשכח|תשכחי|תעזוב|תעזבי)(?: |$)")

    /** Whether [speech] is only a no. While Halo works and nobody asked something, that takes back what it works on. */
    fun drops(speech: String) = (refuses(speech, true) || refuses(speech, false)) && Names.words(speech).joinToString(" ").let { it != "oh no" && !goes.containsMatchIn(it) && !wants.containsMatchIn(it) } ||
        plenty.matches(Names.words(speech).joinToString(" "))
    // These can also answer a question, or be about something else, so they end only what Halo works on.
    private val plenty = Regex("^(?:(?:$FILLER) ){0,6}(?:(?:thats )?enough|lets stop|i told you to stop|quit|די|מספיק|סטופ|לא צריך|לא משנה|תשכחי? מזה)$rest")
    // "Cancel, remember this" asks for something, and "don't remember this" doesn't.
    private val wants = Regex("(?:^| )(?<!(?:dont|don t|not|never|אל) )(?:save|remember|keep|תשמור|תשמרי|לשמור|תזכור|תזכרי)(?: |$)")

    // Nothing but these, because such a sentence is not sorted.
    private val on = Regex("(?:go on|go ahead|keep going|carry on|continue|yes|yeah|yep|ok|okay|sure|please|m+ ?hm+|mhm|hm+|mm+|uh huh|" +
        "כן|תמשיך|תמשיכי|המשך|המשיכי|להמשיך|אפשר להמשיך|הלאה|אוקיי|אוקי|בסדר|סבבה|טוב|בבקשה|אהה|ממ+|אהם)(?: |$)")

    /** Whether [speech] only asks Halo to go on with the answer that it interrupted. It is never a yes to a card. */
    fun goOn(speech: String) = Names.words(speech).joinToString(" ").let { it.isNotEmpty() && on.replace(it, "").isEmpty() }

    // Without words such as "no", because "לא להמשיך" is the opposite. And "go ahead, hold on" is a "wait".
    private val further = Regex("^(?:(?:$SOFT|im back|you may|sure|yep|m+|mhm|uh huh|(?:אתה|את) יכולה?|אפשר) ){0,8}(?:$ON)(?: (?:$POLITELY|with (?:it|that|this))){0,8}$")
    /** Whether [speech] clearly asks Halo to go on, and is more than an "okay" that can be for anyone. */
    fun resumes(speech: String) = further.matches(Names.words(speech).joinToString(" "))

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

    /** The same for a button that Halo is about to press. [line] begins with the name of the app or the chat, and that can be "No wait". */
    fun letsPress(speech: String, line: String) = presses(speech) || lets(speech, line, call = false) && !objects(speech)

    // These stop a call that is still being prepared. The task stays, so they are no plain no.
    private val pausing = Regex("(?:^| )(?:hold on|hang on|ת?חכ[הי])(?: |$)")
    /** Whether there is a no in it at all, or a "hold on". */
    fun objects(speech: String) = Names.words(speech).let { said -> said.any(no::contains) || pausing.containsMatchIn(said.joinToString(" ")) }

    // A no with one of these in it means everything.
    private val ending = no + setOf("mind", "תעצור", "תעצרי", "תפסיק", "תפסיקי") - setOf("no", "nope", "not", "dont", "don", "never", "wait", "לא", "אל", "רגע")
    private fun ends(speech: String) = Names.words(speech).any(ending::contains) || pauses(speech)
    /** Whether [speech] is a no to only what Halo does or asks right now, such as "no" or "don't dial". A "stop", a "cancel" or a "never mind" means everything, and a "wait" is no no. [about] as in [refuses]. */
    fun declinesOne(speech: String, about: Set<String> = emptySet()) = (refuses(speech, true, about) || refuses(speech, false, about)) && !ends(speech)
    /** The same for a question of Halo's own, such as "don't save that". */
    fun declinesOwn(speech: String) = declines(speech) && !ends(speech)
    /** Whether [speech] is a no to exactly the call or message that Halo asks about, such as "don't send it" or "no, don't". With a "stop" or "cancel" in it, it means everything. */
    fun forbids(speech: String, call: Boolean, about: Set<String> = emptySet()) = refuses(speech, call, about) && !ends(speech) &&
        Names.words(speech).any { it in donts || it in (if (call) calling else sending) }

    /** The same, and it says what must not happen. "No" alone can answer a question such as "Did you mean Dana?". */
    fun forbidsOne(speech: String, about: Set<String> = emptySet()) = forbids(speech, true, about) || forbids(speech, false, about)
    /** Whether [speech] refuses a call or message and ends everything too, such as "don't call Dana, stop". */
    fun ceases(speech: String, about: Set<String>) = Names.words(speech).let { said ->
        fun refuses(part: List<String>) = part.any { it in donts || it == "לא" } && part.last() !in setOf("to", "the", "a", "an", "על") && part.none(ending::contains) && part.any { it in calling || it in sending } &&
            (negates(part, calling, about) || negates(part, sending, about))
        // ponytail: nobody says more than this to stop. A longer sentence goes to the model.
        said.size in 2..30 && (1 until said.size).any { at -> ends(said, at) && refuses(said.take(at)) || ends(said.take(at), 0) && refuses(said.drop(at)) }
    }
    /** Whether [speech] has a word of [about] in it that can be a name. "It" and "her" are none. */
    fun names(speech: String, about: Set<String>) = Names.words(speech).any { word ->
        word !in no && word !in extra && word !in things && !asksFor(word) && !fillers.matches(word) && (word in about || word.removePrefix("ל") in about) }

    /** Whether [speech] is only a no. "No, call her" is a new request, whatever Halo does. [about] has the words that a refused call or message can name, such as who gets it. */
    fun refuses(speech: String, call: Boolean, about: Set<String> = emptySet()) = negates(once(speech), if (call) calling else sending, about)
}
