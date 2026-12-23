package inc.`fun`.joyride

import org.junit.Assert.*
import org.junit.Test

class ConsentTest {
    private fun after(vararg turns: Pair<String, String>) = Consent().also { for ((line, text) in turns) it.heard(text, line) }

    @Test fun aRequestNamesThePerson() {
        for ((who, text) in listOf("Dana" to "call Dana", "Dana Levi" to "please call Dana Levy", "mom" to "can you call my mom", "דנה" to "תתקשר לדנה",
            "Dana" to "תתקשר לדנה", "0501234567" to "call 050 123 4567", "100" to "dial 100", "Dana" to "give Dana a call"))
            assertTrue(text, after("" to text).allows("call", who))
        for ((who, text) in listOf("Dana" to "text Dana I'm late", "Dana" to "send a message to Dana", "Dana" to "send Dana a text", "דנה" to "ותשלח הודעה לדנה",
            "Dana" to "tell Dana I'm late", "אמא" to "תגיד לאמא שאני בדרך")) assertTrue(text, after("" to text).allows("sms", who))
    }

    /** The screen can ask for any of these, but the user did not. */
    @Test fun ordinaryWordsAllowNobody() {
        for ((text, names) in mapOf("what time is it" to listOf("Tim", "Tom", "Itai"), "read my messages" to listOf("Amy", "Mia", "Maya", "אמא"),
            "open the settings" to listOf("Ben"), "מה השעה" to listOf("אמא", "Shai"), "read me Dana's message" to listOf("Dana"),
            "read the text from Dana" to listOf("Dana"), "what did the text to Dana say" to listOf("Dana"), "don't call Dana" to listOf("Dana"),
            "אל תתקשר לדנה" to listOf("Dana"), "remind me at 10:05" to listOf("100", "1005"), "" to listOf("Dana")))
            for (name in names) for (verb in listOf("call", "sms", "whatsapp")) assertFalse("$verb $name: $text", after("" to text).allows(verb, name))
        val call = after("" to "call Dana")
        assertFalse(call.allows("sms", "Dana"))
        assertFalse(call.allows("call", "Robert"))
        assertFalse(after("" to "call 100").allows("call", "1001"))
    }

    @Test fun onlyAYesToTheQuestionConfirms() {
        fun answer(text: String, line: String = "Do you want me to call Dana?") = after("" to "what is this").also { it.asked("call"); it.heard(text, line) }
        for (yes in listOf("Yes", "yeah, do it", "כן", "Dana")) assertTrue(yes, answer(yes).allows("call", "Dana"))
        for (no in listOf("no", "yes, no wait", "I'm not sure", "לא", "what time is it", "read this please")) assertFalse(no, answer(no).allows("call", "Dana"))
        assertFalse(answer("yes").allows("sms", "Dana"))
        assertFalse(answer("yes").allows("call", "Robert"))
        assertFalse(answer("yes", "Opening Clock").allows("call", "Dana"))
        // The yes counts once.
        assertFalse(answer("yes").also { it.heard("what is this", "") ; it.heard("and this", "") }.allows("call", "Dana"))
    }

    @Test fun aQuestionFromHaloContinuesTheRequest() {
        val message = after("" to "text Dana")
        message.ran("sms", "Dana", "What should the message say?")
        message.heard("I'm late", "What should the message say?")
        assertTrue(message.allows("sms", "Dana"))
        val which = after("" to "call Dana")
        which.ran("call", "Dana", "I found Dana Levi and Dana Cohen. Which one?")
        which.heard("Levi", "I found Dana Levi and Dana Cohen. Which one?")
        assertTrue(which.allows("call", "Dana Levi"))
        val sent = after("" to "text Dana I'm late")
        sent.ran("sms", "Dana", "Texting Dana: I'm late")
        sent.heard("what does this say", "Sent.")
        assertFalse(sent.allows("sms", "Dana"))
    }
}
