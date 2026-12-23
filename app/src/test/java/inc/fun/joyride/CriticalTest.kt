package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.PhoneCommand
import org.junit.Assert.*
import org.junit.Test

class CriticalTest {
    @Test fun buttonsThatCannotBeTakenBackAreFound() {
        for ((label, kind) in listOf("Send" to Critical.SEND, "SEND" to Critical.SEND, "Send message" to Critical.SEND, "\u05e9\u05dc\u05d7" to Critical.SEND,
            "\u05e9\u05dc\u05d9\u05d7\u05d4" to Critical.SEND, "Pay \u20aa269" to Critical.PAY, "Buy now" to Critical.PAY, "Place your order" to Critical.PAY, "\u05dc\u05ea\u05e9\u05dc\u05d5\u05dd" to Critical.PAY,
            "Delete" to Critical.DELETE, "Delete 3 items" to Critical.DELETE, "Post" to Critical.POST, "Submit" to Critical.OTHER, "Book now" to Critical.OTHER, "Call" to Critical.OTHER))
            assertEquals(label, kind, Critical.of(label))
    }

    @Test fun ordinaryButtonsDoNotAsk() {
        for (label in listOf("", "Open", "Next", "OK", "Save", "Search", "Order history", "Post office", "Call log", "Remove ads and more", "Sent", "Payments", "Book club",
            "Send me the photos when you are home", "Play", "e4", "\u05d7\u05d9\u05e4\u05d5\u05e9")) assertNull(label, Critical.of(label))
    }

    @Test fun aYesToAButtonIsOnlyAYes() {
        for (yes in listOf("yes", "sure, go ahead", "yes, pay", "submit it", "yes, send it", "do it", "approved", "\u05db\u05df", "\u05db\u05df, \u05dc\u05e9\u05dc\u05dd", "\u05ea\u05e9\u05dc\u05d7 \u05d0\u05ea \u05d6\u05d4")) {
            assertTrue(yes, Consent.approves(yes))
            assertFalse(yes, Consent.declines(yes))
        }
        for (other in listOf("no", "yes but change the address", "yes, pay with the other card", "wait", "what is it", "don't pay", "yes, no", "send it to Dana", "")) assertFalse(other, Consent.approves(other))
        for (no in listOf("no", "don't pay", "no, don't send it", "cancel", "\u05dc\u05d0", "\u05d0\u05dc \u05ea\u05e9\u05dc\u05dd")) assertTrue(no, Consent.declines(no))
        for (other in listOf("no, use the other card", "pay")) assertFalse(other, Consent.declines(other))
    }

    @Test fun openAiVoiceCanAskForTheCard() {
        val command = PhoneCommand.parse("@confirm/en Pay 20 dollars? | Example shop, headphones")!!
        assertEquals("Pay 20 dollars?", command.target)
        assertEquals("Example shop, headphones", command.text)
    }
}
