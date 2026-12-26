package inc.`fun`.joyride.skydive

import android.graphics.Rect
import inc.`fun`.joyride.Names

/** What the app says about the thing under a touch. [label] is empty when it says nothing. */
internal data class Button(val label: String, val spot: Rect,
    /** The window it is in, or null for a key of the keyboard, which belongs to the focused app. */
    val window: Int? = null,
    /** False when the app answered too slowly to say what stands there. */
    val known: Boolean = true,
    /** The texts that [label] was put together from. */
    val texts: List<String> = listOf(label),
    /** Whether the user can see or hear that name. Otherwise it is only what the app calls it inside, such as "compose send". */
    val shown: Boolean = true,
    /** The app that the window belongs to. On a split screen it is not always the focused one. */
    val app: String? = null,
    /** False when another button lies in the same place. Then nobody knows which of the two a touch presses. */
    val sole: Boolean = true)

/** The text of one window. */
internal class Texts(val id: Int, private val window: Rect, private val all: List<Pair<Rect, String>>,
    /** Whether there was more than Halo reads, so nobody knows what the rest says. */
    val cut: Boolean = false) {
    /** Whether there is an amount of money on the page. */
    val priced get() = all.any { Critical.money(it.second) }
    fun any(fits: (String) -> Boolean) = all.any { fits(it.second) }
    /** All of it without numbers. */
    val letters get() = all.joinToString("\n") { it.second.filterNot(Char::isDigit) }

    companion object {
        private val time = Regex("\\b\\d{1,2}(?::\\d{2}){1,2}\\b")
        /**
         * Whether two texts say the same after [ms]. Only a clock may have run on, by a minute or by the seconds it shows.
         * With [down], a countdown may also have run by that long.
         */
        fun alike(a: String, b: String, ms: Long, down: Boolean = false): Boolean {
            if (a == b) return true
            if (a.split(time) != b.split(time)) return false
            return time.findAll(a).zip(time.findAll(b)).all { (x, y) ->
                fun value(text: String) = text.split(':').fold(0L) { all, part -> all * 60 + part.toLong() }
                val on = value(y.value) - value(x.value)
                down && -on in 0..ms / 1_000 + 2 || on in 0..(if (x.value.count { it == ':' } == 2) ms / 1_000 + 2 else ms / 60_000 + 1)
            }
        }

        /** The window that a touch at this point goes to. */
        fun window(windows: List<Texts>, x: Int, y: Int) = windows.firstOrNull { it.window.contains(x, y) }?.id

        /** The nearest text above this place, such as the name of a field. What lies in [apart] is not about it. */
        fun above(windows: List<Texts>, spot: Spot, apart: List<Spot>) = windows.firstOrNull { it.window.contains(spot.x, spot.y) }?.all.orEmpty()
            .filter { val at = it.first; at.bottom <= spot.top && at.left < spot.right && at.right > spot.left && it.second.any(Char::isLetter) && apart.none { it.contains(at.centerX(), at.centerY()) } }.maxByOrNull { (at, _) -> at.bottom }?.second.orEmpty()

        /** All text at the height of this point, such as the name of the thing that a checkbox or a Delete button belongs to. */
        fun row(windows: List<Texts>, x: Int, y: Int) = windows.firstOrNull { it.window.contains(x, y) }?.all.orEmpty()
            .filter { (spot, _) -> y in spot.top until spot.bottom }.joinToString("\n") { it.second }
    }
}

/** A question of Halo on the screen. */
internal class Card(val title: Line, val place: String, val text: String, val yes: Line, val no: Line = Phrases.cancel,
    /** Whether a spoken yes can not count, such as for an emoji. */
    val tapOnly: Boolean = false,
    /** Learns the answer that was given by touch, or why there was none. A spoken answer closes the card without this. */
    val answered: (Answer) -> Unit) {
    enum class Answer { YES, NO, LATE }
}

/**
 * Buttons that send, submit, post, pay, order, book, call, approve, install or delete. Halo leaves them to the user. The only exception is one that sends
 * what was written: Halo presses it after a yes to exactly that text.
 */
