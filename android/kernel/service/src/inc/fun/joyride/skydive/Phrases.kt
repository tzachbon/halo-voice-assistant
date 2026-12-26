package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.CalendarEvent
import inc.`fun`.joyride.CalendarPlace
import inc.`fun`.joyride.Names
import java.lang.Character.UnicodeScript

/**
 * Text and the language to read it in. [english] says the same when that language has no voice.
 * [exact] text must be understood, so it is never read by a voice of another language.
 */
internal data class Words(val text: String, val language: String, val english: String? = null, val exact: Boolean = false)

/** Something Halo says itself. Names and messages inside it never decide which voice reads it. */
internal data class Line(val english: String, val hebrew: String) {
    fun words(language: String) = if (language == "he") Words(hebrew, "he", english) else Words(english, "en")

    /**
     * For a call or message, which the user must understand before it runs. An English voice skips Hebrew names
     * and messages, so those are read in Hebrew. Null when no line fits, such as for a Russian message.
     */
    fun announcement(language: String): Words? {
        val scripts = english.codePoints().toArray().filter(Character::isLetter).map(UnicodeScript::of).toSet() -
            setOf(UnicodeScript.LATIN, UnicodeScript.COMMON, UnicodeScript.INHERITED)
        return when {
            scripts.isEmpty() -> words(language).copy(exact = true)
            scripts == setOf(UnicodeScript.HEBREW) -> Words(hebrew, "he", exact = true)
            else -> null
        }
    }
}

/** Halo's own lines. They follow the conversation, not the phone, so they are not Android resources. */
internal object Phrases {
    fun greeting(name: String) = if (name.isEmpty()) Line("Hey, how can I help?", "היי, איך אפשר לעזור?")
        else Line("Hey $name, how can I help?", "היי $name, איך אפשר לעזור?")
    val sample = Line("Hey, I'm Halo. This is how I sound.", "היי, אני Halo. ככה נשמע הקול שלי.")

    /** Said once, in the first session after setup. */
    fun firstCall(name: String): Line {
        val to = if (name.isEmpty()) "" else " $name"
        return Line("Hey$to, you did it! Now say: open your settings and make your pointer Comet.",
            "היי$to, זה עובד! עכשיו אפשר להגיד: פתח את ההגדרות שלך ותחליף את הסמן ל-Comet.")
    }

    val settingsOpen = Line("Here are my settings. Tell me what to change.", "אלה ההגדרות שלי. מה לשנות?")
    val settingsClosed = Line("Okay, closed.", "סבבה, סגרתי.")
    private val settings = mapOf("pointer" to "הסמן", "glow" to "הזוהר", "speed" to "קצב הדיבור", "close button" to "כפתור הסגירה")
    fun changed(setting: String, value: String) =
        Line("Okay, my $setting is $value now.", "סבבה, ${settings.getValue(setting)} עכשיו $value.")
    fun offerSetting(setting: String, value: String) = Line("Should I change my $setting to $value?", "לשנות את ${settings.getValue(setting)} ל-$value?")
    val settingTitle = Line("Change this setting?", "לשנות את ההגדרה?")
    val change = Line("Change", "לשנות")
    val noSpeed = Line("ChatGPT's voice has no speed setting. You can ask me to talk faster or slower for now.", "לקול של ChatGPT אין הגדרת מהירות. אפשר לבקש ממני לדבר מהר או לאט יותר בינתיים.")
    val noSetting = Line("I don't have that option. Say open your settings to see them all.",
        "אין לי אפשרות כזאת. אפשר לבקש ממני לפתוח את ההגדרות שלי ולראות הכול.")

    fun opening(app: String) = Line("Opening $app", "פותחים את $app")
    fun noApp(name: String) = Line("I couldn't find an app called $name.", "לא מצאתי אפליקציה בשם $name.")

