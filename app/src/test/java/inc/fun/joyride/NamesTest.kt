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

    @Test fun onlyAPersonTheUserNamedCanBeContacted() {
        assertTrue(Names.mentioned("Dana Levi", "please call dana levy"))
        assertTrue(Names.mentioned("דנה", "תתקשר לדנה"))
        assertTrue(Names.mentioned("Dana", "תתקשר לדנה"))
        assertFalse(Names.mentioned("Dana Levi", "please call dana"))
        assertFalse(Names.mentioned("Robert", "what does this message say"))
    }

    @Test fun onlyAClearYesConfirms() {
        for (yes in listOf("Yes", "yeah, do it", "כן", "בטח, תתקשר")) assertTrue(yes, Names.agrees(yes))
        for (no in listOf("no", "yes, no wait", "I'm not sure", "don't", "לא", "what time is it", "")) assertFalse(no, Names.agrees(no))
    }

    @Test fun itAsksInsteadOfGuessing() {
        assertEquals(Person.Unclear(Phrases.noContact("Bartholomew")), PhoneActions.closest("Bartholomew", book))
        assertNull(found("Dona", rows("Dana", "Dina")))
        assertEquals(Person.Unclear(Phrases.noContact("Dana")), PhoneActions.closest("Dana", emptyList()))
    }
}
