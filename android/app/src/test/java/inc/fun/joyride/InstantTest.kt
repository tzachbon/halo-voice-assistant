package inc.`fun`.joyride

import inc.`fun`.joyride.Instant.Companion.taught
import org.junit.Assert.*
import org.junit.Test

class InstantTest {
    @Test fun onlyAWholeSimpleSentenceCounts() {
        for (text in listOf("Go home", "go home, please", "Hey Halo, go to the home screen", "back to home screen", "תחזור למסך הבית", "מסך הבית", "לך למסך הבית בבקשה")) assertEquals(text, Instant("home"), Instant.read(text))
        for (text in listOf("go back", "Okay, go back now", "תחזור אחורה", "חזרי אחורה")) assertEquals(text, Instant("back"), Instant.read(text))
        for ((text, app) in listOf("Open the clock" to "the clock", "can you open up YouTube for me" to "youtube", "launch Google Maps" to "google maps", "תפתח את השעון" to "השעון", "פתחי לי וואטסאפ בבקשה" to "וואטסאפ"))
            assertEquals(text, Instant("open", app), Instant.read(text))
        for (text in listOf("", "no", "don't go home", "don't open the clock", "take me home", "navigate home", "go home page", "go back to the last chat", "go back and tap send", "close the clock",
            "when does the shop open", "אל תפתח את השעון", "תחזור", "תחזור הביתה")) assertNull(text, Instant.read(text))
    }

    /** What else is in the sentence becomes part of the name, and no app is called that. */
    @Test fun anAppNeedsItsWholeName() {
        for ((heard, label) in listOf("the clock" to "Clock", "you tube" to "YouTube", "clock app" to "Clock", "השעון" to "Clock", "אפליקציית השעון" to "שעון", "clock" to "שעון", "וואטסאפ" to "WhatsApp", "my banking" to "My Banking"))
            assertTrue("$heard, $label", Instant.same(heard, label))
        for ((heard, label) in listOf("the clock and set an alarm" to "Clock", "clock" to "Clockify", "message from dana" to "Messages", "the first link" to "Link", "photos" to "Photo Editor", "whatsapp" to "WhatsApp Business", "" to "", "the" to "Clock", "it" to "★"))
            assertFalse("$heard, $label", Instant.same(heard, label))
    }

    @Test fun twoAppsWithOneNameAreForTheModel() {
        fun only(speech: String, vararg names: String) = PhoneActions.only(Instant.read(speech)!!, names.toList())
        assertEquals("Clock", only("open the clock", "Clock", "Clockify", "Maps"))
        for (names in listOf(arrayOf("Clock", "Clock"), arrayOf("Clock", "שעון"), arrayOf("Maps"))) assertNull(names.joinToString(), only("open the clock", *names))
        // What sounds like a polite end can belong to the name.
        assertNull(only("open Notes For Me", "Notes", "Notes For Me"))
        assertEquals("Notes For Me", only("open Notes For Me", "Notes For Me", "Maps"))
        assertEquals("Notes", only("open notes for me, please", "Notes", "Maps"))
        assertNull(only("open notes for me, please", "Notes", "Notes For Me"))
        assertEquals("Notes For Me", only("open notes for me, please", "Notes For Me", "Maps"))
    }

    /** The model picks the app when the name can be another one. */
    @Test fun aNameIsNotCutShort() {
        for ((heard, label) in listOf("google calendar" to "Calendar", "google photos" to "Photos", "google maps" to "Maps", "גוגל מפות" to "Maps")) assertFalse(heard, Instant.same(heard, label))
        assertEquals(Instant("open", "weather now"), Instant.read("open Weather Now, please"))
        assertFalse(Instant.same("weather now", "Weather"))
    }