    val noClock = Line("Your clock app didn't take that.", "אפליקציית השעון לא קיבלה את זה.")
    fun flashlight(on: Boolean) = if (on) Line("Flashlight on.", "הפנס דולק.") else Line("Flashlight off.", "הפנס כבוי.")
    val noVolume = Line("Your phone won't let me change the volume right now.", "הטלפון לא נותן לי לשנות את עוצמת הקול כרגע.")
    val noFlashlight = Line("I can't use the flashlight right now.", "אין לי גישה לפנס כרגע.")
    private val englishDays = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    private val hebrewDays = listOf("ראשון", "שני", "שלישי", "רביעי", "חמישי", "שישי", "שבת")
    /** [days] are Android's, from 1 for Sunday. The time is said as it was set, so a wrong one is noticed. */
    fun settingAlarm(hour: Int, minute: Int, days: List<Int>): Line {
        val hebrew = "%d:%02d".format(java.util.Locale.US, hour, minute)
        val english = "%d:%02d %s".format(java.util.Locale.US, (hour + 11) % 12 + 1, minute, if (hour < 12) "AM" else "PM")
        fun every(names: List<String>, and: String) = days.map { names[it - 1] }.let { if (it.size < 2) it.joinToString("") else it.dropLast(1).joinToString(", ") + and + it.last() }
        return when (days.size) {
            0 -> Line("Setting an alarm for $english.", "מכוונים את השעון המעורר ל-$hebrew.")
            7 -> Line("Setting an alarm for $english every day.", "מכוונים את השעון המעורר ל-$hebrew בכל יום.")
            else -> Line("Setting an alarm for $english every ${every(englishDays, " and ")}.", "מכוונים את השעון המעורר ל-$hebrew בכל יום ${every(hebrewDays, " ו")}.")
        }
    }
    fun settingTimer(seconds: Int): Line {
        val parts = listOf(seconds / 3600, seconds / 60 % 60, seconds % 60)
        fun time(one: List<String>, many: List<String>, and: String, order: (Int, String) -> String) = parts.indices.filter { parts[it] > 0 }
            .map { if (parts[it] == 1) one[it] else order(parts[it], many[it]) }
            .let { if (it.size < 2) it.joinToString("") else it.dropLast(1).joinToString(", ") + and + it.last() }
        val number = { count: Int, unit: String -> "$count $unit" }
        return Line("Setting a timer for ${time(listOf("1 hour", "1 minute", "1 second"), listOf("hours", "minutes", "seconds"), " and ", number)}.",
            "מכוונים טיימר ל${time(listOf("שעה", "דקה", "שנייה"), listOf("שעות", "דקות", "שניות"), " ו", number)}.")
    }

    fun remembered(note: String) = Line("Got it, I'll remember: $note", "הבנתי, אזכור: $note")
    val memoryFull = Line("My memory is full. Ask me to forget something first.",
        "הזיכרון שלי מלא. צריך קודם לבקש ממני לשכוח משהו.")
    fun forgotten(note: String) = Line("Okay, I forgot: $note", "סבבה, שכחתי: $note")
    val notRemembered = Line("I couldn't find one matching thing to forget.", "לא מצאתי דבר אחד מתאים לשכוח.")

