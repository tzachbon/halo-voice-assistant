package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CriticalTest {
    private class Case(val rule: String, val texts: List<String>, val expect: Boolean)

    /** The iPhone app is tested with the same file, so both leave the same buttons to the user. */
    private val cases = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "shared/cases/critical.json") }.first(File::exists).let { file ->
        JSONArray(file.readText()).let { all -> List(all.length()) { all.getJSONObject(it) } }.map { c ->
            Case(c.getString("rule"), c.getJSONArray("texts").let { texts -> List(texts.length(), texts::getString) }, c.getBoolean("expect"))
        }
    }

    @Test fun everyNameIsJudgedAsInTheSharedCases() {
        // Fewer means that some got lost.
        assertTrue("${cases.size} cases", cases.size >= 374)
        for (c in cases) assertEquals("${c.rule} ${c.texts}", c.expect, when (c.rule) {
            "of" -> Critical.of(c.texts.single())
            // Several texts on one button, or a row of a list
            "row" -> Critical.of(c.texts)
            // Only in Android's settings, where they give an app access
            "grants" -> Critical.grants(c.texts.single())
            // Only these can be the button for a WhatsApp message that the user agreed to.
            "sends" -> Critical.sends(c.texts.single())
            // Halo asks before it presses these. Every other critical button stays the user's.
            "writes" -> Critical.writes(c.texts.single())
            "money" -> Critical.money(c.texts.single())
            "slides" -> Critical.slides(c.texts.single())
            else -> error("unknown rule ${c.rule}")
        })
    }

    @Test fun aVeryLongTextDoesNotKeepThePhoneBusy() {
        val began = System.nanoTime()
        Critical.of("book " + "word ".repeat(20_000))
        assertTrue(System.nanoTime() - began < 1_000_000_000)
    }

    /** Only in Android's settings, where they give an app access. */
    @Test fun givingAnAppAccessIsTheUsers() {
        for (app in listOf("com.android.settings", "com.samsung.accessibility")) assertTrue(app, Critical.users(listOf("Allow", "Halo Controls"), app))
        for (app in listOf("com.example.browser", null)) assertFalse("$app", Critical.users(listOf("Allow"), app))
        assertTrue(Critical.users(listOf("Pay"), null))
    }

    /** A yes to deleting a workflow of Halo's own. */
    @Test fun aYesToDeletingIsOnlyThat() {
        for (yes in listOf("yes", "sure, go ahead", "do it", "press it", "approved", "delete it", "\u05db\u05df", "\u05ea\u05de\u05d7\u05e7")) {
            assertTrue(yes, Consent.deletes(yes))
            assertFalse(yes, Consent.declines(yes))
        }
        for (other in listOf("no", "yes but not that one", "wait", "what is it", "don't delete it", "yes, no", "send it", "send it to Dana", "pay", "yes, pay", "keep it", "save it", "remember that", "")) assertFalse(other, Consent.deletes(other))
        for (no in listOf("no", "don't pay", "no, don't send it", "cancel", "\u05dc\u05d0", "\u05d0\u05dc \u05ea\u05e9\u05dc\u05dd")) assertTrue(no, Consent.declines(no))
        for (other in listOf("no, use the other card", "pay")) assertFalse(other, Consent.declines(other))
        for (yes in listOf("delete it", "pay", "send it")) assertFalse(yes, Consent.keeps(yes))
    }

    /** Beside a button, only a clock may have run on since the picture. */
    @Test fun aRowThatChangedIsNotTheSame() {
        assertTrue(Texts.alike("Now 10:29", "Now 10:30", 1_000))
        for ((before, now) in listOf("Order 123" to "Order 456", "Alarm 07:00" to "Alarm 08:00", "Dinner at 19:00" to "Dinner at 19:15", "19:00" to "18:45", "Meeting #" to "Meeting 19:00",
            "Starts 18:00, ends 19:00" to "Starts 17:45, ends 18:45")) assertFalse(before, Texts.alike(before, now, 15_000))
        // A countdown runs down beside a button that Halo only circles, but not to any other time.
        assertTrue(Texts.alike("Pay\n04:59", "Pay\n04:52", 6_000, down = true))
        for ((before, now) in listOf("Meeting 09:00" to "Meeting 18:00", "Meeting 18:00" to "Meeting 09:00", "Meeting 09:00" to "Meeting #", "Order 123" to "Order 456"))
            assertFalse(before, Texts.alike(before, now, 6_000, down = true))
    }

    @Test fun whatIsCheckedIsWhatIsTouched() {
        assertEquals(267, onScreen(100, 540, 1440))
        assertEquals(0, onScreen(0, 540, 1440))
        assertEquals(540 to 1212, captureSize(1080, 2426))
        assertEquals(1212 to 540, captureSize(2426, 1080))
    }
}
