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

    @Test fun theBestVoiceIsInstalledThenClearThenLocalThenOffline() {
        val all = listOf(voice("missing", quality = 500, installed = false), voice("low", quality = 300),
            voice("british", region = "GB"), voice("online", online = true), voice("offline"),
            voice("hebrew", quality = 500, language = "he"))
        fun best(vararg regions: String, saved: String? = null, online: Boolean = true) =
            Voices.best(all, "en", regions.toList(), saved, online)?.name
        assertEquals("offline", best("US"))
        assertEquals("british", best("GB", "US"))
        // No English voice is from Israel, so the usual region wins.
        assertEquals("offline", best("IL", "US"))
        assertEquals("low", best("US", saved = "low"))
        assertEquals("offline", best("US", saved = "missing"))
        assertEquals("online", best("US", saved = "online"))
        assertEquals("offline", best("US", saved = "online", online = false))
        assertNull(Voices.best(all, "fr", listOf("FR"), null, true))
        assertNull(Voices.best(emptyList(), "en", listOf("US"), null, true))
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

    @Test fun aLineAndItsVoiceAreAlwaysInTheSameLanguage() {
        val line = Phrases.texting("דנה", "אני מאחר")
        assertEquals(Words("Texting דנה: אני מאחר", "en"), line.words("en"))
        assertEquals("en", line.words("fr").language)
        val hebrew = Phrases.texting("Dana", "Late").words("he")
        assertEquals("he", hebrew.language)
        assertEquals("Texting Dana: Late", hebrew.english)
        assertTrue("Dana: Late" in hebrew.text)
    }
}
