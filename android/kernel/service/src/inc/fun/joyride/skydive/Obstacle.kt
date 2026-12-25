package inc.`fun`.joyride.skydive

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
        private val messaging = words("text message write tell sms whatsapp send reply answer let שלח שלחי תשלח תשלחי לשלוח כתוב כתבי תכתוב תכתבי לכתוב תגיד תגידי להגיד סמס תסמס תסמסי תענה תעני לענות")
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
        private val written = words("it that this them now את זה עכשיו")
        private val joining = words("and then also ואז וגם")
        private fun command(request: String) = Names.words(request).dropWhile(polite::contains)
        /** "Send it" is about what is already written, so that Send is the user's. */
        private fun sends(request: String) = command(request).let { it.firstOrNull() in messaging && it.drop(1).all { word -> word in written || word in polite } }
        /** Whether [request] asks to write to someone, in its first words. "Text Dana to call me" does. */
        fun writes(request: String): Boolean = command(request).let { all ->
            // "Tell me" and "let me pay" are no messages, and "send Dana 50 dollars" is a payment.
            all.firstOrNull() in messaging && all.getOrNull(1) !in setOf("me", "לי") && !sends(request) && all.none(sums::contains) && !Critical.money(request)
        }
        /** Whether [request] asks for something critical. What stands in a message does not count, except after "and", because that can be a second wish. */
        private fun asks(request: String) = command(request).let { all ->
            all.indices.any { i -> (!writes(request) || i > 0 && (all[i - 1] in joining || all[i].startsWith("ו"))) &&
                // "ותמחק" is "and delete".
                listOf(all[i], all[i].removePrefix("ו")).any { Critical.of(it) || costs(it) || it in wishes || it in sums } }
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
            // There is a safer way to send a message.
            if (messages && (label.isEmpty() || Critical.writes(label) || addresses(label)) && requests.none(::asks)) return false
            // "Allow" for "allow the microphone". "Text Dana to call me" says nothing about a Call button.
            val button = Names.words(label).toSet() - messaging - setOf("call", "me", "to", "the", "a", "it")
            return requests.any { request -> Names.words(request).any(button::contains) || asks(request) } ||
                !messages && (!named || requests.none { request -> Names.words(request).any(harmless::contains) })
        }
    }

    // What was refused in this task: the app and the name of the button.
    private val refused = mutableSetOf<String>()
    private val ways = mutableSetOf<String>()
    private val pages = mutableSetOf<Any>()
    private var early = 0
    // Whether a refused button is still in the way.
    var blocked = false
        private set
    /** Whether at least one other way was tried. */
    val tried get() = ways.isNotEmpty()
    val enough get() = ways.size >= WAYS

    /** The user said something, so the search begins again. What was refused stays refused until [another] task begins. */
    fun reset(another: Boolean = true) {
        if (another) refused.clear()
        ways.clear(); pages.clear()
        early = 0
        blocked = false
    }

    /** Whether [button] was refused before. A model that warned about it with tap_critical must not press it with a plain tap. */
    fun stays(button: String) = button in refused

    // What was done before is the way here, and no other way.
    private fun block() { if (!blocked) { blocked = true; ways.clear() } }

    /** Halo left [button] to the user while [page] was in front. The same one again is no other way. */
    fun refuse(button: String, page: Any?) {
        page?.let(pages::add)
        val other = blocked
        block()
        if (refused.add(button) && other) ways.add("button $button")
    }

    /** These tools ran, and now [page] is in front. Only a page that did not come up before is another way. */
    fun moved(tools: List<String>, page: Any) {
        if (pages.add(page) && tools.any(MOVING::contains)) ways.add("page $page")
    }

    /**
     * Whether Halo keeps this [reply] to itself and lets the model go on. Done without a word gives up as well. A question that only the user can answer is never held back.
     * [blind]: Android hides the screen, so there is nothing to try.
     */
    fun holds(reply: ToolCall, blind: Boolean): Boolean {
        val next = reply.text("next")
        val asks = next != "stuck" && next != "done" && reply.text("text").lastOrNull() in ToolCall.asking
        // Some models say "you have to do that yourself" with another word than stuck.
        val gives = next == "stuck" || blocked && ways.isEmpty() && next != "go_on" && !asks
        if (next == "stuck") block()
        return gives && !blind && !enough && ++early < PATIENCE
    }
}
