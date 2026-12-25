package inc.`fun`.joyride

/**
 * A request so simple that Halo does it at once, without a picture or a model. [app] is empty unless [verb] is "open".
 * Only a sentence that is nothing else counts. The model gets all others, because a wrong guess is worse than a slow answer.
 */
internal data class Instant(val verb: String, val app: String = "") {
    /** Every name that this can mean, because an app can be called "Notes For Me": "notes", "notes for me" and "notes for me please". */
    var names = listOf(app)
        private set

    companion object {
        private const val BEFORE = "(?:(?:hey|hi|ok|okay|halo|please|now|can you|could you|היי|הלו|היילו|אוקיי|אוקי|בבקשה|עכשיו|אתה יכול|את יכולה|תוכל|תוכלי) )*"
        private const val AFTER = "(?: (?:please|now|for me|thanks|thank you|בבקשה|עכשיו|תודה))*"
        private const val RETURN = "תחזור|תחזרי|חזור|חזרי|לחזור|תלך|תלכי|לך|לכי"
        private fun only(words: String, after: String = AFTER) = Regex("$BEFORE(?:$words)$after")

        // Not "take me home", which is a way to drive, and not "home page", which is a website's.
        private const val HOME = "go home|(?:(?:go|go back|back|return|take me|take me back) to )?(?:the |my )?home ?screen|(?:(?:$RETURN|קח אותי|קחי אותי) )?(?:ל|אל )?מסך ה?בית"
        private const val BACK = "go back|(?:$RETURN) אחורה"
        private val home = only(HOME)
        private val back = only(BACK)
        // Without "now", because that can belong to the name, such as "Weather Now".
        private val open = only("(?:(?:open up|open|launch)|(?:תפתח|תפתחי|פתח|פתחי|לפתוח)(?: לי)?) (?:את )?(.+?)", "((?: (?:please|for me|thanks|thank you|בבקשה|תודה))*)")

        // ponytail: the everyday apps in the two languages Halo speaks, as they sound. Add a row when another one is missed.
        // Not "Google Calendar" for "Calendar", because that can be another company's.
        private val rows = listOf("clock שעון", "camera מצלמה", "calculator מחשבון", "calendar יומן לוחשנה", "photos תמונות", "gallery גלריה",
            "messages הודעות", "phone טלפון", "contacts אנשיקשר אנשיהקשר", "settings הגדרות", "maps מפות", "files קבצים",
            "whatsapp וואטסאפ ווטסאפ וואצאפ ווצאפ", "youtube יוטיוב", "gmail גימייל", "chrome googlechrome כרום", "spotify ספוטיפיי ספוטיפי", "waze ווייז וויז",
            "instagram אינסטגרם", "facebook פייסבוק", "telegram טלגרם", "netflix נטפליקס").map { it.split(' ').toSet() }

        private val extra = Regex("^(?:the |my |ה?אפליקציה |ה?אפליקציית )|(?: app| application)$")
        // Without spaces, because "you tube" is heard as often as "YouTube".
        private fun plain(name: String) = Names.words(name).joinToString(" ").replace(extra, "").replace(" ", "")

        /** Whether [heard] is the name [label], also in the other language. "השעון" is "שעון" with "the". */
        fun same(heard: String, label: String): Boolean {
            val name = plain(label)
            val said = plain(heard).let { listOf(it, it.removePrefix("ה")) }
            return name.isNotEmpty() && (name in said || rows.any { name in it && said.any(it::contains) })
        }

        /** What [speech] asks for. Whether there is such an app is not known yet. */
        fun read(speech: String): Instant? {
            val said = Names.words(speech).joinToString(" ")
            return when {
                home.matches(said) -> Instant("home")
                back.matches(said) -> Instant("back")
                else -> open.matchEntire(said)?.let { found -> Instant("open", found.groupValues[1]).also { wish ->
                    wish.names = found.groups[2]!!.value.trim().split(' ').filter(String::isNotEmpty).runningFold(wish.app) { name, word -> "$name $word" }
                } }
            }
        }

        private val anything = Regex("anything|everything|something|apps?|ה?אפליקציה|ה?אפליקציות|כלום|משהו|הכול|הכל|דבר")
        private val opening = Regex("open(?:s|ed|ing)?|launch(?:es|ed|ing)?|ש?פות[חל]\\S*|ל?פתוח|[תי]?פתחי?|פתיחה")
        private val asking = Regex("ask|asks|asking|confirm|check|permission|ת?שאלי?|לשאול|אישור|רשות|לאשר")
        private val limits = Regex("before|never|dont|do|not|no|without|unless|always|first|לפני|אל|לא|בלי|תמיד|קודם")
        // "The gym is open until nine" is no limit, and "open only after my okay" is one.
        private val ends = Regex("until|only|עד|רק")
        private val only = Regex("only|רק")
        private val homes = Regex("home|[הבל]?בית|הביתה")
        private val backs = Regex("back|אחורה|חזור|חזרה|תחזור|תחזרי")
        // Many people save these, and they change nothing about "go home".
        private val address = Regex("(?<!\\p{L})(?:home address|from home|כתובת ה?בית|מהבית)(?!\\p{L})")
        // "בשעון" is "in the clock".
        private val prefix = Regex("^[הבלמשכו]")

        /**
         * Whether the user's [notes] or [workflows] can be about this, such as "music means Spotify". Those are for the model, which knows
         * them all. When in doubt they are, because that only takes longer. [label] is what the app is called on the phone. Not for the main thread.
         */
        fun Instant.taught(label: String, notes: List<String>, workflows: List<String> = emptyList()): Boolean {
            fun about(text: String): Boolean {
                val words = Names.words(text)
                if (verb != "open") return Names.words(words.joinToString(" ").replace(address, "")).any((if (verb == "home") homes else backs)::matches)
                return (1..maxOf(3, Names.words(label).size)).any { size -> words.windowed(size).any { run ->
                    run.joinToString(" ").let { listOf(it, it.replace(prefix, "")) }.any { same(it, label) || same(it, app) || same(app, it) } } }
            }
            // "Never open anything without my okay", or "always ask first".
            fun limited(note: String) = Names.words(note).let { words ->
                val asks = words.any(asking::matches)
                val general = words.any(anything::matches)
                val beside = words.zipWithNext().any { (a, b) -> only.matches(a) && opening.matches(b) || opening.matches(a) && only.matches(b) }
                (asks || beside || words.any(limits::matches) || general && words.any(ends::matches)) && (general || verb == "open" && words.any(opening::matches)) ||
                    asks && words.any { it == "first" || it == "קודם" }
            }
            return notes.any { about(it) || limited(it) } || workflows.any(::about)
        }

        // Not at every space: the status bar always says something like "Phone three bars".
        private val parts = Regex("[,:()\\n\\d]|(?<!\\p{L})(?:button|tab|icon|menu|open|go to|show|כפתור|לחצן|כרטיסייה|תפריט|סמל|פתח|פתיחת|מעבר אל)(?!\\p{L})", RegexOption.IGNORE_CASE)
        /** Whether [text] on a page is a button or tab called [label], such as "Messages, 3 unread". */
        fun shows(text: String, label: String) = same(text, label) || text.split(parts).any { same(it, label) }
    }
}
