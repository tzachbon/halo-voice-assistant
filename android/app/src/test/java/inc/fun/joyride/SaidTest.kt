package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.skydive.Said.Who.HALO
import inc.`fun`.joyride.skydive.Said.Who.YOU
import org.junit.Assert.*
import org.junit.Test

class SaidTest {
    private val said = Said()
    private val source = Said.Source("Weather", "https://example.com/weather")
    private fun all(mark: Int = 0, limit: Int = 1_000) = said.since(mark, limit).map { it.toString() }

    /** Two can talk at once. The line belongs where it began. */
    @Test fun aLineStandsWhereItBegan() {
        said.open(HALO, "h1")
        said.open(YOU, "y1")
        said.close(YOU, "y1", "  what about\n Rome ")
        // Nobody reads past a line that is still open.
        assertEquals(emptyList<String>(), all())
        assertEquals(0, said.mark)
        said.close(HALO, "h1", "Take a coat.")
        assertEquals(listOf("Halo: Take a coat.", "You: what about Rome"), all())
        assertEquals(2, said.mark)
    }

    @Test fun aReaderGoesOnWhereItStopped() {
        said.add(YOU, "one")
        val mark = said.mark
        said.open(YOU, "y1")
        said.add(HALO, "two")
        assertEquals(emptyList<String>(), all(mark))
        assertEquals(mark, said.mark)
        said.close(YOU, "y1", "")
        // Without words nothing was said, and it holds nobody up any more.
        assertEquals(listOf("Halo: two"), all(mark))
        assertEquals(emptyList<String>(), all(said.mark))
    }

    @Test fun theNewestLinesAreKept() {
        for (text in listOf("one", "two", "three")) said.add(YOU, text)
        assertEquals(listOf("You: two", "You: three"), all(limit = "You: two".length + "You: three".length))
        assertEquals(listOf("You: three"), all(limit = "You: two".length + "You: three".length - 1))
    }

    /** Halo gave that turn up, so its late end changes nothing. */
    @Test fun aLineIsClosedOnce() {
        said.open(HALO, "h1")
        said.close(HALO, "h1", "It is")
        said.close(HALO, "h1", "It is ten.")
        said.add(HALO, "Sent.")
        said.add(HALO, "Sent.")
        assertEquals(listOf("Halo: It is", "Halo: Sent.", "Halo: Sent."), all())
    }

    @Test fun theSorterGetsWhatWasSaidBeforeTheSentence() {
        for (text in listOf("one", "two", "three")) said.add(HALO, text)
        said.open(YOU, "y1")
        said.open(HALO, "h1")
        said.close(HALO, "h1", "later")
        said.close(YOU, "y1", "yes, please")
        assertEquals(listOf("Halo: two", "Halo: three"), said.before("y1", 2).map { it.toString() })
        assertEquals(listOf("You: yes, please", "Halo: later"), said.before("unknown", 2).map { it.toString() })
    }

    @Test fun sourcesBelongToTheFirstLineThatHasTheAnswer() {
        val pieces = listOf("It will rain in Rome tomorrow.", "Take a coat with you.")
        said.cite(pieces, listOf(source))
        said.add(YOU, pieces[0])
        said.add(HALO, "One moment.")
        said.add(HALO, "So, it will rain tomorrow.")
        said.add(HALO, pieces[1])
        assertEquals(listOf(0, 0, 1, 0), said.since(0, 1_000).map { it.sources.size })
        // Nobody said that answer, so its sources don't go to the next one.
        said.cite(pieces, listOf(source))
        said.cite(listOf("It is ten."), emptyList())
        said.add(HALO, "It is ten.")
        said.add(HALO, pieces[0])
        assertTrue(said.since(4, 1_000).all { it.sources.isEmpty() })
    }

    @Test fun halfOfTheWordsAreEnough() {
        assertTrue(Said.half("one two three four", "Two, and one."))
        assertFalse(Said.half("one two three four", "one one one"))
        assertFalse(Said.half("", "one"))
        assertTrue(Said.half("מחר יורד גשם ברומא", "אז מחר יורד שלג"))
    }
}