internal object Critical {
    // Longer text is a message or a headline that only has such a word in it.
    private const val LONGEST = 5
    private fun words(text: String) = text.split(' ').toSet()
    // ponytail: English and Hebrew only. A model flags other languages itself. Add words here when more are needed.
    // A message can begin with these: "Send me the photos when you are home".
    private val chatty = words("send resend publish tweet שלח שלחי שלחו שליחה שליחת לשלוח פרסם פרסמי פרסמו פרסום לפרסם")
    // Anywhere in a short label, such as "Agree and pay", or at the start of a long one.
    private val verbs = chatty + words("repost retweet pay buy preorder donate checkout delete erase uninstall submit unsubscribe confirm reserve withdraw deactivate approve install " +
        "הגישו העבירו התקינו רכשו שלם שלמי שלמו לשלם לתשלום קנה קני קנו לקנות לקנייה רכוש לרכוש לרכישה רכישה מחק מחקי מחקו מחיקה מחיקת למחוק הגש הגשה להגיש העבר להעביר משיכה למשוך התקנה להתקין התקיני")
    private val plain = verbs - chatty
    // The same in a short label, such as "Yes, remove it", except where the word is a noun as in "Order history" or "New post".
    private val loose = mapOf(
        "order" to "history details status number summary id tracking of total updates",
        "book" to "club clubs store shop review reviews of title series cover list lists",
        "post" to "office code codes history malone", "purchase" to "history", "transfer" to "history", "remove" to "ads", "reset" to "zoom view filter filters",
        "discard" to "", "subscribe" to "", "dial" to "pad tone tones", "redial" to "", "call" to "log logs history settings forwarding waiting recording recordings details list of",
        "הזמן" to "שלי שלך שנותר הנותר עבר שעבר", "הזמיני" to "", "הזמינו" to "", "התקשרו" to "", "חייגו" to "", "הסירו" to "", "אשרו" to "", "שריינו" to "", "לקופה" to "", "הסר" to "", "הסרה" to "", "הסרת" to "", "להסיר" to "", "איפוס" to "", "אשר" to "", "אשרי" to "", "שריין" to "",
        "התקשר" to "", "התקשרי" to "", "להתקשר" to "", "לחייג" to "", "תשלום" to "", "הרכישה" to "שלי שלך", "קנייה" to "שלי שלך", "הקנייה" to "שלי שלך", "העברה" to "שלי שלך", "ההעברה" to "שלי שלך", "חייג" to "", "חייגי" to "", "התקן" to "usb bluetooth"
    ).mapValues { (_, nouns) -> words(nouns) - "" }
    // Such as "Total ₪89", "89 ש״ח" or "3 items".
    private val amounts = words("total subtotal grand nis ils usd eur gbp chf dollar dollars euro euros pound pounds month year incl vat shekel shekels item items ש ח שח שקל שקלים סהכ סה כ סך הכל פריט פריטים")
    private val belongs = words("a an the this your my all")
    // In front of such a word these make it a noun.
    private val naming = belongs - "all" + words("new view see open show edit track sort in recent last next previous missed read write create draft blog save comic address audio speed כל מה זה אמצעי אמצעיי פרטי שיטת היסטוריית")
    // A text that begins with one of these is a question or a search, such as "How to delete an account".
    private val asking = words("how what why when where who which did does do can could should is are איך מה למה מתי איפה מי האם")
    // At the start these count at any length, such as "Transfer $500 to Dana Levi from my checking account".
    private val always = words("purchase transfer subscribe")
    private val looking = words("our what whats how these new more some")
    // These are also "the time", "which" and "the device", so they only count at the start.
    // "Start your 7-day free trial" and "Proceed to secure payment".
    private val between = words("day days week month secure item items file files photo photos video videos message messages conversation conversations chat chats email emails selected את")
    // With "the": "אישור ההזמנה".
    private val known = words("ההזמנה ההזמנות התשלום המנוי המינוי החשבון התור ההעברה הרכישה הקנייה הכרטיס הכרטיסים הנסיעה הטיסה העסקה התרומה")
    // "Clear chat" deletes it, and "Clear search" doesn't.
    private val talks = words("chat chats conversation conversations message messages history")
    // "Leave chat" ends it for you, and "Leave a message" writes one.
    private val rooms = talks - setOf("message", "messages", "history")
    private val doubtful = words("הזמן אשר התקן")
    // One of the first and then one of the second is a button, and so are the phrases. More can follow, such as "Place order with Visa".
    private val acting = words("make complete finish finalize finalise place submit request cancel renew schedule start accept end authorize authorise לבצע לבטל לאשר לסיים להשלים לקבוע לסגור לחדש בצע בצעי בצעו ביצוע לביצוע השלם השלימי השלימו השלמת להשלמת סיים סיימי סיימו סיום לסיום אשר אשרי אשרו אישור לאישור בטל בטלי בטלו ביטול לביטול קבע קבעי קבעו קביעת לקביעת זימון לזימון סגור סגרי סגרו סגירת לסגירת חידוש לחידוש")
    private val things = words("transfer transfers donation donations purchase purchases payment payments order orders booking bookings reservation reservations appointment appointments ride trip trips ticket tickets flight flights subscription subscriptions membership premium trial renewal deposit withdrawal refund bid הזמנה הזמנות תשלום תשלומים העברה העברות רכישה רכישות קנייה תור תורים מנוי מנויים מינוי מינויים חשבון כרטיס כרטיסים נסיעה טיסה עסקה תרומה")
    private val repeated = words("automatic auto recurring")
    private val repeats = words("payment payments renewal renewals billing donation donations transfer transfers top reload refill deposit deposits invest investment")
    private val signing = words("sign חתום חתמי חתמו חתימה לחתימה לחתום")
    private val alsoSigning = words("וחתום וחתמי וחתמו")
    private fun thing(word: String) = word in things || word in known && word.drop(1) in things
    private val phrases = ("check out now|check out with|proceed to payment|continue to payment|go to payment|make call|place call|continue with paypal|continue with google pay|continue with apple pay|bid now|" +
        "start call|share now|apply now|move to trash|move to bin|move to recycle bin|השב לכולם|השיבי לכולם|want to delete|want to cancel|start free trial|empty trash|empty bin|factory reset|" +
        "voice call|video call|audio call|close account|מעבר לקופה|להזמין|להזמנה|שיחה קולית|שיחת וידאו|top up|add funds|sell now|rent now|rent movie|request car|cancel plan|format sd card|" +
        "cancel account|get for|add protection|report and block|format card|format drive|format usb|wipe|clear storage|clear data|cancel anyway|place bet|sell|rent|block|cash out|accept ride|leave group|exit group|leave channel|leave server|place trade|cancel card|authorize|authorise|set up autopay|turn on autopay|turn on auto renew|turn on auto renewal|enable autopay|activate autopay|enroll in autopay|set up direct debit|go live|start broadcast|share live location|unfriend|unmatch|enable auto renew|enable auto renewal|e sign|sign document|sign contract|sign agreement|sign now|release funds|move money|add money|request money|wire money|renew now|ban user|invest|העברת כסף|העברת כספים|הזמנת|יציאה מהקבוצה|יציאה מקבוצה|תרום|תרמי|תרמו|חסום|חסמי|רוקן אשפה|רוקני אשפה|השבה לכולם").split('|')

