package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Line
import inc.`fun`.joyride.skydive.Phrases
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class HaloTest {
    @Test fun onlyKnownCommandsAreRunInsteadOfSpoken() {
        assertEquals(PhoneCommand("open", "Clock", ""), PhoneCommand.parse("@open Clock"))
        assertEquals(PhoneCommand("sms", "Dana", "Late | sorry"), PhoneCommand.parse(" @SMS Dana | Late | sorry "))
        assertEquals(PhoneCommand("sms", "Dana", ""), PhoneCommand.parse("@sms Dana"))
        assertEquals(PhoneCommand("sms", "דנה", "אני מאחר"), PhoneCommand.parse("\u200f@sms \u2067דנה\u2069 | אני מאחר"))
        assertEquals(PhoneCommand("call", "אמא", ""), PhoneCommand.parse("@call אמא"))
        assertEquals(PhoneCommand("set", "pointer", "Comet", "he"), PhoneCommand.parse("@set/he pointer | Comet"))
        assertEquals(PhoneCommand("sms", "Dana", "Late", "he"), PhoneCommand.parse("@sms/he Dana | Late"))
        assertEquals(PhoneCommand("open", "Clock", "", "en"), PhoneCommand.parse("@open/EN Clock"))
        for (text in listOf("It is 9:41", "Email me @call Dana", "@dana hello", "@open", ""))
            assertNull(text, PhoneCommand.parse(text))
    }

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

    @Test fun memoryReplacesRepeatsAndStaysSmall() {
        assertEquals(listOf("B", "a b"), Memory.remember(listOf("A B", "B"), " a \n b "))
        assertNull(Memory.remember(emptyList(), " "))
        assertNull(Memory.remember(listOf("x".repeat(Memory.MAX_CHARS)), "y"))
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
