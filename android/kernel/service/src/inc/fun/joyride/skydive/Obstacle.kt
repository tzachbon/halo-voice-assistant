package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Names

/**
 * What is in the way of a task, and which other ways were really tried. Halo speaks about it only when none is left.
 * It never makes a button free: what [Critical] refuses stays refused on every way.
 */
internal class Obstacle {
    companion object {
        /** How many other ways have to be tried before Halo gives up. */
        const val WAYS = 2
        // How often the model may give up without trying. Then the user hears it, instead of waiting for nothing.
        private const val PATIENCE = 3
        // Going home, scrolling and reading are no other way.
        private val MOVING = setOf("tap", "tap_critical", "go_back", "open_app")

        private fun words(text: String) = text.split(' ').toSet()
        private val polite = words("hey hi ok okay halo please and also can could will would you i want need to just now then היי הלו בבקשה וגם אתה את יכול יכולה תוכל תוכלי אפשר אני רוצה צריך צריכה")
        val messaging = words("text message write tell sms whatsapp send reply answer let שלח שלחי תשלח תשלחי לשלוח כתוב כתבי תכתוב תכתבי לכתוב תגיד תגידי להגיד סמס תסמס תסמסי תענה תעני לענות")
        private val money = words("pay buy donate checkout purchase order subscribe transfer bid rent invest deposit withdraw sell tip renew upgrade premium trial " +
            "שלם שלמי לשלם לתשלום תשלום קנה קני לקנות רכוש לרכוש רכישה הזמן הזמיני להזמין הזמנה העבר העברה להעביר תרום תרמי לתרום תרומה לקופה מנוי מינוי")

        // More that a user can ask for and that is only theirs to finish. A button says it in fewer ways.
        private val wishes = words("cancel remove block report share publish submit confirm approve reset clear wipe leave reservation appointment booking " +
            "תשלם תשלמי תקנה תקני תרכוש תרכשי תזמין תזמיני תעביר תעבירי תתרום תתרמי תמחק תמחקי תפרסם תפרסמי תאשר תאשרי תבטל תבטלי בטל בטלי לבטל תתקשר תתקשרי תחייג תחייגי תסיר תסירי תתקין תתקיני תגיש תגישי תקבע תקבעי לקבוע תור תשתף תשתפי תחסום תחסמי")
        private val sums = words("money cash bucks dollar dollars euro euros pound pounds shekel shekels nis כסף שקל שקלים שח דולר דולרים יורו אירו")
        // Only for these Halo looks for another way in silence. A request that it doesn't understand, also in another language, is left to the user at once.
        private val harmless = words("open show find go read look search check copy collect scroll play whats what which how where " +
            "פתח פתחי תפתח תפתחי לפתוח תראה תראי הראה הראי מצא מצאי תמצא תמצאי למצוא חפש חפשי תחפש תחפשי לחפש קרא קראי תקרא תקראי העתק העתיקי תעתיק תעתיקי תבדוק תבדקי מה איפה איך")
        private val sending = messaging + words("שליחה שליחת resend")
        // What can follow in the name of a button that sends a message or picks who gets it.
        private val receiving = words("to sms text message mms via אל ל הודעה הודעת סמס")
        /** "Send to 2345" and "Send SMS". Never "Send money" or "Send bitcoin". */
        private fun addresses(label: String) = Names.words(label).let { it.firstOrNull() in sending && it.getOrNull(1) in receiving && it.none(sums::contains) }
        private val pressing = words("press tap click hit push לחץ לחצי תלחץ תלחצי ללחוץ הקש הקישי להקיש")
        private val written = words("it that this them now את זה עכשיו")
        private val joining = words("and then also ואז וגם")
        private val writing = words("write כתוב כתבי תכתוב תכתבי לכתוב")
        private val leading = joining + words("to please first later afterwards")
        private val content = words("it this that these those them everything the a an all down my our את זה אותו אותה אותם אותן הכל")
        private val places = words("note notes notebook list document documents doc docs file sheet sheets calendar clipboard folder google keep notion evernote onenote " +
            "פתק פתקים בפתק בפתקים לפתק לפתקים ברשימה לרשימה במסמך למסמך ביומן ליומן גוגל בגוגל לגוגל קיפ")
        private val into = words("to into in on")
        private val after = into + joining + words("from with for about that because when at")
        /**
         * Whether [request] asks for a message to someone, or with [calls] also for a call. The verb has to stand where a request can begin, so "copy
         * the text" is none, and neither is "write it to Google Keep" or "send them to my notes". When in doubt it is one.
         * ponytail: an app that is not in the list counts as a person. Then an unclear second no ends everything, and that is the safe side.
         */
        fun reaches(request: String, calls: Boolean = true) = request.split(stop).any { part ->
            val all = Names.words(part).dropWhile(polite::contains)
            all.indices.any { i ->
                val verb = all[i].removePrefix("ו").ifEmpty { return@any false }
                val rest = all.drop(i + 1).takeWhile { it !in joining }
                if (i > 0 && all[i - 1] !in leading && verb[0] !in 'א'..'ת' || rest.firstOrNull() in setOf("me", "לי")) return@any false
                if (calls && Consent.dials(verb)) return@any true
                if (verb !in messaging) return@any false
                // "Write Dana" and "send Dana my list", and not "write it".
                val named = rest.isNotEmpty() && rest[0] !in content && rest[0] !in into && rest[0] !in places
                val goals = rest.indices.filter { rest[it] in into }.map { at -> rest[at] to rest.drop(at + 1).takeWhile { it !in after } }
                val placed = goals.any { (_, goal) -> goal.any(places::contains) } || rest.any { it in places && it[0] in 'א'..'ת' }
                val person = goals.any { (word, goal) -> word == "to" && goal.isNotEmpty() && goal.none(places::contains) } || rest.any { it.startsWith("ל") && it.length > 2 && it !in places } ||
                    named && (!placed || rest.getOrNull(1) == "that" || verb !in writing)
                val message = "הודעה" in rest || rest.take(2) in listOf(listOf("a", "message"), listOf("a", "text"))
                person || message || verb !in writing && !placed
            }
        }
        private fun command(request: String) = Names.words(request).dropWhile(polite::contains)
        /** "Send it" is about what is already written, so that Send is the user's. */
        private fun sends(request: String) = command(request).let { it.firstOrNull() in messaging && it.drop(1).all { word -> word in written || word in polite } }
        // Where one part of a sentence ends. "4.50" goes on.
        private val stop = Regex("[,.;:!?\\n]+(?=\\s|$)")
        /** The words of [request], and where a message to someone begins in them, or -1. "Open the app and text Dana to call me" has one. */
        private fun read(request: String): Pair<List<String>, Int> {
            val all = mutableListOf<String>()
            val starts = mutableSetOf(0)
            for (part in request.split(stop)) { starts.add(all.size); all += Names.words(part).let { if (all.isEmpty()) it.dropWhile(polite::contains) else it } }
            // "Send Dana 50 dollars" is a payment.
            if (all.any(sums::contains) || Critical.money(request)) return all to -1
            return all to all.indices.indexOfFirst { i ->
                (i in starts || all[i - 1] in joining || all[i - 1] == "please" || all[i].startsWith("ו")) && all[i].removePrefix("ו") in messaging &&
                    // "Tell me" and "let me pay" are no messages, and "open it and send it" is about what is already written.
                    all.getOrNull(i + 1) !in setOf("me", "לי") && !all.drop(i + 1).takeWhile { it !in joining }.all { it in written || it in polite }
            }
        }
        fun writes(request: String): Boolean = read(request).second >= 0
        /** Whether [request] asks for something critical. What stands in a message does not count, except after "and", because that can be a second wish. */
        private fun asks(request: String) = read(request).let { (all, message) ->
            all.indices.any { i -> (message < 0 || i < message || i > message && (all[i - 1] in joining || all[i].startsWith("ו"))) &&
                // "ותמחק" is "and delete".
                listOf(all[i], all[i].removePrefix("ו")).any { Critical.of(it) || costs(it) || it in wishes || it in sums } }
        }

        private val plain = harmless + polite + written + joining
        // "Send it to the trash", "let go of it" and "answer yes" are no messages.
        private val dictating = messaging - words("send reply answer let שלח שלחי תשלח תשלחי לשלוח תענה תעני לענות")
        /**
         * Whether Halo knows what every part of [request] is: a message, or something harmless of which it knows each word. Nobody can list every way to say
         * "delete", "post" or "book", so any other word can be one. In a message any words can stand, up to "and" or the end of a sentence.
         * "Tell the app to get rid of it" can be none, and "the last message" is none.
         */
        private fun understood(request: String) = request.split(stop).all { part ->
            var message = false
            var begins = true
            val all = Names.words(part)
            all.withIndex().all { (i, word) ->
                val bare = word.removePrefix("ו")
                if (word in joining || word != bare) { message = false; begins = true }
                if (begins && bare in dictating && all.getOrNull(i + 1).let { it != null && it !in written && it !in setOf("me", "לי", "the") }) message = true
                begins = begins && (word in polite || word in joining)
                message || word in plain || bare in plain
            }
        }

        /** Whether [label] is a button that costs money. No other way may be tried around it. */
        fun costs(label: String) = Critical.money(label) || Names.words(label).any { it in money || it.removePrefix("ו") in money }

        /**
         * Whether the refused button is what the user asked for, so nothing else is left to try. [requests] are only the user's own words.
         * [named]: Halo knows what the button does. When in doubt it is, because then the user decides.
         */
        fun point(requests: List<String>, label: String, named: Boolean): Boolean {
            if (costs(label) || requests.isEmpty() || sends(requests.last())) return true
            val messages = requests.any(::writes)
            val clear = requests.all(::understood)
            // There is a safer way to send a message.
            if (messages && (label.isEmpty() && clear || Critical.writes(label) || addresses(label)) && requests.none(::asks)) return false
            // "Allow" for "allow the microphone". "Text Dana to call me" says nothing about a Call button.
            val button = Names.words(label).toSet() - messaging - setOf("call", "me", "to", "the", "a", "it")
            return requests.any { request -> Names.words(request).any(button::contains) || asks(request) } || !clear ||
                !messages && (!named || requests.none { request -> Names.words(request).any(harmless::contains) })
        }
    }

