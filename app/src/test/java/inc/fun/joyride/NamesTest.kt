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
        val daniel = rows("Daniel Cohen", "Dina")
        assertEquals(Person.Unclear(Phrases.whichContact(listOf("Dina", "Daniel Cohen"))), PhoneActions.match("Dan", daniel.take(1)) { daniel })
        assertEquals("Daniel Cohen", (PhoneActions.match("Daniel", daniel.take(1)) { daniel } as Person.Found).name)
        // Android found both, so one that fits better is still a question, but the exact name is not.
        assertTrue(PhoneActions.match("Dana", rows("Dana Levi", "Danaher")) { book } is Person.Unclear)
        assertEquals("Dana", (PhoneActions.match("Dana", rows("Dana Levi", "Dana")) { book } as Person.Found).name)
        // Only three are named, so the one that sounds the same must be among them.
        val many = rows("Daniel", "Danielle", "Daniella", "דן")
        assertTrue((PhoneActions.match("Dan", many.take(3)) { many } as Person.Unclear).question.english.contains("דן"))
        // Also when one of them has exactly that word.
        val whole = rows("Daniel", "Daniella", "Danny", "Shay Dan")
        assertTrue((PhoneActions.match("Dan", whole) { whole } as Person.Unclear).question.english.contains("Shay Dan"))
        // Android can find someone by nickname.
        assertTrue(PhoneActions.match("Dad", rows("Robert")) { rows("Robert", "Dudi") } is Person.Unclear)
        assertEquals(Person.Found("Robert", "050", close = true), PhoneActions.match("Dad", rows("Robert")) { rows("Robert") })
    }

    @Test fun itAsksInsteadOfGuessing() {
        assertEquals(Person.Unclear(Phrases.noContact("Bartholomew")), PhoneActions.closest("Bartholomew", book))
        assertNull(found("Dona", rows("Dana", "Dina")))
        assertEquals(Person.Unclear(Phrases.noContact("Dana")), PhoneActions.closest("Dana", emptyList()))
    }
}