    fun calling(name: String) = Line("Calling $name", "מתקשרים אל $name")
    val callFailed = Line("I couldn't start the call.", "לא הצלחתי להתחיל את השיחה.")
    val whatMessage = Line("What should the message say?", "מה לכתוב בהודעה?")
    fun texting(name: String, message: String) = Line("Texting $name: $message", "שולחים הודעה אל $name: $message")
    /** After a yes to the whole message. */
    fun texting(name: String) = Line("Texting $name", "שולחים הודעה אל $name")
    val sent = Line("Sent.", "נשלח.")
    fun notSent(name: String) = Line("The message to $name wasn't sent.", "ההודעה אל $name לא נשלחה.")
    val noWhatsapp = Line("I couldn't open that WhatsApp chat.", "לא הצלחתי לפתוח את הצ'אט הזה בוואטסאפ.")
    val notAnnounced = Line("I couldn't read that aloud, so I didn't do it.", "לא הצלחתי להקריא את זה, אז זה לא בוצע.")
    val noAnswer = Line("I didn't catch that, so I didn't do it. Ask me again if you still want it.",
        "לא שמעתי תשובה, אז זה לא בוצע. אפשר לבקש שוב.")
    val voiceServerRefused = Line("Your voice server didn't accept that, so I'm using the phone's voice. You can check it in Halo's settings.",
        "שרת הקול שלך לא קיבל את הבקשה, אז אני עם הקול של הטלפון. אפשר לבדוק את זה בהגדרות של Halo.")
    val lookupFailed = Line("I couldn't look that up in your contacts. Please try again.", "לא הצלחתי לחפש באנשי הקשר. אפשר לנסות שוב.")
    val sayAgain = Line("Say that again?", "אפשר להגיד את זה שוב?")
    val cancelled = Line("Cancelled.", "בוטל.")
    val oneAtATime = Line("One thing at a time. Ask me again in a moment.", "דבר אחד בכל פעם. אפשר לבקש שוב עוד רגע.")

    val serverFailed = Line("Your server didn't answer. Please try again.", "השרת שלך לא ענה. אפשר לנסות שוב.")
    val serverRefused = Line("Your server refused the key. Open Halo, then Settings, then Providers.",
        "השרת שלך דחה את המפתח. צריך לפתוח את Halo ולבדוק את Providers ב-Settings.")
    fun serverError(status: Int) = Line("Your server answered with error $status. Open Halo, then Settings, then Providers.",
        "השרת שלך החזיר שגיאה $status. צריך לפתוח את Halo ולבדוק את Providers ב-Settings.")
    fun planFailed(status: Int?) = when (status) {
        null -> Line("ChatGPT didn't answer. Please try again.", "ChatGPT לא ענה. אפשר לנסות שוב.")
        401, 403 -> Line("ChatGPT didn't accept your sign-in. Open Halo, then Settings, then Switch account.",
            "ChatGPT לא קיבל את החיבור שלך. צריך לפתוח את Halo ולבחור ב-Settings את Switch account.")
        429 -> Line("Your ChatGPT plan has reached its limit for now.", "הגעת למגבלה של תוכנית ChatGPT שלך כרגע.")
        else -> Line("ChatGPT answered with error $status. Please try again later.", "ChatGPT החזיר שגיאה $status. אפשר לנסות שוב מאוחר יותר.")
    }
    val questionFailed = Line("I couldn't look that up. Want me to try again?", "לא הצלחתי לברר את זה. לנסות שוב?")
    /** [plan] is whether ChatGPT was asked, and [status] is how it or the user's server refused. */
    fun questionFailed(plan: Boolean, status: Int?) = when {
        // Trying again would not help.
        status != 401 && status != 403 -> questionFailed
        plan -> planFailed(status)
        else -> serverRefused
    }
    /** After a long part of an answer. */
    val goOn = Line("Should I go on?", "להמשיך?")
    val cannotHear = Line("Your phone's speech recognition isn't working right now, so I'm stopping.",
        "זיהוי הדיבור בטלפון לא עובד כרגע, אז אני עוצר.")
    val tooNoisy = Line("There was too much noise to be sure, so I didn't do it.", "היה יותר מדי רעש כדי להיות בטוח, אז זה לא בוצע.")
    val watchSilent = Line("Your watch didn't answer, so I didn't do it.", "השעון לא ענה, אז זה לא בוצע.")
    val unlockFirst = Line("Unlock your phone and ask me again.", "צריך לפתוח את הטלפון ולבקש ממני שוב.")
    val cannotSee = Line("I can't use this screen, so I stopped here.", "אין לי גישה למסך הזה, אז עצרתי כאן.")
    val tooManySteps = Line("This is taking a while. Let me know if I should keep going.",
        "זה לוקח קצת זמן. להמשיך עם זה?")