    // What was refused in this task: the app and the name of the button.
    private val refused = mutableSetOf<String>()
    private val ways = mutableSetOf<String>()
    private val pages = mutableSetOf<Any>()
    private var held = 0
    // Whether a refused button is still in the way.
    var blocked = false
        private set
    /** Whether at least one other way was tried. */
    val tried get() = ways.isNotEmpty()
    val enough get() = ways.size >= WAYS

    /** The user said something, so the search begins again. What was refused stays refused until [another] task begins. */
    fun reset(another: Boolean = true) {
        if (another) { refused.clear(); name = emptyList() }
        ways.clear(); pages.clear()
        held = 0
        blocked = false
    }

    /** Without numbers, because "Publish (3)" is the same button when it says 4. */
    private fun key(app: String?, label: String) = "$app " + Names.words(label).map { word -> word.filterNot(Char::isDigit) }.filter(String::isNotEmpty).joinToString(" ").ifEmpty { label }

    /** Whether the button [label] was refused before. A model that warned about it with tap_critical must not press it with a plain tap. */
    fun stays(app: String?, label: String) = label.isNotBlank() && key(app, label) in refused

    // What was done before is the way here, and no other way.
    private fun block() { if (!blocked) { blocked = true; ways.clear() } }

    // The name of the button that was refused last.
    private var name = emptyList<String>()

