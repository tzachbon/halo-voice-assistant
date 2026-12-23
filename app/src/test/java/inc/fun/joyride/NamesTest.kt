package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Phrases
import org.junit.Assert.*
import org.junit.Test

class NamesTest {
    private fun rows(vararg names: String) = names.mapIndexed { i, name -> PhoneRow(i.toLong(), name, "05$i", false, true) }
    private val book = rows("Dana Levi", "Michael Cohen", "יעל כהן", "דוד", "Shira", "אמא", "Jonathan Work", "Eli")
    private fun found(heard: String, rows: List<PhoneRow> = book) = (PhoneActions.closest(heard, rows) as? Person.Found)?.name

    @Test fun theClosestNameWins() {
        for ((heard, name) in listOf("Dana Levy" to "Dana Levi", "Dina Levi" to "Dana Levi", "Micheal" to "Michael Cohen", "Michael Kohen" to "Michael Cohen",
            "Sheera" to "Shira", "Jonatan" to "Jonathan Work")) assertEquals(heard, name, found(heard))
        assertTrue((PhoneActions.closest("Sheera", book) as Person.Found).close)
    }

    @Test fun hebrewAndEnglishSpellingsMatch() {
        for ((heard, name) in listOf("David" to "דוד", "Yael Cohen" to "יעל כהן", "דנה לוי" to "Dana Levi", "שירה" to "Shira", "מיכאל כהן" to "Michael Cohen"))
            assertEquals(heard, name, found(heard))
    }

    @Test fun aNameThatOnlyStartsTheSameIsNotASureMatch() {
        val dana = rows("Dana")
        val both = rows("Dana", "דן")
        assertTrue((PhoneActions.match("Dan", dana) { dana } as Person.Found).close)
        assertTrue(PhoneActions.match("Dan", dana) { both } is Person.Unclear)
        assertEquals(Person.Found("Dana Levi", "050"), PhoneActions.match("dana", rows("Dana Levi")) { book })
        // Android can find someone by nickname.
        assertEquals(Person.Found("Robert", "050", close = true), PhoneActions.match("Dad", rows("Robert")) { rows("Robert") })
    }

    @Test fun itAsksInsteadOfGuessing() {
        assertEquals(Person.Unclear(Phrases.noContact("Bartholomew")), PhoneActions.closest("Bartholomew", book))
        assertNull(found("Dona", rows("Dana", "Dina")))
        assertEquals(Person.Unclear(Phrases.noContact("Dana")), PhoneActions.closest("Dana", emptyList()))
    }
}
