package inc.`fun`.joyride.skydive

import android.graphics.Rect
import inc.`fun`.joyride.Names

/** What the app says about the thing under a touch. [label] is empty when it says nothing. */
internal data class Button(val label: String, val spot: Rect)

/** The text of one window. */
internal class Texts(private val window: Rect, private val app: Boolean, private val all: List<Pair<Rect, String>>) {
    companion object {
        private val time = Regex("\\b\\d{1,2}(?::\\d{2}){1,2}\\b")
        // What a chat shows about the other person comes and goes by itself. "Online Pharmacy" is a name.
        private val status = Regex("(?i)(?:(?:.+ is )?typing|online|recording audio|מחובר|מחוברת|מקליד|מקלידה)[.… ]*|(?:last seen|נראה לאחרונה|נראתה לאחרונה) .*")
        /** Whether two texts say the same after [ms]. Only a clock may have run on, by a minute or by the seconds it shows. */
        fun alike(a: String, b: String, ms: Long): Boolean {
            if (a == b) return true
            if (a.replace(time, "#") != b.replace(time, "#")) return false
            return time.findAll(a).zip(time.findAll(b)).all { (x, y) ->
                fun value(text: String) = text.split(':').fold(0L) { all, part -> all * 60 + part.toLong() }
                value(y.value) - value(x.value) in 0..(if (x.value.count { it == ':' } == 2) ms / 1_000 + 2 else ms / 60_000 + 1)
            }
        }

        /**
         * Whether a page is still the one the user agreed to. Nothing may be gone, new, moved, ticked or chosen since then,
         * because any of it can be who gets the message. Only clocks and a chat's status run on.
         * ponytail: a page that moves by itself, such as one with a carousel, always counts as changed. Then Halo asks again.
         */
        fun still(before: List<String>, now: List<String>, ms: Long): Boolean {
            val old = before.filterNot(status::matches)
            val new = now.filterNot(status::matches)
            return old.size == new.size && old.indices.all { alike(old[it], new[it], ms) }
        }

        /** The texts of the apps on the screen from top to bottom, without the keyboard and the status bar. */
        fun page(windows: List<Texts>) = windows.filter { it.app }.flatMap { window ->
            window.all.sortedWith(compareBy({ it.first.top }, { it.first.left })).map { it.second } }

        /** All text at the height of this point, such as the name of the thing that a checkbox or a Delete button belongs to. */
        fun row(windows: List<Texts>, x: Int, y: Int) = windows.firstOrNull { it.window.contains(x, y) }?.all.orEmpty()
            .filter { (spot, _) -> y in spot.top until spot.bottom }.joinToString("\n") { it.second }
    }
}

/** What Halo asks before it touches something critical. [spot] is the button, when there is one. */
internal class Card(val title: Line, val place: String, val text: String, val yes: Line, val no: Line = Phrases.cancel,
    val spot: Rect? = null,
    /** Whether a spoken yes can not count, such as for an emoji. */
    val tapOnly: Boolean = false,
    /** Learns the answer that was given by touch, or why there was none. A spoken answer closes the card without this. */
    val answered: (Answer) -> Unit) {
    enum class Answer { YES, NO, LATE, CHANGED }
}

/** Buttons that send, submit, post, pay, order, book, call or delete. Halo presses only [SEND] and [POST], after a yes. The rest is the user's. */
internal enum class Critical {
    SEND, POST, PAY, DELETE, OTHER;

