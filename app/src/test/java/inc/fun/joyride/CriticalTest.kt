package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.PhoneCommand
import org.junit.Assert.*
import org.junit.Test

class CriticalTest {
    @Test fun buttonsThatCannotBeTakenBackAreFound() {
        for ((label, kind) in listOf("Send" to Critical.SEND, "SEND" to Critical.SEND, "Send message" to Critical.SEND, "\u05e9\u05dc\u05d7" to Critical.SEND,
            "\u05e9\u05dc\u05d9\u05d7\u05d4" to Critical.SEND, "Pay \u20aa269" to Critical.PAY, "Buy now" to Critical.PAY, "Place your order" to Critical.PAY, "\u05dc\u05ea\u05e9\u05dc\u05d5\u05dd" to Critical.PAY,
            "Delete" to Critical.DELETE, "Delete 3 items" to Critical.DELETE, "Post" to Critical.POST, "Submit" to Critical.OTHER, "Book now" to Critical.OTHER, "Call" to Critical.OTHER,
            "Pay \u20aa1,234.50 with Visa" to Critical.PAY, "Confirm & pay" to Critical.PAY, "Place order \u00b7 $23.40" to Critical.PAY, "Order now \u20aa89" to Critical.PAY,
            "Call Dana Levi" to Critical.OTHER))
            assertEquals(label, kind, Critical.of(label))
    }

    @Test fun ordinaryButtonsDoNotAsk() {
        for (label in listOf("", "Open", "Next", "OK", "Save", "Search", "Order history", "Post office", "Call log", "Call history", "Call of Duty", "Check out our menu", "23.40", "Remove ads and more", "Sent", "Payments", "Book club",
            "Send me the photos when you are home", "Play", "e4", "\u05d7\u05d9\u05e4\u05d5\u05e9")) assertNull(label, Critical.of(label))
    }

    @Test fun aYesToAButtonIsOnlyAYes() {
        for (kind in Critical.entries + null) for (yes in listOf("yes", "sure, go ahead", "do it", "press it", "approved", "\u05db\u05df")) {
            assertTrue(yes, Consent.approves(yes, kind))
            assertFalse(yes, Consent.declines(yes))
        }
        for (other in listOf("no", "yes but change the address", "yes, pay with the other card", "wait", "what is it", "don't pay", "yes, no", "send it to Dana", "")) assertFalse(other, Consent.approves(other))
        for (no in listOf("no", "don't pay", "no, don't send it", "cancel", "\u05dc\u05d0", "\u05d0\u05dc \u05ea\u05e9\u05dc\u05dd")) assertTrue(no, Consent.declines(no))
        for (other in listOf("no, use the other card", "pay")) assertFalse(other, Consent.declines(other))
    }

    /** "Delete it" is no yes to paying, and "keep it" is none to deleting. */
    @Test fun aYesNamesOnlyWhatHaloAskedAbout() {
        val own = mapOf(Critical.SEND to listOf("yes, send it", "\u05ea\u05e9\u05dc\u05d7 \u05d0\u05ea \u05d6\u05d4"), Critical.POST to listOf("post it"),
            Critical.PAY to listOf("yes, pay", "\u05db\u05df, \u05dc\u05e9\u05dc\u05dd"), Critical.DELETE to listOf("delete it", "\u05ea\u05de\u05d7\u05e7"))
        for ((asked, _) in own) for ((kind, words) in own) for (yes in words) assertEquals("$yes $asked", asked == kind, Consent.approves(yes, asked))
        for (kind in Critical.entries + null) for (other in listOf("keep it", "save it", "remember that")) assertFalse(other, Consent.approves(other, kind))
        assertTrue(Consent.approves("submit it", Critical.OTHER, "Submit"))
        assertFalse(Consent.approves("call", Critical.OTHER, "Submit"))
        for (yes in listOf("delete it", "pay", "send it")) assertFalse(yes, Consent.keeps(yes))
    }

    @Test fun aSliderThatPaysIsTheUsers() {
        for (label in listOf("Slide to pay", "Swipe to confirm order", "Swipe right to pay \u20aa89", "Slide to confirm", "Swipe up to confirm", "Swipe up to submit", "Slide down to pay", "\u05d4\u05d7\u05dc\u05e7 \u05dc\u05ea\u05e9\u05dc\u05d5\u05dd")) assertTrue(label, Critical.slides(label))
        for (label in listOf("Slide to unlock", "Swipe for more", "Swipe up for more", "Pay", "Drag to reorder", "")) assertFalse(label, Critical.slides(label))
        assertEquals(Critical.PAY, Critical.of("Slide to pay"))
    }