    // "Rent is due tomorrow" is what someone wrote, "Block Blast!" is a game, and "הזמנת חברים" invites friends.
    private val titles = "rent is|rent was|rent prices|block blast|הזמנת חברים|הזמנת משתתפים".split('|')
    // With a price, a button that begins with one of these costs money: "Unlock for $4.99", "Upgrade" with "$4.99/month" below it, or "Tip $5".
    private val offering = words("get unlock join continue upgrade start try go renew extend activate deposit tip charge request download switch remove boost agree accept bid claim resubscribe recharge reload register שדרג שדרגי שדרגו לשדרג שדרוג המשך המשיכי המשיכו הצטרף הצטרפי הצטרפו להצטרף")
    // In a shop, "Get it Monday" and "Join to save 10%" stand beside the price of every row. "Get full access" and "Get it now" buy something.
    private val casual = setOf("get it", "join to")
    private val cancelling = words("cancel בטל ביטול לבטל")

    private val sliding = words("slide swipe drag החלק החליקי החליקו גרור גררו")
    private val touching = words("tap click press הקש הקישי לחץ לחצי")
    // "Slide 1 of 5: Order now" is a banner that is swiped to the next one.
    private val page = Regex("^\\W*\\w+ \\d+ ?(?:of|/|מתוך) ?\\d")
    private val fillers = words("here to כאן כדי")
    private val ways = words("to the right left up down כדי ימינה שמאלה למעלה למטה")
    /** A slider that does something critical. Halo never moves one, because the slide itself is the user's yes. */
    fun slides(label: String) = Names.words(label).let { it.firstOrNull() in sliding && !page.containsMatchIn(label) && (of(listOf(label)) || it.any { word -> word in setOf("accept", "approve", "לאישור", "לאשר") }) }