    @Test fun whatTheUserTaughtComesFirst() {
        fun taught(speech: String, label: String, note: String) = Instant.read(speech)!!.taught(label, listOf("Vegan", note))
        fun workflow(speech: String, label: String, about: String) = Instant.read(speech)!!.taught(label, listOf("Vegan"), listOf(about))
        for ((speech, label, note) in listOf(Triple("open photos", "Photos", "When I say photos, I mean Immich"), Triple("open my photos", "Google Photos", "photos are in Immich"),
            Triple("תפתח את השעון", "Clock", "שעון זה הטיימר במטבח"), Triple("open the clock", "Clock", "בשעון צריך תמיד טיימר"), Triple("open you tube", "YouTube", "Use YouTube Music for songs"),
            Triple("open waze", "Waze", "Ask me before you open apps"), Triple("open waze", "Waze", "Ask me before you open any app"), Triple("תפתח את ווייז", "Waze", "תשאל אותי לפני שפותחים אפליקציה"), Triple("go home, please", "", "When I say go home, open Waze"), Triple("go back", "", "Go back means the last chat"),
            Triple("open the clock", "Clock", "Open anything only after my okay"), Triple("open the clock", "Clock", "Open apps only after my okay"), Triple("open the clock", "Clock", "Open only after my okay"), Triple("open the clock", "Clock", "Only open when I say please"),
            Triple("תפתח את השעון", "Clock", "לפתוח רק כשאני אומר את זה"),
            Triple("תפתח את השעון", "Clock", "לפתוח אפליקציות רק אחרי אישור"), Triple("go home", "", "Home is Waze"), Triple("go home", "", "When I ask for home, open Waze"), Triple("go back", "", "Back is the previous song"),
            Triple("open the clock", "Clock", "Never open anything without my okay"), Triple("open the clock", "Clock", "Don't open anything until I say yes"),
            Triple("open the clock", "Clock", "Always tell me before you open something"), Triple("open the clock", "Clock", "Always ask first"), Triple("go home", "", "Always ask first"),
            Triple("תפתח את השעון", "Clock", "אל תפתח שום דבר בלי להגיד לי"),
            Triple("go home", "", "When I say home, navigate home with Waze"), Triple("go back", "", "back means the previous song"), Triple("open the clock", "Clock", "Ask me before you open anything"),
            Triple("go home", "", "Always ask before you do anything"), Triple("go back", "", "Always ask me before going back"), Triple("go home", "", "Always ask me before going home"),
            Triple("open the clock", "Clock", "Always ask me before launching anything"), Triple("תחזור אחורה", "", "כשאני אומר אחורה הכוונה לשיר הקודם"), Triple("תפתח את השעון", "Clock", "תשאל אותי לפני שאתה פותח משהו")))
            assertTrue("$speech, $note", taught(speech, label, note))
        for ((speech, label, note) in listOf(Triple("open photos", "Photos", "I like photography"), Triple("go home", "", "My home address is 1 Main Street"), Triple("open the clock", "Clock", "I like apps in dark mode"), Triple("open the clock", "Clock", "The gym is open until nine"),
            Triple("go home", "", "I work from home on Mondays"), Triple("go home", "", "כתובת הבית שלי היא הרצל 1"), Triple("open the clock", "Clock", "When I say music, open Spotify"),
            Triple("open the clock", "Clock", "Ask me before you send a text")))
            assertFalse("$speech, $note", taught(speech, label, note))
        for (about in listOf("Home", "Way home", "Navigate home", "Drives the user home with Waze")) assertTrue(about, workflow("go home", "", about))
        assertTrue(workflow("open the clock", "Clock", "Clock"))
        // Many workflows open an app.
        assertFalse(workflow("open the clock", "Clock", "Opens the Wolt app and always orders the same pizza"))
    }

    @Test fun aButtonWithTheSameNameCounts() {
        for (text in listOf("Messages", "Messages, 3 unread", "Messages: 3", "messages (3)", "Selected, Messages", "Messages 3 unread", "Messages button", "Open Messages", "Go to messages", "Messages menu", "Messages icon", "כפתור הודעות", "הודעות")) assertTrue(text, Instant.shows(text, "Messages"))
        for (text in listOf("", "Phone three bars.", "You have new messages")) assertFalse(text, Instant.shows(text, "Messages"))
    }
}
