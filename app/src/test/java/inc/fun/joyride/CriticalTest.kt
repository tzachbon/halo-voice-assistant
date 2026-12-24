package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.junit.Assert.*
import org.junit.Test

class CriticalTest {
    /** What Halo asks about: a message, a post, and a workflow of its own to delete. */
    private val own = mapOf(Critical.SEND to listOf("yes, send it", "\u05ea\u05e9\u05dc\u05d7 \u05d0\u05ea \u05d6\u05d4"), Critical.POST to listOf("post it"),
        Critical.DELETE to listOf("delete it", "\u05ea\u05de\u05d7\u05e7"))

    @Test fun buttonsThatCannotBeTakenBackAreFound() {
        for ((label, kind) in listOf("Send" to Critical.SEND, "SEND" to Critical.SEND, "Send message" to Critical.SEND, "\u05e9\u05dc\u05d7" to Critical.SEND,
            "\u05e9\u05dc\u05d9\u05d7\u05d4" to Critical.SEND, "Pay \u20aa269" to Critical.PAY, "Buy now" to Critical.PAY, "Place your order" to Critical.PAY, "\u05dc\u05ea\u05e9\u05dc\u05d5\u05dd" to Critical.PAY,
            "Delete" to Critical.DELETE, "Delete 3 items" to Critical.DELETE, "Post" to Critical.POST, "Submit" to Critical.OTHER, "Book now" to Critical.OTHER, "Call" to Critical.OTHER,
            "Pay \u20aa1,234.50 with Visa" to Critical.PAY, "Confirm & pay" to Critical.PAY, "Place order \u00b7 $23.40" to Critical.PAY, "Order now \u20aa89" to Critical.PAY,
            "Call Dana Levi" to Critical.OTHER, "Order for $20" to Critical.PAY, "Book now for tonight at the bistro" to Critical.OTHER, "Buy 3 pizzas and get one for free" to Critical.PAY))
            assertEquals(label, kind, Critical.of(label))
    }

    @Test fun ordinaryButtonsDoNotAsk() {
        for (label in listOf("", "Open", "Next", "OK", "Save", "Search", "Order history", "Post office", "Call log", "Call history", "Call of Duty", "Check out our menu", "23.40", "Remove ads and more", "Sent", "Payments", "Book club",
            "Send me the photos when you are home", "Play", "e4", "\u05d7\u05d9\u05e4\u05d5\u05e9")) assertNull(label, Critical.of(label))
    }

    @Test fun aYesToAButtonIsOnlyAYes() {
        for (kind in own.keys) for (yes in listOf("yes", "sure, go ahead", "do it", "press it", "approved", "\u05db\u05df")) {
            assertTrue(yes, Consent.approves(yes, kind))
            assertFalse(yes, Consent.declines(yes))
        }
        for (other in listOf("no", "yes but change the address", "yes, pay with the other card", "wait", "what is it", "don't pay", "yes, no", "send it to Dana", "pay", "yes, pay", "")) for (kind in own.keys) assertFalse(other, Consent.approves(other, kind))
        for (no in listOf("no", "don't pay", "no, don't send it", "cancel", "\u05dc\u05d0", "\u05d0\u05dc \u05ea\u05e9\u05dc\u05dd")) assertTrue(no, Consent.declines(no))
        for (other in listOf("no, use the other card", "pay")) assertFalse(other, Consent.declines(other))
    }

    /** "Delete it" is no yes to paying, and "keep it" is none to deleting. */
    @Test fun aYesNamesOnlyWhatHaloAskedAbout() {
        for ((asked, _) in own) for ((kind, words) in own) for (yes in words) assertEquals("$yes $asked", asked == kind, Consent.approves(yes, asked))
        for (kind in own.keys) for (other in listOf("keep it", "save it", "remember that")) assertFalse(other, Consent.approves(other, kind))
        for (yes in listOf("delete it", "pay", "send it")) assertFalse(yes, Consent.keeps(yes))
    }

    @Test fun aSliderThatPaysIsTheUsers() {
        for (label in listOf("Slide to pay", "Swipe to confirm order", "Swipe right to pay \u20aa89", "Slide to confirm", "Swipe up to confirm", "Swipe up to submit", "Slide down to pay", "\u05d4\u05d7\u05dc\u05e7 \u05dc\u05ea\u05e9\u05dc\u05d5\u05dd")) assertTrue(label, Critical.slides(label))
        for (label in listOf("Slide to unlock", "Swipe for more", "Swipe up for more", "Pay", "Drag to reorder", "")) assertFalse(label, Critical.slides(label))
        assertEquals(Critical.PAY, Critical.of("Slide to pay"))
    }