    @Test fun aPageThatChangedIsNotTheSame() {
        val before = listOf("Dana Levi", "Total", "$20.00", "Pay now", "Offer ends in 04:59", "online")
        assertTrue(Texts.still(before, before, 0))
        // A countdown runs, and a status comes and goes.
        assertTrue(Texts.still(before, listOf("Dana Levi", "Total", "$20.00", "Pay now", "Offer ends in 04:40", "typing\u2026"), 20_000))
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
        // The word for the countdown can be a text of its own. It says nothing about other times.
        assertTrue(Texts.still(listOf("Time left", "04:59", "Pay"), listOf("Time left", "04:46", "Pay"), 13_000))
        assertFalse(Texts.still(listOf("Table at", "19:00", "Pay"), listOf("Table at", "18:45", "Pay"), 15_000))
        assertFalse(Texts.still(listOf("Time left", "Dinner at 19:00", "Pay"), listOf("Time left", "Dinner at 18:45", "Pay"), 15_000))
        assertTrue(Texts.alike("Time left\n04:59\nPay", "Time left\n04:46\nPay", 13_000))
        assertFalse(Texts.still(listOf("Online Pharmacy", "Pay"), listOf("Another Pharmacy", "Pay"), 5_000))
        assertTrue(Texts.still(listOf("Dana", "last seen today at 10:30", "Send"), listOf("Dana", "Dana is typing\u2026", "Send"), 5_000))
    }

    @Test fun theLabelIsReadUnlessTheQuestionSaysIt() {
        for ((question, label) in listOf("Pay now?" to "Subscribe", "Pay now?" to "Buy", "Pay now?" to "Pay $20 now")) assertFalse(label, Critical.says(question, label))
        for ((question, label) in listOf("Pay now?" to "Pay", "Send this message?" to "\u05e9\u05dc\u05d7", "Should I press Submit?" to "Submit")) assertTrue(label, Critical.says(question, label))
    }

    @Test fun twoButtonsNeverSayTheSame() {
        assertEquals("Yes", Phrases.yes(null, "Cancel").english)
        assertEquals("Book", Phrases.yes(Critical.OTHER, "Book").english)
        assertEquals(setOf(" euros "), LiveTurns.currencies("Pay \u20ac100"))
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
        for (label in listOf("Send me the photos when you are home", "Buy 3 pizzas and get one for free")) assertNull(label, Critical.of(label))
    }

    @Test fun anAmountIsAWhole() {
        assertEquals(setOf("1250", "2"), Critical.amounts("2 pizzas, 1,250 shekels."))
        assertEquals(setOf("1250.00"), Critical.amounts("Pay \u20ac1,250.00"))
        assertFalse("250" in Critical.amounts("Pay 1,250"))
        assertEquals(setOf("90", "12.50", "7"), Critical.prices("2 pizzas, 90 shekels, 12.50 and $7 for 3"))
        assertTrue(Critical.prices("2 pizzas at 20:00").isEmpty())
        assertEquals(setOf("0.50"), Critical.amounts("Pay $.50?"))
        assertEquals(setOf("900"), Critical.prices("Total: 900"))
        assertTrue(Critical.within(setOf("1900.00", "2"), setOf("1900")))
        assertFalse(Critical.within(setOf("1900"), setOf("900")))
        assertEquals(setOf("0.50"), Critical.prices("only .50 dollars"))
    }

    /** A model's question counts only when it is about what the button does. */
    @Test fun aQuestionTellsWhatItIsAbout() {
        for ((question, kind) in listOf("Pay 269 shekels?" to Critical.PAY, "Order the pizza?" to Critical.PAY, "Delete this photo?" to Critical.DELETE,
            "Send it to Dana?" to Critical.SEND, "Should I pay 900?" to Critical.PAY, "Do you want me to delete it" to Critical.DELETE, "Book the table?" to Critical.OTHER, "Open this photo?" to null, "" to null)) assertEquals(question, kind, Critical.asks(question))
    }

    @Test fun whatIsCheckedIsWhatIsTouched() {
        assertEquals(267, onScreen(100, 540, 1440))
        assertEquals(0, onScreen(0, 540, 1440))
    }

    @Test fun openAiVoiceCanAskForTheCard() {
        val command = PhoneCommand.parse("@confirm/en Pay 20 dollars? | Example shop, headphones")!!
        assertEquals("Pay 20 dollars?", command.target)
        assertEquals("Example shop, headphones", command.text)
    }
}