    /** Halo left the button [label] to the user while [page] was in front. The same one again is no other way. */
    fun refuse(app: String?, label: String, page: Any?) {
        val button = key(app, label)
        name = Names.words(label)
        page?.let(pages::add)
        val other = blocked
        block()
        if (refused.add(button) && other) ways.add("button $button")
    }

    /** These tools ran, and now [page] is in front. Only a page that did not come up before is another way. */
    fun moved(tools: List<String>, page: Any) {
        if (pages.add(page) && tools.any(MOVING::contains)) ways.add("page $page")
    }

    private fun asks(reply: ToolCall) = reply.text("next") !in setOf("stuck", "done", "go_on") && reply.text("text").any(ToolCall.asking::contains)

    /**
     * Whether [reply] leaves something to the user. Waiting without a question does, and so does "Can you press Send yourself?".
     * Only the name of the button would not be enough for that: "Which Dana should I send it to?" is a real question.
     */
    fun gives(reply: ToolCall): Boolean = when (reply.text("next")) {
        "stuck" -> true
        "wait" -> !asks(reply)
        else -> false
    } || blocked && name.isNotEmpty() && asks(reply) && Names.words(reply.text("text")).let { said -> said.any(pressing::contains) && said.containsAll(name) }

    /**
     * Whether Halo keeps this [reply] to itself and lets the model go on. Done without a word gives up as well. A question that only the user can answer is never held back.
     * [blind]: Android hides the screen, so there is nothing to try.
     */
    fun holds(reply: ToolCall, blind: Boolean): Boolean {
        val up = gives(reply)
        // Some models say "you have to do that yourself" with done. After another way that can be a real result.
        val early = up || blocked && ways.isEmpty() && reply.text("next") != "go_on" && !asks(reply)
        if (up) block()
        return early && !blind && !enough && ++held < PATIENCE
    }
}