    companion object {
        // Longer text is a message or a headline that only starts with such a word.
        private const val LONGEST = 5
        // ponytail: English and Hebrew only. A server's model flags other languages itself. Add words here when more are needed.
        private val first = mapOf(
            SEND to "send resend שלח שלחי שלחו שליחה שליחת לשלוח",
            POST to "publish tweet פרסם פרסמי פרסום לפרסם",
            PAY to "pay buy purchase donate checkout שלם שלמי שלמו לשלם לתשלום קנה קני קנו לקנות לקנייה רכוש לרכישה רכישה",
            DELETE to "delete erase מחק מחקי מחקו מחיקה מחיקת למחוק",
            OTHER to "submit transfer unsubscribe הגש הגשה להגיש העבר"
        ).flatMap { (kind, words) -> words.split(' ').map { it to kind } }.toMap()
        // These are also ordinary words, such as in "Order history", so all of the label has to match.
        private val whole = mapOf(
            PAY to "check out|proceed to checkout|place order|place your order|order|order now|confirm order|confirm payment|confirm purchase|confirm pay|" +
                "confirm and pay|continue to payment|subscribe|הזמן|הזמיני|הזמן עכשיו|להזמין|להזמנה|בצע הזמנה|ביצוע הזמנה|שליחת הזמנה|למעבר לתשלום|מעבר לתשלום",
            POST to "post|post now|post all|share now",
            DELETE to "remove|discard|empty trash|empty bin|reset|factory reset|erase all data|הסר|הסרה|להסיר|איפוס",
            OTHER to "book|book now|book it|reserve|reserve now|confirm|confirm booking|place bid|apply now|" +
                "call|call now|voice call|video call|audio call|אשר|אשרי|שריין|הזמן מקום|התקשר|חייג|שיחה קולית|שיחת וידאו"
        ).flatMap { (kind, labels) -> labels.split('|').map { it to kind } }.toMap()

        // More can follow these, such as "Order now with Visa". "Check out our menu" is something else.
        private val starts = whole.filterKeys { ' ' in it && it != "check out" }
        private const val COIN = "dollars?|usd|euros?|eur|pounds?|gbp|shekels?|nis|ils|שקלים|שקל|ש[\"״]ח|דולרים|דולר|אירו|יורו"
        // "24.12.2026" is a date.
        private val price = Regex("\\p{Sc}\\s*[.,]?\\d|\\d\\s*\\p{Sc}|(?<!\\p{L})(?:$COIN)\\s*\\d|\\d\\s*(?:$COIN)(?!\\p{L})|(?<![\\d.,/])\\d+(?:,\\d{3})*[.,]\\d{2}(?!\\d|[./]\\d)", RegexOption.IGNORE_CASE)
        private val sum = Regex("\\P{L}*\\d\\P{L}*(?:$COIN)?\\P{L}*", RegexOption.IGNORE_CASE)
        private val goods = "money cash payment payments gift tip order donation funds crypto bitcoin כסף תשלום מתנה הזמנה תרומה".split(' ').toSet()

        private val calls = setOf("call", "התקשר", "התקשרי", "חייג", "חייגי")
        private val aboutCalls = "log logs history settings forwarding waiting recording recordings details list of".split(' ').toSet()

        private val sliding = "slide swipe drag החלק החליקי החליקו גרור גררו".split(' ').toSet()
        /** A slider that does something critical. Halo never moves one, because the slide itself is the user's yes. */
        fun slides(label: String) = Names.words(label).firstOrNull() in sliding && (of(label) != null || Names.words(label).any { it in setOf("confirm", "accept", "approve", "לאישור", "לאשר") })

        /**
         * Whether a button that sends or posts surely does that with a message, and not with money. Something has to be typed,
         * and neither the [label] nor the [page] may name a price. A field that holds only a short number is an amount.
         * ponytail: a chat that mentions a price counts as money too. Then the user taps Send.
         */
        fun writes(label: String, fields: List<String>, page: List<String>) = fields.any(String::isNotBlank) &&
            label.none(Char::isDigit) && Names.words(label).none(goods::contains) && (page + fields).none(price::containsMatchIn) &&
            // A longer number is a phone number.
            fields.none { it.count(Char::isDigit) < 7 && sum.matches(it.trim()) }

        fun of(label: String): Critical? {
            // An amount says nothing about what the button does.
            val all = Names.words(label).filter { it.any(Char::isLetter) }
            // "Slide to pay" pays.
            val words = if (all.firstOrNull() in sliding) all.drop(1).dropWhile { it in setOf("to", "the", "right", "left", "up", "down", "כדי", "ימינה", "שמאלה", "למעלה", "למטה") } else all
            if (words.isEmpty()) return null
            val begin = words.take(LONGEST + 1).joinToString(" ")
            starts.entries.firstOrNull { (label, _) -> begin == label || begin.startsWith("$label ") }?.let { return it.value }
            val kind = first[words[0]] ?: whole[begin].takeIf { words.size <= LONGEST } ?: OTHER.takeIf { words[0] in calls && words.getOrNull(1) !in aboutCalls }
                // "Order history" is no order, and "Order for $20" is one.
                ?: whole[words[0]].takeIf { price.containsMatchIn(label) }
            // A message can begin with these: "Send me the photos when you are home". A slider can't.
            return kind.takeIf { kind != SEND && kind != POST || words.size <= LONGEST || words.size < all.size }
        }
    }
}
