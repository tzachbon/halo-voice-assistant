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
        private val runsOut = Regex("(?i)\\b(?:left|remaining|ends?|expires?|expiring|closes)\\b|נותר|נשאר|מסתיים|יפוג")
        private fun money(text: String) = text.any(Char::isDigit) && (LiveTurns.currencies(text).isNotEmpty() || Regex("\\d[.,]\\d{2}(?!\\d)").containsMatchIn(text))

        /**
         * Whether two texts say the same after [ms]. A clock may have run on by a minute, and a countdown down.
         * ponytail: a countdown is known by a word beside it, such as "left". Any other time could be a booking.
         */
        fun alike(a: String, b: String, ms: Long): Boolean {
            if (a == b) return true
            if (a.replace(time, "#") != b.replace(time, "#")) return false
            return time.findAll(a).zip(time.findAll(b)).all { (x, y) ->
                fun value(text: String) = text.split(':').fold(0L) { all, part -> all * 60 + part.toLong() }
                val on = value(y.value) - value(x.value)
                on == 0L || on in 0..(if (x.value.count { it == ':' } == 2) ms / 1_000 + 2 else ms / 60_000 + 1) || runsOut.containsMatchIn(a) && -on in 0..ms / 1_000 + 2
            }
        }

        /**
         * Whether everything that stood on a page still does, in the same order, and no other amount. A total or a name can stand far from
         * its button, and two amounts can change places.
         * ponytail: a page that moves by itself, such as one with a carousel, always counts as changed. Then Halo asks again.
         */
        fun still(before: List<String>, now: List<String>, ms: Long): Boolean {
            var at = 0
            for (text in before) {
                if (status.matches(text)) continue
                while (at < now.size && !alike(text, now[at], ms)) if (money(now[at++])) return false
                if (at++ >= now.size) return false
            }
            return now.drop(at).none(::money)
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
    /** Learns the answer that was given by touch, or why there was none. A spoken answer closes the card without this. */
    val answered: (Answer) -> Unit) {
    enum class Answer { YES, NO, LATE, CHANGED }
}

/** Buttons that send, submit, post, pay, order, book, call or delete. */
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
        private val starts = whole.filter { (label, kind) -> kind == PAY && ' ' in label && label != "check out" }
        private val calls = setOf("call", "התקשר", "התקשרי", "חייג", "חייגי")
        private val aboutCalls = "log logs history settings forwarding waiting recording recordings details list of".split(' ').toSet()

        private val sliding = "slide swipe drag החלק החליקי החליקו גרור גררו".split(' ').toSet()
        /** A slider that does something critical. Halo never moves one, because the slide itself is the user's yes. */
        fun slides(label: String) = Names.words(label).firstOrNull() in sliding && (of(label) != null || Names.words(label).any { it in setOf("confirm", "accept", "approve", "לאישור", "לאשר") })

        /** The numbers in a text, each as a whole. "250" is not "1,250". */
        fun amounts(text: String) = Regex("(?<![\\p{L}\\d])[.,]\\d+|\\d+(?:[.,:/]\\d+)*").findAll(text)
            .map { if (it.value[0].isDigit()) it.value.replace(Regex(",(?=\\d{3}(?!\\d))"), "") else "0." + it.value.drop(1) }.toSet()

        /** Whether [all] has each of [some]. "1900.00" is "1900". */
        fun within(all: Set<String>, some: Set<String>): Boolean {
            fun plain(numbers: Set<String>) = numbers.map { it.removeSuffix(".00").removeSuffix(",00") }
            return plain(all).containsAll(plain(some))
        }

        private const val NUMBER = "[.,]?\\d+(?:[.,]\\d+)*"
        private const val COIN = "[$€£₪]|dollars?|usd|euros?|eur|pounds?|gbp|shekels?|nis|ils|שקל|ש[\"״]ח|דולר|אירו|יורו"
        private val prices = Regex("(?:$COIN)\\s*($NUMBER)|($NUMBER)\\s*(?:$COIN)|(\\d[\\d,]*[.,]\\d{2})(?!\\d)|(?:total|amount|price|sum|סה[\"״]כ|סך הכל|מחיר|סכום)\\D{0,4}($NUMBER)", RegexOption.IGNORE_CASE)
        /** Only the numbers that are money. "2 pizzas" is none. */
        fun prices(text: String) = prices.findAll(text).flatMap { amounts(it.value) }.toSet()

        fun of(label: String): Critical? {
            // An amount says nothing about what the button does.
            val all = Names.words(label).filter { it.any(Char::isLetter) }
            // "Slide to pay" pays.
            val words = if (all.firstOrNull() in sliding) all.drop(1).dropWhile { it in setOf("to", "the", "right", "left", "up", "down", "כדי", "ימינה", "שמאלה", "למעלה", "למטה") } else all
            if (words.isEmpty()) return null
            (2..words.size).firstNotNullOfOrNull { starts[words.take(it).joinToString(" ")] }?.let { return it }
            val kind = first[words[0]] ?: whole[words.joinToString(" ")] ?: OTHER.takeIf { words[0] in calls && words.getOrNull(1) !in aboutCalls }
            // "Pay $89 to" and a long name is still a button.
            return kind.takeIf { words.size <= LONGEST || it == PAY && (words.size < all.size || prices(label).isNotEmpty()) }
        }

        private val plain = "send post publish pay delete erase שלח שלחי שליחה לשלוח פרסם פרסמי פרסום לפרסם שלם שלמי לשלם לתשלום מחק מחקי מחיקה למחוק".split(' ').toSet()
        /** Whether [question] already says all that [label] does. "Pay now?" does not for "Subscribe". */
        fun says(question: String, label: String) = Names.words(label).let { it.size == 1 && (it[0] in plain || it[0] in Names.words(question)) }

        /** What a model's own [question] is about, by the verb it begins with. */
        fun asks(question: String): Critical? = Names.words(question).let { if (it.isEmpty()) null else first[it[0]] ?: whole[it.joinToString(" ")] ?: whole[it[0]] }
    }
}