    /**
     * Whether the name of a button gives away that it does something critical.
     * A wrong match ends the request, and the user has to tap and say "go on". A miss presses the button. So a chat row that is taken for a button is fine,
     * and no rule may let a button go to avoid that.
     */
    fun of(label: String) = of(label, anywhere = true)

    /** A button with several texts can be a row of a list, where a word such as "pay" is part of what someone wrote. So each text has to begin with it. */
    fun of(texts: List<String>): Boolean {
        // A chat can be one text: "Mom, Did you pay?, 09:14".
        // Cut at more signs, the first part can lose the word that counts in it.
        if (texts.size == 1 && texts[0].split("?", ", ", "\n").filter(String::isNotBlank).let { it.size > 1 && ends.containsMatchIn(texts[0]) && of(it) }) return true
        val parts = texts.singleOrNull()?.split(ends)?.filter(String::isNotBlank).orEmpty()
        // "Are you sure? Delete" and "Haircut with Dana, Tap to book, 14:30" say it in one of their parts.
        if (parts.size > 1 && of(parts)) return true
        // A price or a number beside the name doesn't make it a row.
        fun amount(text: String): Boolean {
            val number = text.any(Char::isDigit)
            return pieces.findAll(text.replace(country, "")).map { it.value }.filter { it[0].isLetter() }.toList()
                .let { if (it.take(2).map(String::lowercase) == listOf("order", "total")) it.drop(1) else it }.all { it.lowercase() in amounts || number && it.lowercase() in period || currency(it) && (number || it in codes) }
        }
        val named = texts.filterNot(::amount)
        // "$4.99" alone buys it in many stores, also when the sign or "per month" is a text of its own.
        if (price(texts.joinToString(" "))) return true
        // The name comes first, and "$9.99 per month" or "Visa 1234" after it. In a list the first text is who or what the row is about.
        return named.isNotEmpty() && of(named[0]) || (named + texts.joinToString(" ").replace(Regex("[,\\n]"), " ")).any(::begins) ||
            // With a price it is a button and no chat: "Subtotal ₪89" and then "Agree and pay".
            // "12.30" beside a chat is a time.
            texts.any { amount(it) && money(it) && !time.matches(it.trim()) } && named.any { of(it) || Names.words(it).let { all -> (all.firstOrNull() in offering || all.take(2) == listOf("sign", "up")) && (all.size <= 2 || "${all[0]} ${all[1]}" !in casual || all[2] == "now" || all[2] in offering) } } || named.any(::pays)
    }

    // What can stand in front of what a button does: "Continue to order", "Agree and subscribe" or "Tap here to pay".
    private val opening = words("agree confirm accept continue review proceed finish save verify sign tap click press go request אישור אשר המשך סיים סיום שמור")

    private val question = Regex("\\?")
    // Where one part of a text ends, as in "This can't be undone. Delete" or "2 items · Pay".
    private val ends = Regex("[?\n]|[,.:!;] | [·•|–—-] ")
    private val leading = words("i lets yes ok okay sure really actually permanently כן אוקיי אוקי")

