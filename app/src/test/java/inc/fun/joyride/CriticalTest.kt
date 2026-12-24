package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.junit.Assert.*
import org.junit.Test

class CriticalTest {
    @Test fun buttonsThatCannotBeTakenBackAreFound() {
        for (label in listOf("Send", "SEND", "Send message", "Send money", "Send me 50 dollars", "Pay \u20aa269", "Buy now", "Place your order", "Delete", "Delete 3 items", "Post", "Submit", "Book now", "Call", "Call Dana Levi",
            "Pay \u20aa1,234.50 with Visa", "Confirm & pay", "Place order \u00b7 $23.40", "Order now \u20aa89", "Order for $20", "Book now for tonight", "Buy 3 pizzas and get one for free",
            "Post comment", "Post your reply", "Book appointment", "Book a table", "Confirm reservation", "Order again", "Remove account", "Order 2 items", "Subscribe now", "Complete purchase",
            "Reserve a table", "Confirm transfer", "Reset all settings", "Book a table for two at eight", "Check out", "Transfer",
            // Such a word can stand anywhere in a short name.
            "Agree and pay", "Continue to pay", "Proceed to payment", "Go to checkout", "1-tap buy", "Withdraw", "Close account", "Yes, delete it", "Permanently delete",
            "Confirm and pay with Google Pay", "Place order and pay with Google Pay", "Pay \u20aa89.00 to Wolt Enterprises Israel Ltd", "Delete all photos from this device"))
            assertTrue(label, Critical.of(label))
        for (label in listOf("שלח", "שליחה", "לתשלום", "אישור תשלום", "בצע תשלום", "המשך לתשלום", "הסר חשבון", "הזמן 2 פריטים", "שריין שולחן", "אשר העברה", "אישור מחיקה", "הזמן שולחן", "קבע תור"))
            assertTrue(label, Critical.of(label))
    }

    @Test fun ordinaryButtonsAreHalos() {
        for (label in listOf("", "Open", "Next", "OK", "Save", "Search", "Order history", "Purchase history", "Post office", "Call log", "Call history", "Call of Duty", "Check out our menu", "23.40", "Remove ads and more", "Sent", "Payments",
            "Book club", "Order matters more than you may think", "Post code", "Reset zoom", "Send me the photos when you are home", "Play", "e4", "חיפוש", "אישור", "הזמן שנותר"))
            assertFalse(label, Critical.of(label))
        // A very long text must not keep the phone busy.
        val began = System.nanoTime()
        Critical.of("book " + "word ".repeat(20_000))
        assertTrue(System.nanoTime() - began < 1_000_000_000)
    }

    /** Only these can be the button for a WhatsApp message that the user agreed to. */
    @Test fun onlyAPlainSendSendsAMessage() {
        for (label in listOf("Send", "SEND", "Send message", "שליחה", "שלח")) assertTrue(label, Critical.sends(label))
        for (label in listOf("", "Send money", "Send and pay", "Send 50", "Send payment", "Send to all", "Resend", "Voice message")) assertFalse(label, Critical.sends(label))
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

    @Test fun aSliderThatPaysIsTheUsers() {
        for (label in listOf("Slide to pay", "Swipe to confirm order", "Swipe right to pay \u20aa89", "Slide to confirm", "Swipe up to confirm", "Swipe up to submit", "Slide down to pay", "Slide to accept", "\u05d4\u05d7\u05dc\u05e7 \u05dc\u05ea\u05e9\u05dc\u05d5\u05dd",
            "Slide to pay \u20aa89 to Wolt Enterprises Israel Ltd", "Slide to send money to Dana Levi now", "Slide to remove account")) assertTrue(label, Critical.slides(label))
        for (label in listOf("Slide to unlock", "Swipe for more", "Swipe up for more", "Pay", "Drag to reorder", "")) assertFalse(label, Critical.slides(label))
    }

    /** Beside a button, only a clock may have run on since the picture. */
    @Test fun aRowThatChangedIsNotTheSame() {
        assertTrue(Texts.alike("Now 10:29", "Now 10:30", 1_000))
        for ((before, now) in listOf("Order 123" to "Order 456", "Alarm 07:00" to "Alarm 08:00", "Dinner at 19:00" to "Dinner at 19:15", "19:00" to "18:45", "Meeting #" to "Meeting 19:00",
            "Starts 18:00, ends 19:00" to "Starts 17:45, ends 18:45")) assertFalse(before, Texts.alike(before, now, 15_000))
        assertEquals(Texts.timeless("Pay\n04:59"), Texts.timeless("Pay\n04:42"))
        assertNotEquals(Texts.timeless("Order 123"), Texts.timeless("Order 456"))
    }

    @Test fun whatIsCheckedIsWhatIsTouched() {
        assertEquals(267, onScreen(100, 540, 1440))
        assertEquals(0, onScreen(0, 540, 1440))
        assertEquals(540 to 1212, captureSize(1080, 2426))
        assertEquals(1212 to 540, captureSize(2426, 1080))
    }
}
