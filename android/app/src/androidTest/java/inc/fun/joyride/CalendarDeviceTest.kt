package inc.`fun`.joyride

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Halo's calendar code against Android's own calendar. */
class CalendarDeviceTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val context = driver.targetContext
    private var calendar: TestCalendar? = null
    private fun at(text: String) = LocalDateTime.parse(text)

    @Before fun open() {
        for (permission in listOf("READ_CALENDAR", "WRITE_CALENDAR"))
            ParcelFileDescriptor.AutoCloseInputStream(driver.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.$permission")).use { it.readBytes() }
        assumeTrue("This device has someone's calendar", TestCalendar.none(context))
        calendar = TestCalendar(context)
    }
    @After fun close() { calendar?.close() }

    @Test fun whatHaloAddsIsWhereItSays() {
        for (zone in listOf("Asia/Jerusalem", "America/New_York")) {
            val halo = CalendarActions(context, ZoneId.of(zone))
            // Clocks change in New York on 14 March 2027.
            val lunch = CalendarEvent("Lunch $zone", at("2027-03-14T13:00"), at("2027-03-14T14:00"), false, "Cafe")
            val birthday = CalendarEvent("Birthday $zone", at("2027-03-15T00:00"), at("2027-03-16T00:00"), true)
            val night = CalendarEvent("Night $zone", at("2027-03-15T23:00"), at("2027-03-16T01:00"), false)
            for (event in listOf(lunch, birthday, night)) assertTrue(event.title, halo.add(event, halo.place()!!))
            fun on(day: String) = halo.read(at("${day}T00:00"), at("${day}T00:00").plusDays(1))!!.filter { zone in it.title }
            assertEquals(listOf(lunch), on("2027-03-14"))
            assertEquals(setOf(birthday, night), on("2027-03-15").toSet())
            assertEquals("Not the day after a birthday", listOf(night), on("2027-03-16"))
        }
    }

    @Test fun aRangeThatMakesNoSenseReadsNothing() {
        val halo = CalendarActions(context)
        assertNull(halo.read(at("2027-03-15T00:00"), at("2027-03-14T00:00")))
        assertNull(halo.read(at("2027-01-01T00:00"), at("2029-01-01T00:00")))
    }

    @Test fun withoutACalendarThatTakesItHaloSaysSo() {
        val place = CalendarActions(context).place()!!
        assertEquals("Halo test (halo-test)", place.title)
        calendar?.close()
        calendar = null
        assertNull(CalendarActions(context).place())
        assertFalse(CalendarActions(context).add(CalendarEvent("Lunch", at("2027-03-14T13:00"), at("2027-03-14T14:00"), false), place))
    }
}