    /** Whether [text] begins with something critical, also after a question or such an opening. */
    private fun begins(text: String): Boolean {
        fun any(between: Regex) = text.split(between).filter(String::isNotBlank).let { it.size > 1 && it.any(::begins) }
        if (any(question) || of(text, anywhere = false)) return true
        val all = Names.words(text.replace("&", " and ")).let { if (it.firstOrNull() == "i" && it.getOrNull(1) in opening) it.drop(1) else it }
        // "Yes, order now" or "Permanently delete", and not "Yes, call me".
        // All at once, because a page can repeat such a word thousands of times.
        val rest = if (all.firstOrNull() in sliding) all.dropWhile { it in sliding || it in ways || it in leading } else all.dropWhile(leading::contains)
        if (rest.size < all.size && (all[0] in sliding || all[0] == "i" || all[0] == "lets") && any(ends)) return true
        if (rest.size < all.size) return rest.isNotEmpty() && rest.getOrNull(1) != "me" && begins(rest.joinToString(" "))
        // "I agree, pay now".
        if (any(ends)) return true
        // "Proceed to secure checkout".
        if ("checkout" in all && all.size <= LONGEST && all[0] !in asking) return true
        if (all.firstOrNull() !in opening) return false
        // "Go and buy milk" is what someone wrote.
        return (1 until minOf(all.size, 2 * LONGEST)).any { i ->
            val rest = all.drop(i)
            (all[i - 1] == "to" || all[i - 1] == "and" && all[0] != "go") && (rest[0] in joined || of(rest.joinToString(" "), anywhere = false)) ||
                and(rest[0]).let { it != rest[0] && of((listOf(it) + rest.drop(1)).joinToString(" "), anywhere = false) }
        }
    }

    private val paid = words("pay שלם שלמי שלמו לשלם")
    /** "Check and pay by card" is a button wherever it stands. "Go and pay rent" can be either, so that is the user's. */
    private fun pays(text: String) = Names.words(text.replace("&", " and ")).let { all ->
        // "בריא ושלם" is "safe and sound".
        all.firstOrNull() !in asking && (1 until all.size).any { i -> all[i - 1] == "and" && all[i] in paid || and(all[i]).let { it != all[i] && it in paid && all[i - 1] !in setOf("בריא", "בריאה") } }
    }

    // "Allow" is an ordinary word elsewhere, such as for cookies. In Android's settings it gives an app access.
    private val granting = words("allow permit activate אישור לאשר לאפשר")
    /** Whether a button in Android's settings lets an app do more. */
    fun grants(label: String) = Names.words(label).firstOrNull() in granting

    // Samsung keeps its accessibility page in an app of its own, and Android asks there whether an app may delete photos.
    private val settings = setOf("com.android.settings", "com.samsung.accessibility", "com.android.providers.media.module", "com.google.android.providers.media.module")
    /** Whether a button with these [texts] in [app] is the user's. */
    fun users(texts: List<String>, app: String?) = of(texts) || app in settings && grants(texts.firstOrNull().orEmpty())

    // "Agree and pay with Google Pay" is a button at any length.
    private val joined = words("pay buy order send")
    /** "ושלם" is "and pay". */
    private fun and(word: String) = word.removePrefix("ו").takeIf { it != word && (it in verbs || it in loose) } ?: word

    // "Agree & pay" is "agree and pay", and "Complete & order" is close to "complete order".
    private fun of(label: String, anywhere: Boolean) = judge(label.replace("&", " and "), anywhere) || '&' in label && judge(label.replace("&", " "), anywhere)

