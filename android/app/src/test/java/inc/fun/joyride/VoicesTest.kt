package inc.`fun`.joyride.skydive

import org.junit.Assert.*
import org.junit.Test

class VoicesTest {
    private fun voice(name: String, region: String = "US", quality: Int = 400, online: Boolean = false,
        installed: Boolean = true, language: String = "en") = VoiceOption(name, language, region, quality, online, installed)

    @Test fun oldAndLongLanguageCodesMatchNewOnes() {
        for (code in listOf("iw", "he", "heb", "HE")) assertEquals("he", Voices.language(code))
        assertEquals("id", Voices.language("in"))
        assertEquals("yi", Voices.language("ji"))
        assertEquals("en", Voices.language("eng"))
        assertEquals("US", Voices.region("USA"))
        assertEquals("", Voices.region(""))
    }

    @Test fun theBestVoiceIsInstalledThenClearThenLocalThenOnline() {
        val all = listOf(voice("missing", quality = 500, installed = false), voice("low", quality = 300),
            voice("british", region = "GB"), voice("online", online = true), voice("offline"),
            voice("hebrew", quality = 500, language = "he"))
        fun best(vararg regions: String, saved: String? = null, online: Boolean = true) =
            Voices.usable(all, "en", regions.toList(), saved, online).firstOrNull()?.name
        assertEquals("online", best("US"))
        assertEquals("offline", best("US", online = false))
        assertEquals("british", best("GB", "US"))
        // No English voice is from Israel, so the usual region wins.
        assertEquals("offline", best("IL", "US", online = false))
        assertEquals("low", best("US", saved = "low"))
        // A chosen voice that is gone was not a known online one.
        assertEquals("offline", best("US", saved = "gone"))
        assertEquals("offline", best("US", saved = "missing"))
        assertEquals("offline", best("US", saved = "offline"))
        assertEquals("offline", best("US", saved = "online", online = false))
        assertTrue(Voices.usable(all, "fr", listOf("FR"), null, true).isEmpty())
    }

    @Test fun onlyASureGuessOnEnoughTextChangesTheLanguage() {
        val french = "Il est dix heures et demie"
        assertEquals("fr", Voices.next("en", french, Guess("fr", 0.9f)))
        assertEquals("en", Voices.next("en", french, Guess("fr", 0.4f)))
        assertEquals("en", Voices.next("en", french, null))
        assertEquals("he", Voices.next("he", "OK", Guess("en", 1f)))
        assertEquals("he", Voices.next("he", "10:30", Guess("en", 1f)))
        // A short answer in other letters cannot be read by the old voice.
        assertEquals("he", Voices.next("en", "כן", Guess("he", 0.9f)))
        assertEquals("he", Voices.next("en", "כן", null))
        assertEquals("en", Voices.next("en", french, Guess("und", 1f)))
    }

    @Test fun theUsersOwnWordsSwitchBetweenEnglishAndHebrew() {
        assertEquals("he", Voices.spoken("en", "תתקשר לדנה"))
        assertNull(Voices.spoken("he", "תתקשר לדנה"))
        for (text in listOf("please call Dana now", "text Dana hi", "call Dana")) assertEquals(text, "en", Voices.spoken("he", text))
        for (last in listOf("he", "en", "fr")) for (text in listOf("OK", "050 123 4567", "10:30 - 11:00")) assertNull("$last $text", Voices.spoken(last, text))
        assertNull(Voices.spoken("fr", "appelle Dana maintenant"))
    }

    @Test fun aChosenVoiceOnThePhoneKeepsThatLanguageOffline() {
        val all = listOf(VoiceOption("cloud", "en", "US", 500, true), VoiceOption("mine", "en", "US", 300, false), VoiceOption("other", "en", "US", 400, false))
        assertEquals(listOf("mine", "other"), Voices.usable(all, "en", listOf("US"), "mine", true).map { it.name })
        assertEquals("cloud", Voices.usable(all, "en", listOf("US"), null, true).first().name)
    }

    @Test fun anAnnouncementIsOnlyReadByAVoiceThatKnowsItsLetters() {
        assertEquals(Words("Calling Dana", "en", exact = true), Phrases.calling("Dana").announcement("en"))
        val hebrew = Phrases.texting("דנה", "אני מאחר")
        for (language in listOf("en", "he", "fr"))
            assertEquals(Words(hebrew.hebrew, "he", exact = true), hebrew.announcement(language))
        // Without a Hebrew voice, English works because every letter in it is Latin.
        assertEquals("Texting Dana: Late", Phrases.texting("Dana", "Late").announcement("he")?.english)
        assertNull(Phrases.calling("Дана").announcement("en"))
        assertNull(Phrases.texting("דנה", "Дана").announcement("he"))
    }

    @Test fun aLineAndItsVoiceAreAlwaysInTheSameLanguage() {
        val line = Phrases.texting("דנה", "אני מאחר")
        assertEquals(Words("Texting דנה: אני מאחר", "en"), line.words("en"))
        assertEquals("en", line.words("fr").language)
        val hebrew = Phrases.texting("Dana", "Late").words("he")
        assertEquals("he", hebrew.language)
        assertEquals("Texting Dana: Late", hebrew.english)
        assertTrue("Dana: Late" in hebrew.text)
    }

    /** Leaving it out would sound as if everything was fine. */
    @Test fun aPressWithoutANameSaysSo() {
        val line = Phrases.press("Chat", "", "Late", "Send")
        assertEquals("Chat, no name found: Late. Should I send it?", line.english)
        assertTrue(line.hebrew, line.hebrew.startsWith("Chat, לא נמצא שם: Late."))
        assertEquals("Chat, Dana: Late. Should I send it?", Phrases.press("Chat", "Dana", "Late", "Send").english)
    }
}
