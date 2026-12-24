package inc.`fun`.joyride

/**
 * A request so simple that Halo does it at once, without a picture or a model. [app] is empty unless [verb] is "open".
 * Only a sentence that is nothing else counts. The model gets all others, because a wrong guess is worse than a slow answer.
 */
internal data class Instant(val verb: String, val app: String = "") {
    companion object {
        private const val BEFORE = "(?:(?:hey|hi|ok|okay|halo|please|now|can you|could you|היי|הלו|היילו|אוקיי|אוקי|בבקשה|עכשיו|אתה יכול|את יכולה|תוכל|תוכלי) )*"
        private const val AFTER = "(?: (?:please|now|for me|thanks|thank you|בבקשה|עכשיו|תודה))*"
        private const val RETURN = "תחזור|תחזרי|חזור|חזרי|לחזור|תלך|תלכי|לך|לכי"
        private fun only(words: String) = Regex("$BEFORE(?:$words)$AFTER")

        // Not "take me home", which is a way to drive, and not "home page", which is a website's.
        private const val HOME = "go home|(?:(?:go|go back|back|return|take me|take me back) to )?(?:the |my )?home ?screen|(?:(?:$RETURN|קח אותי|קחי אותי) )?(?:ל|אל )?מסך ה?בית"
        private const val BACK = "go back|(?:$RETURN) אחורה"
        private val home = only(HOME)
        private val back = only(BACK)
        private val open = only("(?:(?:open up|open|launch)|(?:תפתח|תפתחי|פתח|פתחי|לפתוח)(?: לי)?) (?:את )?(.+?)")

        // ponytail: the everyday apps in the two languages Halo speaks, as they sound. Add a row when another one is missed.
        private val rows = listOf("clock שעון", "camera מצלמה", "calculator מחשבון", "calendar googlecalendar יומן לוחשנה", "photos googlephotos תמונות", "gallery גלריה",
            "messages הודעות", "phone טלפון", "contacts אנשיקשר אנשיהקשר", "settings הגדרות", "maps googlemaps מפות גוגלמפות", "files קבצים",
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
                else -> open.matchEntire(said)?.let { Instant("open", it.groupValues[1]) }
            }
        }

        private val all = Regex("apps?|ה?אפליקצי(?:ה|ות|ית)")
        private val anything = Regex("anything|everything|something|כלום|משהו|הכול|הכל|דבר")
        private val opening = Regex("open(?:s|ed|ing)?|launch(?:es|ed|ing)?|ש?פות[חל]\\S*|ל?פתוח|ת?פתחי?|פתיחה")
        private val asking = Regex("ask|asks|asking|confirm|check|permission|ת?שאלי?|לשאול|אישור|רשות|לאשר")
        private val meaning = Regex("say|says|saying|mean|means|meaning|call|כש?אני|אומר|אומרת|אגיד|הכוונה|מתכוון|מתכוונת|זה|זאת|אומר")
        private val homes = Regex("home|[הבל]?בית|הביתה")
        private val backs = Regex("back|אחורה|חזור|חזרה|תחזור|תחזרי")
        // "בשעון" is "in the clock".
        private val prefix = Regex("^[הבלמשכו]")

        /**
         * Whether one of the user's [notes] is about this, such as "music means Spotify". Those are for the model, which knows them all.
         * [app] is only the user's own words for it. [label] is what it is called on the phone. Not for the main thread.
         */
        fun Instant.taught(label: String, notes: List<String>) = notes.any { note ->
            val words = Names.words(note)
            val topic = when (verb) { "open" -> opening; "home" -> homes; else -> backs }
            // "Ask me before you open anything" or "before going back".
            if (words.any(asking::matches) && words.any { topic.matches(it) || anything.matches(it) }) true
            // "Home means Waze" is about it, and "my home address" is not.
            else if (verb != "open") Regex("(?:^| )(?:${if (verb == "home") HOME else BACK})(?: |$)").containsMatchIn(words.joinToString(" ")) ||
                words.any(meaning::matches) && words.any(topic::matches)
            else words.any(all::matches) || (1..maxOf(3, Names.words(label).size)).any { size -> words.windowed(size).any { run ->
                listOf(run.joinToString(" ")).flatMap { listOf(it, it.replace(prefix, "")) }.any { same(it, label) || same(it, app) || same(app, it) } } }
        }

        // Not at every space: the status bar always says something like "Phone three bars".
        private val parts = Regex("[,:()\\n\\d]|\\b(?:button|tab)\\b", RegexOption.IGNORE_CASE)
        /** Whether [text] on a page is a button or tab called [label], such as "Messages, 3 unread". */
        fun shows(text: String, label: String) = same(text, label) || text.split(parts).any { same(it, label) }
    }
}