    // Halo's own screens are in English.
    val needsPermission = Line(
        "I don't have permission for that yet. Open Halo, then Settings, then Calls, texts and calendar.",
        "עדיין אין לי הרשאה לזה. צריך לפתוח את Halo ולבחור ב-Settings את Calls, texts and calendar.")
    val needsNotifications = Line("I can't see your notifications yet. Open Halo, then Settings, then Notifications.",
        "עדיין אין לי גישה להתראות. צריך לפתוח את Halo ולבחור ב-Settings את Notifications.")
    /** [about] is what they wrote, when the name alone does not say which chat it is. */
    fun reply(to: String, app: String, message: String, about: String = "") = if (about.isEmpty()) Line("A reply to $to in $app: $message. ${sendIt.english}", "תשובה אל $to ב-$app: $message. ${sendIt.hebrew}")
        else Line("A reply to $to in $app, who wrote: $about. The reply is: $message. ${sendIt.english}", "תשובה אל $to ב-$app, על ההודעה: $about. התשובה היא: $message. ${sendIt.hebrew}")
    /** The app never tells whether it went out. */
    fun replied(app: String) = Line("$app is sending it.", "$app שולחת את זה.")
    fun dismissal(from: String, app: String) = if (from == app) Line("Should I remove the notification from $app?", "להסיר את ההתראה של $app?")
        else Line("Should I remove the $app notification from $from?", "להסיר את ההתראה מ-$from ב-$app?")
    val dismissTitle = Line("Remove this notification?", "להסיר את ההתראה?")
    val dismiss = Line("Remove", "להסיר")
    val dismissed = Line("It's gone.", "ההתראה הוסרה.")
    val notDismissed = Line("I couldn't remove that notification.", "לא הצלחתי להסיר את ההתראה.")
    fun noContact(name: String) = Line("I couldn't find $name in your contacts.", "לא מצאתי את $name באנשי הקשר.")
    fun didYouMean(name: String) = Line("I'm not sure who that is. Did you mean $name?", "לא הייתי בטוח למי הכוונה. התכוונת אל $name?")
    /** The end of each question about a message. By then the user has heard who gets what. */
    val sendIt = Line("Should I send it?", "לשלוח?")
    /** Everything a yes would allow, so the user hears who and what. */
    fun confirm(verb: String, name: String, message: String) = when (verb) {
        "call" -> Line("Should I call $name?", "להתקשר אל $name?")
        "sms" -> Line("A text to $name: $message. ${sendIt.english}", "הודעה אל $name: $message. ${sendIt.hebrew}")
        else -> Line("A WhatsApp message to $name: $message. ${sendIt.english}", "הודעת וואטסאפ אל $name: $message. ${sendIt.hebrew}")
    }

