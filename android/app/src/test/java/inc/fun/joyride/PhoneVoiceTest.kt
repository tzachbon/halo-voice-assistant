package inc.`fun`.joyride

import android.app.DownloadManager
import inc.`fun`.joyride.skydive.Voices
import org.junit.Assert.*
import org.junit.Test

class PhoneVoiceTest {
    @Test fun everyFileIsPinned() {
        for (part in PhoneVoice.PARTS) {
            assertTrue(part.name, Regex("[0-9a-f]{64}").matches(part.sha256))
            // A commit, never a branch that can change.
            assertTrue(part.name, Regex("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+").matches(part.address))
        }
        assertEquals(PhoneVoice.PARTS.size, PhoneVoice.PARTS.map { it.name }.distinct().size)
        // The page says 314 MB.
        assertEquals(314, (PhoneVoice.SIZE + 500_000) / 1_000_000)
    }

    @Test fun oneFailedFileFailsTheDownload() {
        val done = DownloadManager.STATUS_SUCCESSFUL
        assertEquals(PhoneVoice.State.CHECKING, PhoneVoice.together(listOf(done, done), 2))
        assertEquals(PhoneVoice.State.FAILED, PhoneVoice.together(listOf(done, DownloadManager.STATUS_FAILED), 2))
        // The user can remove one in Android's own list of downloads.
        assertEquals(PhoneVoice.State.FAILED, PhoneVoice.together(listOf(done), 2))
        assertEquals(PhoneVoice.State.LOADING, PhoneVoice.together(listOf(done, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PENDING), 3))
        assertEquals(PhoneVoice.State.WAITING, PhoneVoice.together(listOf(done, DownloadManager.STATUS_PAUSED), 2))
    }

    /** The model wrote "don't send" as "send" in 4 of 12 recordings. */
    @Test fun inHebrewOnlyABareYesCounts() {
        assertTrue(Consent.agrees("לשלוח", false, listOf("Dana")))
        for (words in listOf("לשלוח", "מאשר", "כן, לשלוח", "כן, תשלח", "כן, אבל לשלוח", "send לדנה")) assertFalse(words, Consent.certain(words))
        for (words in listOf("כן", "כן.", "כן, בבקשה", "כן כן, תודה רבה", "yes, send it")) {
            assertTrue(words, Consent.certain(words))
            assertTrue(words, Consent.agrees(words, false, listOf("Dana")))
        }
        // "No, thanks" can lose its "no", and a text that was just announced would go out.
        for (words in listOf("תודה", "תודה רבה")) {
            assertTrue(words, Consent.lets(words, "", false))
            assertFalse(words, Consent.certain(words))
        }
        // These keep the card, so the user can tap it.
        assertTrue(Consent.unsure("כן, תשלחה"))
        assertFalse(Consent.unsure("כן"))
        assertFalse(Consent.unsure("לא"))
    }

    @Test fun anUnlikelyLanguageIsHebrewOnlyForSomeoneWhoUsesIt() {
        assertEquals("en", Voices.heard("en", "he", true))
        assertEquals("he", Voices.heard("iw", "en", false))
        assertEquals("he", Voices.heard("ar", "he", false))
        assertEquals("he", Voices.heard("el", "en", true))
        assertEquals("en", Voices.heard("cy", "en", false))
    }
}
