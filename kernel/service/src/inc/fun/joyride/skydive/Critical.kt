package inc.`fun`.joyride.skydive

import android.graphics.Rect
import inc.`fun`.joyride.Names

/** What the app says about the thing under a touch. [label] is empty when it says nothing. */
internal data class Button(val label: String, val spot: Rect,
    /** The window it is in, or null for a key of the keyboard, which belongs to the focused app. */
    val window: Int? = null,
    /** False when the app answered too slowly to say what stands there. */
    val known: Boolean = true)

/** The text of one window. */
internal class Texts(private val window: Rect, private val all: List<Pair<Rect, String>>,
    /** Whether there was more than Halo reads, so nobody knows what the rest says. */
    val cut: Boolean = false) {
    companion object {
        private val time = Regex("\\b\\d{1,2}(?::\\d{2}){1,2}\\b")
        /** Whether two texts say the same after [ms]. Only a clock may have run on, by a minute or by the seconds it shows. */
        fun alike(a: String, b: String, ms: Long): Boolean {
            if (a == b) return true
            if (a.split(time) != b.split(time)) return false
            return time.findAll(a).zip(time.findAll(b)).all { (x, y) ->
                fun value(text: String) = text.split(':').fold(0L) { all, part -> all * 60 + part.toLong() }
                value(y.value) - value(x.value) in 0..(if (x.value.count { it == ':' } == 2) ms / 1_000 + 2 else ms / 60_000 + 1)
            }
        }

        /** What stands beside a button that Halo only circles. A time there may run on. */
        fun timeless(row: String) = row.replace(time, "#")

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
 * Buttons that send, submit, post, pay, order, book, call or delete. Halo never presses them. The only exception is Send in WhatsApp,
 * for a message that the user already agreed to.
 */
internal object Critical {
    // Longer text is a message or a headline that only has such a word in it.
    private const val LONGEST = 5
    private fun words(text: String) = text.split(' ').toSet()
    // ponytail: English and Hebrew only. A model flags other languages itself. Add words here when more are needed.
    // A message can begin with these: "Send me the photos when you are home".
    private val chatty = words("send resend publish tweet שלח שלחי שלחו שליחה שליחת לשלוח פרסם פרסמי פרסום לפרסם")
    // Anywhere in a short label, such as "Agree and pay", or at the start of a long one.
    private val verbs = chatty + words("pay buy donate checkout delete erase uninstall submit unsubscribe confirm reserve withdraw deactivate " +
        "שלם שלמי שלמו לשלם לתשלום קנה קני קנו לקנות לקנייה רכוש לרכישה רכישה מחק מחקי מחקו מחיקה מחיקת למחוק הגש הגשה להגיש העבר משיכה למשוך")
    // At the start, whatever follows, except where the word is a noun as in "Order history".
    private val loose = mapOf(
        "order" to "history details status number summary id tracking of by total updates",
        "book" to "club clubs store shop review reviews of title series cover list lists",
        "post" to "office code codes history malone", "purchase" to "history", "transfer" to "history", "remove" to "ads", "reset" to "zoom view filter filters",
        "discard" to "", "subscribe" to "", "call" to "log logs history settings forwarding waiting recording recordings details list of",
        "הזמן" to "שלי שלך שנותר הנותר עבר שעבר", "הזמיני" to "", "הסר" to "", "הסרה" to "", "הסרת" to "", "להסיר" to "", "איפוס" to "", "אשר" to "", "אשרי" to "", "שריין" to "",
        "התקשר" to "", "התקשרי" to "", "חייג" to "", "חייגי" to ""
    ).mapValues { (_, nouns) -> words(nouns) - "" }
    private val belongs = words("a an the this your my all")
    // More can follow these, such as "Place order with Visa".
    private val phrases = ("place order|place your order|place bid|proceed to payment|continue to payment|go to payment|complete purchase|complete order|complete payment|" +
        "share now|apply now|empty trash|empty bin|factory reset|voice call|video call|audio call|close account|cancel subscription|cancel order|cancel booking|" +
        "להזמין|להזמנה|בצע הזמנה|ביצוע הזמנה|השלם הזמנה|השלמת הזמנה|בצע תשלום|ביצוע תשלום|השלמת תשלום|אישור הזמנה|אישור תשלום|אישור העברה|קבע תור|קביעת תור|" +
        "סגירת חשבון|ביטול מנוי|ביטול הזמנה|שיחה קולית|שיחת וידאו").split('|')

    private val sliding = words("slide swipe drag החלק החליקי החליקו גרור גררו")
    private val ways = words("to the right left up down כדי ימינה שמאלה למעלה למטה")
    /** A slider that does something critical. Halo never moves one, because the slide itself is the user's yes. */
    fun slides(label: String) = Names.words(label).let { it.firstOrNull() in sliding && (of(label) || it.any { word -> word in setOf("accept", "approve", "לאישור", "לאשר") }) }

    /**
     * Whether the name of a button gives away that it does something critical.
     * A wrong match ends the request, and the user has to tap and say "go on". A miss presses the button.
     */
    fun of(label: String): Boolean {
        // An amount says nothing about what the button does.
        val all = Names.words(label).filter { it.any(Char::isLetter) }
        // "Slide to pay" pays.
        val words = if (all.firstOrNull() in sliding) all.drop(1).dropWhile(ways::contains) else all
        if (words.isEmpty()) return false
        val short = words.size <= LONGEST
        val begin = words.take(LONGEST).joinToString(" ")
        return short && words.any(verbs::contains) || words[0] in verbs && (words[0] !in chatty || words.size < all.size) ||
            // "Check out our menu" is something else.
            begin == "check out" || phrases.any { begin == it || begin.startsWith("$it ") } ||
            loose[words[0]]?.contains(words.getOrNull(1)) == false && (short || words[1] in belongs)
    }

    /** Whether a button in a chat sends the message, by its whole name. "Send money" does not. */
    fun sends(label: String) = Names.words(label).joinToString(" ") in setOf("send", "send message", "שלח", "שליחה", "לשלוח", "שלח הודעה", "שליחת הודעה")
}