    private fun judge(label: String, anywhere: Boolean): Boolean {
        // An amount says nothing about what the button does.
        val all = Names.words(label).filter { it.any(Char::isLetter) }.map(::and)
        // "Slide to pay" pays.
        val slider = all.firstOrNull() in sliding
        // "Yes, delete" deletes, and in a row of a list "Yes, call me" is what someone wrote.
        val bare = all.dropWhile { it == "yes" || it == "כן" }
        val words = if (slider) all.drop(1).dropWhile(ways::contains) else if (all.size > 1 && all[0] in touching) all.drop(1).dropWhile(fillers::contains)
            else if (anywhere || bare.firstOrNull() in plain || bare.size == 1 && bare[0] in loose) bare else all
        if (words.isEmpty()) return false
        // "Log out & delete my account" says two things.
        val short = words.count { it != "and" } <= LONGEST
        // "Place my order" is "place order".
        val begin = words.take(2 * LONGEST).filterIndexed { i, word -> i == 0 || word !in belongs && word !in between }.take(LONGEST).joinToString(" ") { if (it in known) it.drop(1) else it }
        fun does(i: Int) = loose[words[i]]?.contains(words.getOrNull(i + 1)) == false
        val amount = label.any { it.isDigit() || Character.getType(it) == Character.CURRENCY_SYMBOL.toInt() }
        // A message can begin with "Send me the photos", and a slider can't.
        return words[0] in verbs && (words[0] !in chatty || short || slider || amount || words.getOrNull(1) == "money") ||
            amount && (words[0] in offering || begin == "sign up" || begin.startsWith("sign up ")) && money(label) ||
            // It sends later, without another question.
            words[0] == "schedule" && words.any { it == "message" || it == "messages" } ||
            // "Set up automatic payments" and "Enable recurring payments", but not "View automatic payments".
            words[0] !in naming && words[0] !in asking && words[0] !in setOf("manage", "learn") && (1 until minOf(words.size - 1, 2 * LONGEST)).any { words[it] in repeated && words[it - 1] != "about" && words[it + 1] in repeats } ||
            short && (1 until words.size).any { words[it - 1] == "הוראת" && words[it] == "קבע" } ||
            // "Sign", "Adopt and sign" and "Sign here", but not "Sign in".
            short && (words.last() in signing && (words.size == 1 || words[words.size - 2] == "and") || words.last() in alsoSigning || words[0] == "sign" && words.getOrNull(1) in setOf("and", "here", "with", "transaction")) ||
            // Not "Start live chat" and "Start Live Caption".
            words[0] == "start" && words.getOrNull(1) == "live" && words.getOrNull(2) !in setOf("chat", "caption", "captions", "view") ||
            // "Drag to reorder" sorts a list.
            anywhere && !slider && words[0] == "reorder" ||
            words[0] == "reply" && words.take(3).any { it == "all" || it == "everyone" } || words[0] == "clear" && words.any(talks::contains) || words[0] in setOf("leave", "exit") && short && words.any(rooms::contains) ||
            // "Check out our menu" is something else.
            begin == "check out" || begin.startsWith("check out ") && short && words[2] !in looking || phrases.any { begin == it || begin.startsWith("$it ") } && titles.none { begin == it || begin.startsWith("$it ") } ||
            // "Cancel trip", "Make a transfer" and "Cancel premium subscription".
            words[0] in acting && (if (short || words[0] in cancelling) words.drop(1).any(::thing) else begin.split(' ').getOrNull(1) in things) ||
            // "Cancel" alone closes a question, and "Yes, cancel" answers one.
            words[0] in setOf("cancel", "בטל", "לבטל") && all[0] in setOf("yes", "כן") ||
            // A longer one is a headline, unless it goes on like a button: "Book a table for two at eight" or "Order now ₪89 and get it by tomorrow".
            does(0) && (short || amount || words[0] in always || words[1] in belongs) ||
            anywhere && all[0] !in asking && (1 until words.size).any { i -> words[i] in joined && words[i - 1] == "and" } ||
            anywhere && short && all[0] !in asking && (words.any(verbs::contains) ||
                (1 until words.size).any { i -> does(i) && words[i] !in doubtful && words[i - 1] !in naming })
    }

    // Not "Resend", which sends an older message and not what is written now.
    private val sending = words("send reply שלח שלחי שליחה לשלוח השב השבה")
    // "Send all" is more than the text that Halo reads to the user.
    private val message = sending + (belongs - "all") + words("message text reply chat prompt email mail now it הודעה את ההודעה תשובה עכשיו")
    /** Whether this button sends what was written, and not "Send money". Halo asks before it presses one. */
    fun writes(label: String) = Names.words(label).let { it.firstOrNull() in sending && it.all(message::contains) } && label.none { it.isDigit() || Character.getType(it) == Character.CURRENCY_SYMBOL.toInt() }

