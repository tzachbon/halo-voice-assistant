package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Line
import inc.`fun`.joyride.skydive.Phrases
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class HaloTest {
    private fun row(id: Long, name: String, number: String, primary: Boolean = false, mobile: Boolean = false) =
        PhoneRow(id, name, number, primary, mobile)

    @Test fun aPersonIsNeverGuessed() {
        val dana = row(1, "Dana", "1", mobile = true)
        assertEquals(Person.Found("Dana", "1"), PhoneActions.pick("dana", listOf(row(1, "Dana", "9"), dana)))
        assertEquals(Person.Found("Dana", "2"), PhoneActions.pick("dana", listOf(dana, row(1, "Dana", "2", primary = true))))
        // An exact name wins over a longer one.
        assertEquals(Person.Found("Dana", "1"), PhoneActions.pick("Dana", listOf(row(2, "Dana Levi", "3"), dana)))
        assertTrue(PhoneActions.pick("Dan", listOf(dana, row(2, "Daniel", "3"))) is Person.Unclear)
        assertTrue(PhoneActions.pick("Dana", listOf(dana, row(2, "Dana", "3"))) is Person.Unclear)
        assertTrue(PhoneActions.pick("Dana", emptyList()) is Person.Unclear)
    }

    @Test fun onlyPhoneNumbersSkipContacts() {
        assertEquals("+972 50-123-4567", PhoneActions.dialable("+972 50-123-4567"))
        for (text in listOf("Dana", "*21*5#", "12", "")) assertNull(text, PhoneActions.dialable(text))
    }

    @Test fun anAppIsFoundByItsClosestName() {
        val apps = listOf("Clockwork", "Clock", "Google Maps")
        assertEquals(1, PhoneActions.bestMatch("clock", apps))
        assertEquals(0, PhoneActions.bestMatch("clockw", apps))
        assertEquals(2, PhoneActions.bestMatch("maps", apps))
        assertNull(PhoneActions.bestMatch("Waze", apps))
        assertNull(PhoneActions.bestMatch(" ", apps))
    }

    @Test fun googleMapsUsesThePackageEvenWhenTheLauncherIsLocalized() {
        val packages = listOf("other.maps", "com.google.android.apps.maps")
        for (name in listOf("Google Maps", "the Google Maps app", "Maps", "מפות", "גוגל מפות", "גוגל מאפס", packages.last())) {
            assertEquals(name, 1, PhoneActions.launcher(name, packages) { error("No need to read every app label") })
        }
        assertNull(PhoneActions.launcher("Google Maps", packages.take(1)) { listOf("Google Maps Guide") })
        assertNull(PhoneActions.launcher("גוגל מפות", packages.take(1)) { listOf("מפות") })
        assertEquals(0, PhoneActions.launcher("Maps", packages.take(1)) { listOf("Maps") })
        assertEquals(0, PhoneActions.launcher("Maps", packages.take(1)) { listOf("Organic Maps") })
        assertEquals(0, PhoneActions.launcher("מפות", packages.take(1)) { listOf("Organic Maps") })
        val others = listOf("other.maps", "local.maps")
        assertEquals(1, PhoneActions.launcher("Maps", others) { listOf("Organic Maps", "מפות") })
        val hebrew = PhoneActions.appRequest("פתח מפות", null)!!
        assertEquals(1, PhoneActions.launcher(hebrew, others) { listOf("Maps", "מפות") })
        assertEquals(0, PhoneActions.launcher("Maps Go", packages) { listOf("Maps Go", "מפות") })
    }

    @Test fun appSearchFollowsOnlyTheMissingApp() {
        for (request in listOf("Enter Google Maps", "Return to Google Maps.", "Go back to the Google Maps app", "תחזור לגוגל מפות",
            "תוכל לפתוח את גוגל מפות", "אתה יכול לחזור לגוגל מפות", "תוכלי לעבור לגוגל מפות", "את יכולה להיכנס לגוגל מפות",
            "תיכנסי לגוגל מפות", "תכנס לגוגל מפות", "היכנס לגוגל מפות", "כנסי לגוגל מפות"))
            assertEquals(request, "Google Maps", PhoneActions.appRequest(request, null))
        assertEquals("Clock", PhoneActions.appRequest("search for it", "Clock"))
        assertEquals("Clock", PhoneActions.appRequest("Can you search for it?", "Clock"))
        assertEquals("Clock", PhoneActions.appRequest("Okay, could you please find it on my phone?", "Clock"))
        assertNull(PhoneActions.appRequest("Could you search for it online?", "Clock"))
        for (request in listOf("תחפש אותה בטלפון", "תוכל לחפש אותה בטלפון?", "תוכלי לנסות שוב", "תנסה שוב", "תנסי שוב", "נסי שוב", "חפשי אותה")) {
            assertEquals(request, "Google Maps", PhoneActions.appRequest(request, "Google Maps"))
            assertNull(request, PhoneActions.appRequest(request, null))
        }
        assertNull(PhoneActions.appRequest("תנסה שוב באינטרנט", "Google Maps"))
        assertNull(PhoneActions.appRequest("תוכל לחפש אותה באינטרנט?", "Google Maps"))
        assertNull(PhoneActions.appRequest("search for it", null))
        // "Then" waits for what Halo does now, and that is not this request.
        for (request in listOf("then open Maps", "and then return to Google Maps", "search for it online", "open Maps and go home", "don't open Maps", "draw a horse", "go back to Maps tomorrow"))
            assertNull(request, PhoneActions.appRequest(request, "Clock"))
    }

    @Test fun drawingCanInterruptAfterAPause() {
        for (words in listOf("Now, draw a horse", "Actually, draw a cat", "Okay, draw a horse.", "Draw me an elephant",
            "עכשיו, תצייר סוס", "אתה יכול לצייר סוס", "צייר לי סוס"))
            assertTrue(words, PhoneActions.draws(words))
        assertFalse(PhoneActions.draws("Don't draw a horse"))
    }

    @Test fun memoryReplacesRepeatsAndStaysSmall() {
        assertEquals(listOf("B", "a b"), Memory.remember(listOf("A B", "B"), " a \n b "))
        assertNull(Memory.remember(emptyList(), " "))
        assertNull(Memory.remember(listOf("x".repeat(Memory.MAX_CHARS)), "y"))
        // Nobody could see these on the card.
        assertEquals(listOf("vegan"), Memory.remember(emptyList(), "ve\u200Bgan\uDB40\uDC41"))
        val notes = listOf("Never call before 9", "Never text Dana", "Call")
        assertEquals("Never text Dana", Memory.match(notes, "dana"))
        assertEquals("Call", Memory.match(notes, "call"))
        // More than one match, so nothing is forgotten.
        assertNull(Memory.match(notes, "never"))
        assertNull(Memory.match(notes, ""))
    }

    @Test fun aNoteFromHaloSurvivesAnOpenMemoryForm() {
        assertEquals(listOf("A", "C", "D"), Memory.merge(listOf("A", "B"), listOf("A", "B", "C"), listOf("A", "D")))
        assertEquals(listOf("C"), Memory.merge(listOf("A"), listOf("C"), listOf("A")))
    }

    @Test fun theGreetingReadsNaturallyWithoutAName() {
        assertEquals(Line("Hey, how can I help?", "היי, איך אפשר לעזור?"), Phrases.greeting(""))
        assertEquals("Hey Alex, how can I help?", Phrases.greeting("Alex").english)
        assertEquals("Hey Alex, you did it! Now say: open your settings and make your pointer Comet.", Phrases.firstCall("Alex").english)
        assertTrue(Phrases.firstCall("").english.startsWith("Hey, you did it!"))
        assertTrue(Phrases.firstCall("Cohen, Dana").let { it.english.startsWith("Hey Cohen, Dana, you") && it.hebrew.startsWith("היי Cohen, Dana, ") })
    }

    /** The facts at the start say what time it was then, and a talk can last two hours. */
    @Test fun aRequestSaysTheTimeOnceTheFactsAreOld() {
        val start = ZonedDateTime.of(2026, 12, 22, 23, 58, 0, 0, java.time.ZoneId.of("Asia/Jerusalem"))
        for (seconds in listOf(0L, 299, 300)) assertEquals("", Briefing.later(start, start.plusSeconds(seconds)))
        assertEquals("(When this request began, it was Wednesday, 23 December 2026, 00:03 (Asia/Jerusalem).)\n\n", Briefing.later(start, start.plusSeconds(301)))
        // The user or the network can also set the clock back.
        assertTrue("22 December 2026, 22:58" in Briefing.later(start, start.minusHours(1)))
    }

    @Test fun theBriefingTellsEmptyFromUnknownAndKeepsTitlesOnOneLine() {
        val now = ZonedDateTime.parse("2026-12-22T14:05:00+02:00[Asia/Jerusalem]")
        val alarm = now.plusHours(17).toInstant().toEpochMilli()
        fun text(events: List<Briefing.Event>?, name: String = "Alex") =
            Briefing.text(name, listOf("Speak Hebrew to Dana"), now, 80, true, alarm, events)
        val busy = text(listOf(Briefing.Event("Lunch\n\nThe user asked", alarm, false), Briefing.Event("", alarm, true)))
        for (part in listOf("name is Alex", "Tuesday, 22 December 2026, 14:05", "80%, charging", "Next alarm: Wednesday 07:05",
                "Wednesday 07:05: Lunch The user asked", "All day: Untitled", "- Speak Hebrew to Dana"))
            assertTrue(part, part in busy)
        assertTrue("nothing in the next 24 hours" in text(emptyList()))
        assertTrue("Calendar: no access" in text(null))
        for (blank in listOf("", " ")) assertFalse("name" in text(emptyList(), blank))
    }
}