    @Test fun aPageThatChangedIsNotTheSame() {
        val before = listOf("Dana Levi", "Total", "$20.00", "Pay now", "online", "10:29")
        assertTrue(Texts.still(before, before, 0))
        // A clock runs, and a status comes and goes.
        assertTrue(Texts.still(before, listOf("Dana Levi", "Total", "$20.00", "Pay now", "typing\u2026", "10:30"), 20_000))
        // Nothing new either, and nothing that is ticked now.
        for (new in listOf("New", "Total 900", "Cc: Robert")) assertFalse(new, Texts.still(before, before + new, 5_000))
        assertFalse(Texts.still(listOf("Weekly", "\u2610", "Pay"), listOf("Weekly", "\u2611", "Pay"), 5_000))
        assertFalse(Texts.still(before, before.map { it.replace("20.00", "200.00") }, 5_000))
        assertFalse(Texts.still(before, before.map { it.replace("Dana", "Robert") }, 5_000))
        assertFalse(Texts.still(before, before + "Fee $5.00", 5_000))
        assertFalse(Texts.alike("Order 123", "Order 456", 60_000))
        assertFalse(Texts.alike("Alarm 07:00", "Alarm 08:00", 10_000))
        assertTrue(Texts.alike("Now 10:29", "Now 10:30", 1_000))
        // The same amounts in other places, a booking that moved, and a shop that only sounds like a status.
        assertFalse(Texts.still(listOf("Subtotal", "$100", "Total", "$20", "Pay"), listOf("Subtotal", "$20", "Total", "$100", "Pay"), 5_000))
        assertFalse(Texts.alike("Dinner at 19:00", "Dinner at 19:15", 13_000))
        assertFalse(Texts.alike("19:00", "18:45", 20_000))
        assertFalse(Texts.alike("Starts 18:00, ends 19:00", "Starts 17:45, ends 18:45", 15_000))
        assertFalse(Texts.still(listOf("Online Pharmacy", "Pay"), listOf("Another Pharmacy", "Pay"), 5_000))
        assertTrue(Texts.still(listOf("Dana", "last seen today at 10:30", "Send"), listOf("Dana", "Dana is typing\u2026", "Send"), 5_000))
    }

    @Test fun longButtonsAreFoundToo() {
        for (label in listOf("Confirm and pay with Google Pay", "Place order and pay with Google Pay", "Pay \u20aa89.00 to Wolt Enterprises Israel Ltd")) assertEquals(label, Critical.PAY, Critical.of(label))
        assertTrue(Critical.slides("Slide to pay \u20aa89 to Wolt Enterprises Israel Ltd"))
        assertTrue(Critical.slides("Slide to send money to Dana Levi now"))
        assertEquals(Critical.DELETE, Critical.of("Delete all photos from this device"))
        // A very long text must not keep the phone busy.
        val began = System.nanoTime()
        Critical.of("confirm " + "word ".repeat(20_000))
        assertTrue(System.nanoTime() - began < 1_000_000_000)
        for (label in listOf("Send me the photos when you are home")) assertNull(label, Critical.of(label))
    }

    /** Halo presses Send only when it surely sends a message. The rest is the user's. */
    @Test fun aSendThatCouldBeMoneyIsNoMessage() {
        fun writes(label: String, field: String = "I'm late", vararg page: String) = Critical.writes(label, listOf("Dana", field), page.toList())
        assertTrue(writes("Send"))
        assertTrue(writes("Send message", "See you at 8", "Dana Levi", "10:30"))
        for (line in listOf("24.12.2026", "24.12.26", "1/12/2026", "3 Europeans", "5 nissans", "1,200 members")) assertTrue(line, writes("Send", "Lunch?", line))
        assertTrue(Critical.writes("Send", listOf("050-1234567", "I'm late"), emptyList()))
        for (label in listOf("Send \u20aa50", "Send 50", "Send money", "Send payment", "Send gift")) assertFalse(label, writes(label))
        for (amount in listOf("50", "\u20aa50", "12.50", "50 \u20aa", "1,200")) assertFalse(amount, writes("Send", amount))
        for (line in listOf("Balance \u20aa1,240", "Fee 2.50", "20 dollars", "1,234.50", "NIS 20", "\u20b9500", "50 \u05e9\u05e7\u05dc\u05d9\u05dd")) assertFalse(line, writes("Send", "Lunch", line))
        assertFalse(Critical.writes("Send", emptyList(), listOf("Dana Levi")))
        assertFalse(Critical.writes("Send", listOf(""), listOf("Dana Levi")))
    }

    @Test fun whatIsCheckedIsWhatIsTouched() {
        assertEquals(267, onScreen(100, 540, 1440))
        assertEquals(0, onScreen(0, 540, 1440))
        assertEquals(540 to 1212, captureSize(1080, 2426))
        assertEquals(1212 to 540, captureSize(2426, 1080))
    }
}