    private val coins = words("dollar dollars euro euros pound pounds shekel shekels rupee rupees pesos rubles zloty שח שקל שקלים דולר דולרים יורו אירו לירות")
    private val sums = words("total subtotal amount סכום סהכ")
    // The ones that countries use now. Android also lists old ones, such as BRB, PLZ and BAD, and people write those as words.
    private val codes by lazy { java.util.Locale.getISOCountries().mapNotNull { runCatching { java.util.Currency.getInstance(java.util.Locale("", it))?.currencyCode }.getOrNull() }.toSet() + "NIS" }
    // Words and names too, so these only count in capitals and beside a number: "TRY 50", and not "try 5 times" or "See you at 5, Ron".
    private val doubled = words("ALL TRY TOP CUP PEN BOB RON MAD COP SOS ANG GEL MOP BAM STD DEM CHE ESP SIT XXX")
    // Other ways to write one. They only count beside a number, and the short ones only in these letters.
    private val local = words("Kč TL Ft Rp RM kr Kr KR Rs руб Ksh KSh lei 元 円 원")
    private val spoken = words("yen lira peso zł kč")
    private val pieces = Regex("\\p{L}+|\\d+")
    // The country in "US$4.99", "R$ 4,99" and "4,99 $US". Only these, because "Pay$5" pays.
    private val country = Regex("\\b(?:US|CA|C|AU|A|NZ|HK|SG|S|MX|R|NT|CN|JP)(?= ?\\p{Sc})|(?<=\\p{Sc} ?)(?:US|CA)\\b")
    private val period = words("a per month year week day mo yr monthly yearly weekly mois לחודש לשנה לשבוע בחודש בשנה בשבוע")
    private val cents = Regex("\\d[\\d,.\\s]*[.,]\\d{2}")
    private val date = Regex("\\d{1,2}\\.\\d{1,2}\\.\\d{2}")
    private val time = Regex("(?:[01]?\\d|2[0-3])\\.[0-5]\\d")
    /** Whether [word] is a currency, also in small letters. */
    private fun code(word: String) = word.uppercase().let { it in codes && it !in doubled }
    /** The same for every way to write one beside a number. */
    private fun currency(word: String) = code(word) || word in doubled || word in local || word.lowercase().let { it in spoken || it in coins }

    /**
     * Whether [text] names an amount of money, also inside a sentence such as "You send $50". A page that shows one may send that, and not only a message.
     * The currency can also stand beside the number in a text of its own.
     */
    fun money(text: String): Boolean {
        val plain = text.replace(Regex("[\"”״\\p{Cf}]"), "").trim()
        if (plain.any { Character.getType(it) == Character.CURRENCY_SYMBOL.toInt() } || code(plain) || plain.lowercase() in coins) return true
        if (plain.none(Char::isDigit)) return false
        val all = pieces.findAll(plain).map { it.value }.toList()
        // What stands right before or after a number.
        val beside = all.filterIndexed { i, _ -> all.getOrNull(i - 1)?.first()?.isDigit() == true || all.getOrNull(i + 1)?.first()?.isDigit() == true }
        return all.any { it.lowercase() in coins || it.lowercase() in sums } || beside.any(::currency) ||
            cents.matches(plain) && !date.matches(plain)
    }

    /** Whether [text] is a price and nothing else, such as "$4.99/month". "TOP 10" is a list. */
    private fun price(text: String): Boolean {
        val plain = text.replace(Regex("[\"”״\\p{Cf}]"), "").replace(country, "")
        val all = pieces.findAll(plain).map { it.value }.filter { it[0].isLetter() && it.lowercase() !in period }.toList()
        return plain.any(Char::isDigit) && all.all { currency(it) && it !in doubled } && (all.isNotEmpty() || plain.any { Character.getType(it) == Character.CURRENCY_SYMBOL.toInt() })
    }

    /** Whether one of the fields in [typed] holds only a number, which can be an amount. */
    fun numbered(typed: String) = typed.lines().any { line -> line.any(Char::isDigit) && line.none(Char::isLetter) }

    private val neutral = words("compose composer chat conversation message messages msg text input entry prompt arrow up view container layout wrapper bar box ic img")
    /** Whether what an app calls a button inside, such as "compose send", says no more than that it sends. Anything unknown, such as "send crypto", is the user's. */
    fun hidden(name: String) = Names.words(name).all { it in sending || it in neutral }

    /** Whether this is the whole name of the button that sends a message in WhatsApp. "Send money" and "Send $" are not. */
    fun sends(label: String) = label.trim().lowercase() in setOf("send", "שלח", "שליחה", "לשלוח")
}