    /** [first] also explains what a workflow is, because the user has none yet. */
    fun saveWorkflow(title: String, first: Boolean) = if (first)
        Line("I can save this as a workflow, so next time you just ask for $title. Should I save it?",
            "אפשר לשמור את זה כתהליך, ובפעם הבאה פשוט לבקש $title. לשמור?")
        else Line("Should I save this as the workflow $title?", "לשמור את זה כתהליך $title?")
    fun updateWorkflow(title: String) = Line("Should I change your workflow $title?", "לשנות את התהליך $title?")
    fun deleteWorkflow(title: String) = Line("Should I delete your workflow $title?", "למחוק את התהליך $title?")
    fun offerMemory(note: String) = Line("Should I remember this: $note?", "לזכור את זה: $note?")
    fun offerForgetting(note: String) = Line("Should I delete this from my memory: $note?", "למחוק את זה מהזיכרון: $note?")
    fun workflowSaved(title: String) = Line("Saved. Next time, just ask for $title.", "נשמר. בפעם הבאה פשוט לבקש $title.")
    fun workflowDeleted(title: String) = Line("Okay, I deleted $title.", "סבבה, מחקתי את $title.")
    fun noWorkflow(name: String) = Line("I couldn't find a workflow called $name.", "לא מצאתי תהליך בשם $name.")
    val workflowNotSaved = Line("I couldn't save that workflow. It may be too long, or you have too many.", "לא הצלחתי לשמור את התהליך. אולי הוא ארוך מדי, או שיש יותר מדי תהליכים.")
    val save = Line("Save", "לשמור")
    val saveTitle = Line("Save this workflow?", "לשמור את התהליך?")
    val updateTitle = Line("Change this workflow?", "לשנות את התהליך?")
    val deleteTitle = Line("Delete this workflow?", "למחוק את התהליך?")
    val forgetTitle = Line("Delete from memory?", "למחוק מהזיכרון?")
    private val hebrew = java.util.Locale.forLanguageTag("he")
    /** When something in the calendar is, with the year only if it is not this one. */
    fun moment(event: CalendarEvent, today: java.time.LocalDate = java.time.LocalDate.now()): Line {
        fun day(at: java.time.LocalDateTime, language: java.util.Locale) =
            java.time.format.DateTimeFormatter.ofPattern(if (language == hebrew) "EEEE, d בMMMM" else "EEEE, d MMMM", language).format(at) + if (at.year == today.year) "" else " ${at.year}"
        fun time(at: java.time.LocalDateTime) = "%d:%02d".format(java.util.Locale.US, at.hour, at.minute)
        val last = if (event.allDay) event.end.minusDays(1) else event.end
        fun line(language: java.util.Locale, until: String, whole: String): String {
            val more = if (last.toLocalDate() == event.start.toLocalDate()) "" else day(last, language)
            return day(event.start, language) + if (event.allDay) (if (more.isEmpty()) "" else " $until $more") + ", $whole"
                else ", ${time(event.start)} $until ${if (more.isEmpty()) "" else "$more, "}${time(event.end)}"
        }
        return Line(line(java.util.Locale.US, "to", "all day"), line(hebrew, "עד", "כל היום"))
    }
    fun offerEvent(event: CalendarEvent, calendar: CalendarPlace): Line = moment(event).let {
        val at = if (event.place.isEmpty()) "" else ", at ${event.place}"
        val there = if (event.place.isEmpty()) "" else ", במקום: ${event.place}"
        val (to, into) = if (calendar.plain) "your main calendar" to "הראשי שלך" else "the calendar ${calendar.title}" to calendar.title
        Line("Should I add ${event.title} to $to: ${it.english}$at?", "להוסיף ליומן $into את ${event.title}: ${it.hebrew}$there?")
    }
    val eventTitle = Line("Add this to your calendar?", "להוסיף את זה ליומן?")
    fun intoCalendar(calendar: String) = Line("Calendar: $calendar", "יומן: $calendar")
    val add = Line("Add", "להוסיף")
    val eventAdded = Line("It's in your calendar.", "זה ביומן.")
    val eventNotAdded = Line("I couldn't add that to your calendar.", "לא הצלחתי להוסיף את זה ליומן.")
    val rememberTitle = Line("Remember this?", "לזכור את זה?")

