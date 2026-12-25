package inc.`fun`.joyride.skydive

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingOrderTest {
    private fun order(vararg parts: Pair<String, IntArray>) = readingOrder(parts.toList()) { it.second }.joinToString(" ") { it.first }
    private fun at(left: Int, top: Int, right: Int, bottom: Int) = intArrayOf(left, top, right, bottom)

    /** Such a list is built from the bottom up, and its messages stand left or right. */
    @Test fun aChatIsReadFromTheTop() = assertEquals("old mine new",
        order("new" to at(0, 500, 300, 600), "mine" to at(400, 350, 720, 450), "old" to at(0, 200, 300, 300)))

    /** A heading that stays while the list scrolls under it comes last. */
    @Test fun aHeadingOverTheListComesFirst() = assertEquals("heading soup cake",
        order("soup" to at(0, 120, 720, 220), "cake" to at(0, 220, 720, 320), "heading" to at(0, 100, 720, 180)))

    @Test fun aGridAndARowKeepTheirOrder() {
        assertEquals("soup cake bread", order("soup" to at(0, 0, 300, 200), "cake" to at(320, 0, 620, 210), "bread" to at(0, 220, 300, 420)))
        assertEquals("right left", order("right" to at(400, 10, 700, 60), "left" to at(0, 0, 300, 70)))
    }

    @Test fun whatHasNoSizeChangesNothing() = assertEquals("empty old new",
        order("new" to at(0, 500, 300, 600), "empty" to at(0, 0, 0, 0), "old" to at(0, 200, 300, 300)))
}
