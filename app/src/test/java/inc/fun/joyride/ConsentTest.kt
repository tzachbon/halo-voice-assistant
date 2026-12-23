package inc.`fun`.joyride

import org.junit.Assert.*
import org.junit.Test

class ConsentTest {
    @Test fun aPlainCallNeedsNoQuestion() {
        for ((who, text) in listOf("Dana" to "Call Dana", "Dana Levi" to "please call Dana Levi now", "mom" to "can you call my mom?", "דנה" to "תתקשר לדנה",
            "אמא" to "תתקשרי אל אמא בבקשה", "ג׳ון" to "תתקשר לג'ון", "0501234567" to "call 050 123 4567", "+972 50-123-4567" to "call +972 50 123 4567", "100" to "תחייג ל-100"))
            assertTrue(text, Consent.plainCall(who, text))
    }

    /** The screen can ask for a call to any of these, but the user did not. */
    @Test fun anythingElseIsAQuestion() {
        for ((text, names) in mapOf("what time is it" to listOf("Tim", "Tom", "Itai"), "tell me the time" to listOf("Mia", "me"),
            "remind me to call Dana" to listOf("Dana"), "תזכיר לי להתקשר לדנה" to listOf("דנה"), "give Dana directions" to listOf("Dana"),
            "call Dana Cohen" to listOf("Dana", "Cohen"), "call Dana's boss" to listOf("Dana"), "call Dana a liar" to listOf("Dana"),
            "don't call Dana" to listOf("Dana"), "אל תתקשר לדנה" to listOf("דנה"), "don't text or call Dana" to listOf("Dana"),
            "did I call Dana today" to listOf("Dana"), "text Dana hi" to listOf("Dana"), "call Dina" to listOf("Dana"),
            "remind me at 10:05" to listOf("100", "1005"), "call 100" to listOf("1001"), "call 1001" to listOf("100"), "" to listOf("Dana", ""), "call" to listOf(""),
            "call *123#" to listOf("123", "#123"), "call +123 456" to listOf("123456"), "call 123 456" to listOf("+123456")))
            for (name in names) assertFalse("$name: $text", Consent.plainCall(name, text))
    }

    @Test fun onlyABareYesAgrees() {
        for (yes in listOf("Yes", "yeah, do it", "go ahead", "that's right", "yes please", "yes please, now", "go for it", "of course", "yes, that's correct", "correct", "נכון", "yes, right now", "כן", "בטח", "כן תודה")) for (toCall in listOf(true, false)) assertTrue(yes, Consent.agrees(yes, toCall))
        for (yes in listOf("send it", "yes, send it", "go ahead and send it", "please send it now", "yes, text her", "כן, תשלח את זה", "כן, תשלח", "כן, תשלח לה")) assertTrue(yes, Consent.agrees(yes, false) && !Consent.agrees(yes, true))
        for (yes in listOf("call", "yes, call her", "כן, תתקשר אליה")) assertTrue(yes, Consent.agrees(yes, true) && !Consent.agrees(yes, false))
        for (other in listOf("no", "yes, no wait", "please don't send it", "don't do it", "I'm not sure", "לא", "אל תשלח", "text Dana", "תשלח לדנה", "why Dana?", "Dana", "yes what time is it",
            "yes but say I'm late", "ask me later", "correct it", "please correct that", "yes, correct it", "go right", "go", "do", "it", "right it", "text", "send Dana", "send now to Robert", "מה", "please", "forget it", "not now", "actually never mind", "I changed my mind", "תעזוב", "never mind", "")) for (toCall in listOf(true, false)) assertFalse(other, Consent.agrees(other, toCall))
    }

    @Test fun aBareNoRefusesAndMoreIsANewRequest() {
        for (no in listOf("No", "no, stop", "please don't send it", "don't do it", "never mind", "forget it", "not now", "תעזוב", "לא", "לא תודה", "אל תשלח")) assertTrue(no, Consent.refuses(no))
        for (other in listOf("yes", "no, call Robert", "no, say I'm late", "לא, תשלח ליעל", "")) assertFalse(other, Consent.refuses(other))
    }
}