    val stopped = Line("Okay, I stopped.", "סבבה, עצרתי.")
    /** The same while Android already has a text and has not said yet whether it went out. Halo still tells that. */
    val beingSent = Line("Okay. The message is already being sent, so I can't take it back.", "אוקיי. ההודעה כבר בשליחה, אז אי אפשר לבטל אותה.")
    /** The user said "stop" and nothing was left to stop. An alarm that was set before still rings. */
    val idle = Line("Okay. I'm not doing anything right now.", "אוקיי. אני לא עושה עכשיו כלום.")
    /** How far a task is. Only numbers, because the voice can be another provider's. */
    fun progress(working: Boolean, waiting: Boolean, done: Int, all: Int, paused: Boolean = false): Line {
        val (english, hebrew) = if (working) "I'm still working on it." to "אני עדיין על זה." else "It's not finished yet." to "זה עוד לא גמור."
        return Line(english + (if (all == 0) "" else " $done of $all parts are done.") + if (paused) " You told me to wait." else if (waiting) " I'm waiting for your answer." else "",
            hebrew + (if (all == 0) "" else " $done מתוך $all חלקים מוכנים.") + if (paused) " ביקשת ממני לחכות." else if (waiting) " צריך תשובה ממך." else "")
    }
    val cancel = Line("Cancel", "ביטול")
    val keepGoing = Line("Keep going", "להמשיך")
    val stopHere = Line("Stop here", "לעצור כאן")
    val tapOrTalk = Line("Tap, or just answer out loud", "אפשר ללחוץ או פשוט לענות בקול")
    val tapToAnswer = Line("Tap to answer", "צריך ללחוץ כדי לענות")
    val needsTap = Line("I need your okay on the screen.", "צריך אישור שלך על המסך.")
    val send = Line("Send", "לשלוח")
    val delete = Line("Delete", "למחוק")
    /** Halo found nothing on the page that says who gets the text. */
    val noName = Line("no name found", "לא נמצא שם")
    /** [to] is what the page is called, [label] what the app calls the button. Neither comes from a model. */
    fun press(app: String, to: String, text: String, label: String): Line {
        val english = "$app, ${to.ifEmpty { noName.english }}: $text."
        val hebrew = "$app, ${to.ifEmpty { noName.hebrew }}: $text."
        return when {
            Critical.writes(label) -> Line("$english ${sendIt.english}", "$hebrew ${sendIt.hebrew}")
            label.isEmpty() -> Line("$english Should I press the circled button?", "$hebrew ללחוץ על הכפתור המסומן?")
            else -> Line("$english Should I press $label?", "$hebrew ללחוץ על $label?")
        }
    }
    fun pressTitle(label: String) = if (Critical.writes(label)) Line("Send this?", "לשלוח את זה?") else Line("Press this button?", "ללחוץ על הכפתור?")
    val press = Line("Press it", "ללחוץ")
    val pressed = Line("Done, I pressed it.", "לחצתי.")
    val screenChanged = Line("The screen changed, so I didn't press it.", "המסך השתנה, אז לא לחצתי.")
    val notPressed = Line("I couldn't press it.", "לא הצלחתי ללחוץ.")
    /** For a button that Halo never presses. [label] comes from the app, never from a model. */
    fun yours(label: String) = if (label.isEmpty()) Line("The last tap is yours. I circled the button.", "הלחיצה האחרונה שלך. הכפתור מסומן בעיגול.")
        else Line("The last tap is yours: $label.", "הלחיצה האחרונה שלך: $label.")
    val yourSlider = Line("Only you should move that slider. Please slide it yourself.", "את המחוון הזה רק לך כדאי להזיז. אפשר להחליק אותו עכשיו.")
    val workflowNotDeleted = Line("I couldn't delete that workflow.", "לא הצלחתי למחוק את התהליך.")
    fun contactTitle(verb: String, name: String) = when (verb) {
        "call" -> Line("Call $name?", "להתקשר אל $name?")
        else -> Line("Send this to $name?", "לשלוח אל $name?")
    }
    fun sameName(name: String) = Line("You have more than one contact named $name. Which number should I use?",
        "יש יותר מאיש קשר אחד בשם $name. באיזה מספר להשתמש?")
    fun whichContact(names: List<String>) = Line("I found ${names.joinToString(" and ")}. Which one?",
        "מצאתי את ${names.joinToString(" ואת ")}. למי הכוונה?")
}
