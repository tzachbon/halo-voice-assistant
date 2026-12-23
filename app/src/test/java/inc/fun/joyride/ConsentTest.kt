package inc.`fun`.joyride

import org.junit.Assert.*
import org.junit.Test

class ConsentTest {
    private val verbs = listOf("call", "sms", "whatsapp")
    private fun after(text: String) = Consent().also { it.heard(text) }
    private fun answered(text: String, verb: String = "call", who: String = "Dana", choices: List<String> = listOf(who), message: Boolean = false) =
        after("what is this").also { it.asking(verb, who, choices, message); it.heard(text) }

    @Test fun aDirectRequestIsEnough() {
        for ((who, text) in listOf("Dana" to "Call Dana", "Dana Levi" to "please call Dana Levi now", "mom" to "can you call my mom?", "דנה" to "תתקשר לדנה",
            "אמא" to "תתקשרי אל אמא בבקשה", "ג׳ון" to "תתקשר לג'ון", "0501234567" to "call 050 123 4567", "+972 50-123-4567" to "call +972 50 123 4567", "100" to "תחייג 100"))
            assertEquals(text, who, after(text).allows("call", who))
        for ((who, text) in listOf("Dana" to "text Dana I'm late", "Dana" to "send a message to Dana", "Dana" to "send Dana a text saying hi",
            "Dana" to "WhatsApp Dana I'm not coming", "דנה" to "תשלח הודעה לדנה שאני מאחר", "דנה" to "תשלחי לדנה הודעה"))
            for (verb in listOf("sms", "whatsapp")) assertEquals(text, who, after(text).allows(verb, who))
    }

    /** The screen can ask for any of these, but the user did not. */
    @Test fun nothingElseIsARequest() {
        for ((text, names) in mapOf("what time is it" to listOf("Tim", "Tom", "Itai"), "read my messages" to listOf("Amy", "Mia", "Maya", "אמא"),
            "tell me the time" to listOf("Mia", "me"), "open the settings" to listOf("Ben"), "מה השעה" to listOf("אמא", "Shai"),
            "remind me to call Dana" to listOf("Dana"), "תזכיר לי להתקשר לדנה" to listOf("דנה"), "give Dana directions" to listOf("Dana"),
            "read me Dana's message" to listOf("Dana"), "what did the text to Dana say" to listOf("Dana"), "message Dana sent me" to listOf("Dana"),
            "text Dana's boss" to listOf("Dana"), "call Dana's boss" to listOf("Dana"), "call Dana a liar" to listOf("Dana"), "don't call Dana" to listOf("Dana"),
            "אל תתקשר לדנה" to listOf("דנה"), "don't text or call Dana" to listOf("Dana"), "did I call Dana today" to listOf("Dana"),
            "tell me what this says" to listOf("Mia", "Amy"), "give me the news" to listOf("Mia"), "תגיד לי מה כתוב פה" to listOf("אלי", "Lee"), "call Dina" to listOf("Dana"), "remind me at 10:05" to listOf("100", "1005"), "call 100" to listOf("1001"),
            "call 1001" to listOf("100"), "" to listOf("Dana", "")))
            for (name in names) for (verb in verbs) assertNull("$verb $name: $text", after(text).allows(verb, name))
        assertNull(after("call Dana").allows("sms", "Dana"))
        assertNull(after("text Dana hi").allows("call", "Dana"))
    }

    @Test fun aQuestionWaitsForTheNextWords() {
        val consent = after("text Dana hi").also { it.asking("sms", "Dana") }
        assertTrue(consent.waiting)
        consent.heard("yes")
        assertFalse(consent.waiting)
        assertEquals("Dana", consent.allows("sms", "Dana"))
    }

    @Test fun aRequestCountsOnce() {
        val consent = after("text Dana hi")
        assertEquals("Dana", consent.allows("sms", "Dana"))
        assertNull(consent.allows("sms", "Dana"))
        // Such as after a failed request or a cancelled message.
        val later = after("text Dana hi").also { it.heard("what time is it") }
        assertNull(later.allows("sms", "Dana"))
    }

    @Test fun onlyAYesOrTheNameConfirms() {
        for (yes in listOf("Yes", "yeah, do it", "כן", "Dana", "yes, call Dana")) assertEquals(yes, "Dana", answered(yes).allows("call", "Dana"))
        for (no in listOf("no", "yes, no wait", "I'm not sure", "לא", "what time is it", "why Dana?", "ask me later", "מה", "yes what time is it", "")) assertNull(no, answered(no).allows("call", "Dana"))
        assertNull(answered("yes").allows("sms", "Dana"))
        assertNull(answered("yes").allows("call", "Robert"))
        assertNull(answered("yes").also { it.heard("yes") }.allows("call", "Dana"))
    }

    @Test fun aChoiceIsOnePerson() {
        val danas = listOf("Dana Levi", "Dana Cohen")
        fun choose(text: String, who: String) = answered(text, choices = danas).allows("call", who)
        assertEquals("Dana Cohen", choose("Dana Cohen", "Dana Cohen"))
        assertEquals("Dana Cohen", choose("Cohen", "Cohen"))
        // The model can also repeat the first request.
        assertEquals("Dana Cohen", choose("Cohen please", "Dana"))
        assertNull(choose("Dana Cohen", "Dana Levi"))
        for (unclear in listOf("Dana", "yes", "Cohen or Levi", "who are they")) for (who in danas + "Dana") assertNull("$unclear $who", choose(unclear, who))
        assertEquals("Dana Levi", answered("yes", who = "Dina", choices = listOf("Dana Levi")).allows("call", "Dina"))
        // Two people with the same name are told apart by number.
        assertEquals("0501234567", answered("050 123 4567", choices = emptyList()).allows("call", "0501234567"))
        assertNull(answered("050 123 4567", choices = emptyList()).allows("call", "0509999999"))
    }

    @Test fun aMissingMessageContinuesTheRequest() {
        assertEquals("Dana", answered("I'm not coming", "sms", message = true).allows("sms", "Dana"))
        assertNull(answered("I'm late", "sms", message = true).allows("sms", "Robert"))
        assertNull(answered("never mind", "sms", message = true).allows("sms", "Dana"))
    }
}
