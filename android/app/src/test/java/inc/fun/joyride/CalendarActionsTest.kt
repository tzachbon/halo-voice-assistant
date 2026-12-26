package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Line
import inc.`fun`.joyride.skydive.LiveTurns
import inc.`fun`.joyride.skydive.Phrases
import inc.`fun`.joyride.skydive.ToolCall
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CalendarActionsTest {
    private fun at(text: String) = LocalDateTime.parse(text)
    private val jerusalem = ZoneId.of("Asia/Jerusalem")
    private val newYork = ZoneId.of("America/New_York")

    @Test fun onlyRealDatesAndTimesCount() {
        assertEquals(at("2026-12-25T00:00"), CalendarActions.moment("2026-12-25"))
        assertEquals("Until the end of that day", at("2026-12-26T00:00"), CalendarActions.moment("2026-12-25", endOfDay = true))
        assertEquals(at("2026-12-25T13:30"), CalendarActions.moment(" 2026-12-25 13:30 "))
        for (wrong in listOf("", "friday", "2026-02-30", "2026-12-25T25:00", "25/12/2026", "2026-12-25T13:30Z")) assertNull(wrong, CalendarActions.moment(wrong))
    }

    /** Birthdays must not move to the day before or after. */
    @Test fun aWholeDayStaysOnItsDayEverywhere() {
        for (zone in listOf(jerusalem, newYork, ZoneId.of("Pacific/Auckland"))) {
            val ms = CalendarActions.stored(at("2026-12-25T00:00"), true, zone)
            assertEquals(1_798_156_800_000L, ms)
            assertEquals(at("2026-12-25T00:00"), CalendarActions.local(ms, true, zone))
        }
        val birthday = CalendarEvent("Dana", at("2026-12-25T00:00"), at("2026-12-26T00:00"), true)
        fun on(day: String) = CalendarActions.inside(birthday, CalendarActions.moment(day)!!, CalendarActions.moment(day, true)!!)
        assertEquals(listOf(false, true, false), listOf("2026-12-24", "2026-12-25", "2026-12-26").map(::on))
    }

    @Test fun theTimeOnTheWallIsKeptAcrossAClockChange() {
        // Clocks go forward in New York on 14 March 2027.
        for (day in listOf("2027-03-13", "2027-03-14", "2027-03-15")) {
            val noon = at("${day}T12:00")
            assertEquals(noon, CalendarActions.local(CalendarActions.stored(noon, false, newYork), false, newYork))
        }
    }

    @Test fun whatTouchesTheRangeIsFound() {
        val from = at("2026-12-25T00:00")
        val to = at("2026-12-26T00:00")
        fun inside(start: String, end: String) = CalendarActions.inside(CalendarEvent("", at(start), at(end), false), from, to)
        assertTrue("Over midnight", inside("2026-12-24T23:00", "2026-12-25T01:00"))
        assertFalse("Ended at midnight", inside("2026-12-24T23:00", "2026-12-25T00:00"))
        assertFalse("Starts after", inside("2026-12-26T00:00", "2026-12-26T01:00"))
        assertTrue("A reminder without a length", inside("2026-12-25T00:00", "2026-12-25T00:00"))
    }

    @Test fun theModelSeesDaysAndIsToldWhenThereIsMore() {
        val from = at("2026-12-25T00:00")
        val to = at("2026-12-27T00:00")
        assertTrue(CalendarActions.text(emptyList(), from, to).startsWith("Nothing in the calendar from Friday, 25 December 2026 until"))
        val text = CalendarActions.text(listOf(CalendarEvent("Lunch\nwith Dana", at("2026-12-25T13:00"), at("2026-12-25T14:00"), false, "Cafe"),
            CalendarEvent("", at("2026-12-25T00:00"), at("2026-12-27T00:00"), true)), from, to)
        assertTrue(text, "- Friday, 25 December 2026, 13:00 to 14:00: Lunch with Dana, at Cafe" in text)
        assertTrue(text, "- Friday, 25 December 2026, all day until Saturday, 26 December 2026: Untitled" in text)
        assertFalse(text, "There are more" in text)
        val many = List(CalendarActions.MOST + 1) { CalendarEvent("e$it", from, to, false) }
        assertTrue(CalendarActions.text(many, from, to).endsWith("There are more. Ask for a shorter time to see them."))
    }

    private fun event(json: String) = CalendarActions.event(ToolCall("", "calendar_add", JSONObject(json)))

    @Test fun anEventNeedsRealTimesInTheRightOrder() {
        assertEquals(CalendarEvent("Lunch", at("2026-12-25T13:00"), at("2026-12-25T14:00"), false, "Cafe"), event("""{"title":" Lunch ","start":"2026-12-25T13:00","place":"Cafe"}"""))
        assertEquals("Both days included", CalendarEvent("Trip", at("2026-12-25T00:00"), at("2026-12-28T00:00"), true), event("""{"title":"Trip","start":"2026-12-25","end":"2026-12-27"}"""))
        for (wrong in listOf(""""start":"2026-12-25T13:00","end":"2026-12-25T12:00"""", """"start":"2026-12-25","end":"2026-12-24"""", """"start":"2026-12-25","end":"2026-12-25T12:00"""",
            """"start":"tomorrow"""", """"start":"2026-12-25T13:00","end":"soon"""")) assertNull(wrong, event("""{"title":"Lunch",$wrong}"""))
        assertNull(event("""{"title":" ","start":"2026-12-25"}"""))
    }

    /** In New York, 2:00 to 3:00 does not exist on 14 March 2027. Android would get another time than the one the user agreed to. */
    @Test fun aTimeThatTheClocksSkipIsRefused() {
        val before = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(newYork))
            for (skipped in listOf(""""start":"2027-03-14T02:30"""", """"start":"2027-03-14T02:30","end":"2027-03-14T04:00"""", """"start":"2027-03-14T01:30","end":"2027-03-14T02:30""""))
                assertNull(skipped, event("""{"title":"Lunch",$skipped}"""))
            // An hour after 1:30 it is 3:30, and the night when the clocks go back has every time.
            for ((start, end) in listOf("2027-03-14T01:30" to "2027-03-14T03:30", "2027-03-14T03:00" to "2027-03-14T04:00", "2026-11-01T01:30" to "2026-11-01T02:30")) {
                val event = event("""{"title":"Lunch","start":"$start"}""")!!
                assertEquals(at(start) to at(end), event.start to event.end)
                assertTrue(start, CalendarActions.stored(event.end, false, newYork) > CalendarActions.stored(event.start, false, newYork))
            }
            assertNotNull("A whole day", event("""{"title":"Trip","start":"2027-03-14"}"""))
        } finally { java.util.TimeZone.setDefault(before) }
    }

    /** It can be a shared one, so the user hears and sees where it goes. */
    @Test fun haloNamesTheCalendar() {
        for ((place, title) in listOf(CalendarPlace(1, "Family", "dana@example.com") to "Family (dana@example.com)", CalendarPlace(1, "dana@example.com", "Dana@example.com") to "dana@example.com",
            CalendarPlace(1, "", "dana@example.com") to "dana@example.com", CalendarPlace(1, "Work\n\u200b", "") to "Work")) {
            assertEquals(title, place.title)
            val line = Phrases.offerEvent(CalendarEvent("Lunch", at("2026-12-26T13:00"), at("2026-12-26T14:00"), false), place)
            assertTrue(line.english, " to the calendar $title: " in line.english && title in line.hebrew)
            // ChatGPT's voice has to say it word for word, or only a tap counts.
            assertTrue(LiveTurns.covers(line.english, line.english) && !LiveTurns.covers(line.english, line.english.replace(title, "yours")))
        }
    }

    /** Google names a main calendar after the address, and a voice never reads that as it is written, so a spoken yes would not count. */
    @Test fun theOnlyMainCalendarIsCalledThat() {
        val mine = CalendarPlace(7, "dana@example.com", "dana@example.com", main = true)
        val family = CalendarPlace(3, "Family", "dana@example.com")
        fun ask(vararg all: CalendarPlace) = CalendarActions.choose(all.toList())!!.let { it to Phrases.offerEvent(CalendarEvent("Lunch", at("2026-12-26T13:00"), at("2026-12-26T14:00"), false), it) }
        val (chosen, line) = ask(family, mine)
        assertEquals("The yes and the card are still about this one", 7L to "dana@example.com", chosen.id to chosen.title)
        assertTrue(line.english, "Should I add Lunch to your main calendar: " in line.english && "להוסיף ליומן הראשי שלך את Lunch: " in line.hebrew)
        assertTrue(LiveTurns.covers(line.english, line.english.replace(": ", ", ")))
        // Two accounts, also when Halo can't write to the other main calendar.
        for (takes in listOf(true, false)) ask(family, mine, CalendarPlace(9, "work@example.com", "work@example.com", main = true, takes = takes)).let { (place, question) ->
            assertEquals(7L, place.id)
            assertTrue(question.english, " to the calendar dana@example.com: " in question.english && "ליומן dana@example.com את" in question.hebrew)
        }
        // A main calendar with a name of its own, and one that is not a main calendar.
        assertTrue(" to the calendar Dana (dana@example.com): " in ask(family, mine.copy(name = "Dana")).second.english)
        assertTrue(" to the calendar dana@example.com: " in ask(mine.copy(main = false)).second.english)
        assertTrue("Halo can't write to the main one", " to the calendar Family (dana@example.com): " in ask(family, mine.copy(takes = false)).second.english)
        assertNull(CalendarActions.choose(listOf(mine.copy(takes = false))))
    }

    @Test fun haloAsksWithTheDayAndTheTime() {
        val today = java.time.LocalDate.of(2026, 12, 25)
        assertEquals(Line("Saturday, 26 December, 13:00 to 14:30", "יום שבת, 26 בדצמבר, 13:00 עד 14:30"), Phrases.moment(CalendarEvent("", at("2026-12-26T13:00"), at("2026-12-26T14:30"), false), today))
        assertEquals("Friday, 1 January 2027 to Sunday, 3 January 2027, all day", Phrases.moment(CalendarEvent("", at("2027-01-01T00:00"), at("2027-01-04T00:00"), true), today).english)
        assertTrue("What was not read aloud can't be agreed to", Phrases.offerEvent(CalendarEvent("Lunch", at("2026-12-26T13:00"), at("2026-12-26T14:00"), false, "Cafe"), CalendarPlace(1, "Family", "dana@example.com")).english.endsWith("13:00 to 14:00, at Cafe?"))
        assertTrue(Consent.adds("yes, add it") && Consent.adds("כן תוסיף") && Consent.adds("yes"))
        assertFalse(Consent.adds("add it on Sunday") || Consent.adds("no") || Consent.adds("send it"))
    }
}
