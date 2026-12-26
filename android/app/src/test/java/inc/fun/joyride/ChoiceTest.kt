package inc.`fun`.joyride

import inc.`fun`.joyride.Choice.Need.*
import inc.`fun`.joyride.skydive.Phrases
import inc.`fun`.joyride.skydive.Provider
import inc.`fun`.joyride.skydive.Provider.CHATGPT
import inc.`fun`.joyride.skydive.Provider.PHONE
import inc.`fun`.joyride.skydive.Provider.SELF
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ChoiceTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "CHANGELOG.md").exists() }
    private val strings = Regex("<string name=\"([^\"]+)\"[^>]*>(.*)</string>").findAll(File(root, "android/app/src/main/res/values/strings.xml").readText())
        .associate { it.groupValues[1] to it.groupValues[2] }
    private fun name(id: Int) = R.string::class.java.fields.first { it.getInt(null) == id }.name

    /** Vision and intelligence, voice, and conversation. "C" is ChatGPT, "S" is self-hosted and "P" is the phone itself, which can only be the voice. */
    private fun choice(letters: String) = letters.map { when (it) { 'C' -> CHATGPT; 'S' -> SELF; else -> PHONE } }.let { (brain, voice, talk) -> Choice(brain, voice, talk) }
    private val all = listOf("CCC", "CCS", "CSC", "CSS", "SCC", "SCS", "SSC", "SSS", "CPC", "CPS", "SPC", "SPS")
    private val sides = listOf(CHATGPT, SELF)

    /** With questions go Halo's memory and the facts about the day, so an update gives them to nobody new. */
    @Test fun withoutAPickQuestionsGoToWhoeverSeesTheScreen() {
        for (brain in sides) for (voice in Provider.entries) assertEquals("$brain $voice", brain, Choice(brain, voice, null).talk)
        assertFalse(Choice(SELF, SELF, null).chatGpt)
        assertFalse(R.string.sharing_talk in Choice(SELF, CHATGPT, null).shares(CHATGPT))
    }

    @Test fun aPickStaysWhateverElseChanges() {
        for (picked in sides) for (brain in sides) for (voice in Provider.entries)
            assertEquals("$brain $voice", picked, Choice(CHATGPT, SELF, picked).copy(brain = brain, voice = voice).talk)
    }

    @Test fun everyCombinationAsksOnlyForWhatItNeeds() {
        val needs = mapOf("CCC" to listOf(SIGN_IN), "CCS" to listOf(SIGN_IN, SERVER), "CSC" to listOf(SIGN_IN, VOICE), "CSS" to listOf(SIGN_IN, SERVER, VOICE),
            "SCC" to listOf(SIGN_IN, SERVER), "SCS" to listOf(SIGN_IN, SERVER), "SSC" to listOf(SIGN_IN, SERVER, VOICE), "SSS" to listOf(SERVER, VOICE),
            "CPC" to listOf(SIGN_IN, OWN_VOICE), "CPS" to listOf(SIGN_IN, SERVER, OWN_VOICE), "SPC" to listOf(SIGN_IN, SERVER, OWN_VOICE), "SPS" to listOf(SERVER, OWN_VOICE))
        assertEquals(all.toSet(), needs.keys)
        for ((letters, wanted) in needs) choice(letters).run {
            assertEquals(letters, wanted, missing(signedIn = false, serverReady = false, voiceReady = false, ownVoiceReady = false))
            assertEquals(letters, SIGN_IN in wanted, chatGpt)
            assertEquals(letters, SERVER in wanted, server)
            assertEquals(letters, wanted - SIGN_IN, missing(signedIn = true, serverReady = false, voiceReady = false, ownVoiceReady = false))
            assertEquals(letters, wanted - SERVER, missing(signedIn = false, serverReady = true, voiceReady = false, ownVoiceReady = false))
            assertEquals(letters, wanted - VOICE, missing(signedIn = false, serverReady = false, voiceReady = true, ownVoiceReady = false))
            assertEquals(letters, wanted - OWN_VOICE, missing(signedIn = false, serverReady = false, voiceReady = false, ownVoiceReady = true))
        }
    }

    @Test fun everyCombinationSaysWhoGetsWhat() {
        // What ChatGPT gets, and what the user's server gets.
        val parts = mapOf(
            "CCC" to ("sharing_notice" to ""),
            "CCS" to ("sharing_screen sharing_voice" to "sharing_talk"),
            "CSC" to ("sharing_screen sharing_talk_too" to ""),
            "CSS" to ("sharing_screen" to "sharing_talk"),
            "SCC" to ("sharing_talk sharing_voice" to "sharing_screen"),
            "SCS" to ("sharing_voice" to "sharing_screen sharing_talk_too"),
            "SSC" to ("sharing_talk" to "sharing_screen"),
            "SSS" to ("" to "sharing_screen sharing_talk_too"),
            // The voice on the phone shares nothing.
            "CPC" to ("sharing_screen sharing_talk_too" to ""),
            "CPS" to ("sharing_screen" to "sharing_talk"),
            "SPC" to ("sharing_talk" to "sharing_screen"),
            "SPS" to ("" to "sharing_screen sharing_talk_too"))
        assertEquals(all.toSet(), parts.keys)
        for ((letters, wanted) in parts)
            assertEquals(letters, wanted, choice(letters).run { shares(CHATGPT).joinToString(" ", transform = ::name) to shares(SELF).joinToString(" ", transform = ::name) })
    }

    /** What the requests of each side really hold: Briefing, Quotes, the picture, and about_halo. */
    @Test fun whoeverGetsSomethingIsNamedWithIt() {
        for (letters in all) for (who in sides) {
            val mine = choice(letters)
            val text = mine.shares(who).joinToString(" ") { strings.getValue(name(it)) }
            fun says(yes: Boolean, vararg words: String) = words.forEach { assertEquals("$letters $who $it: $text", yes, it in text) }
            val screen = mine.brain == who
            val questions = mine.talk == who
            val voice = who == CHATGPT && mine.voice == who
            says(screen || questions, "your name and what you asked Halo to remember", "time, battery, alarm and upcoming calendar events")
            says(screen, "your workflows", "settings and log")
            says(voice, "microphone")
            assertEquals("$letters $who: $text", screen, "pictures of your screen" in text)
            if (questions && !screen) says(true, "It gets no pictures", "answers your questions")
            if (screen || questions) assertTrue("$letters $who: $text", listOf("you and Halo said in the session", "everything you and Halo say").any { it in text })
            // The voice, the screen and the conversation can all hear a contact's name.
            says(screen || questions || voice, "contact")
            // Each of them gets the end of the talk that a session goes on with, also when someone else was chosen in that talk.
            says(screen || questions || voice, "When Halo goes on with a talk", "the last part of that talk")
            assertEquals("$letters $who", screen || questions || voice, text.isNotEmpty())
        }
    }

    /** It has no model that could see the screen or answer a question, and not every phone can run it. */
    @Test fun thePhoneItselfCanOnlyBeTheVoice() {
        assertEquals(sides, Choice.offered(voice = false, fits = true))
        assertEquals(sides, Choice.offered(voice = true, fits = false))
        assertEquals(sides + PHONE, Choice.offered(voice = true, fits = true))
        // Also when an older or broken setting says so.
        for (brain in sides) assertEquals(brain, Choice(brain, PHONE, PHONE).talk)
        for (letters in listOf("CPC", "SPS")) assertEquals(emptyList<Int>(), choice(letters).shares(PHONE))
    }

    /** "Want me to try again?" would not help. */
    @Test fun aRefusedQuestionSaysWhatToDo() {
        for (status in listOf(401, 403)) {
            assertEquals(Phrases.planFailed(status), Phrases.questionFailed(true, status))
            assertEquals(Phrases.serverRefused, Phrases.questionFailed(false, status))
        }
        for (status in listOf(null, 429, 500)) for (plan in listOf(true, false)) assertEquals(Phrases.questionFailed, Phrases.questionFailed(plan, status))
    }

    @Test fun haloKnowsItsThirdProvider() {
        val guide = AboutHalo.guide(File(root, "android/app/src/main/assets/skills/about-halo/SKILL.md").readText())
        assertTrue(strings.getValue("talk") in guide)
    }

    /** Only a search by ChatGPT exists, and its words can leave OpenAI. */
    @Test fun everyTextSaysWhoSearchesTheWeb() {
        for (letters in all) for (who in Provider.entries) {
            val mine = choice(letters)
            val text = mine.shares(who).joinToString(" ") { strings.getValue(name(it)) }
            assertEquals("$letters $who: $text", mine.talk == who, "search the web" in text && "search services" in text && "ChatGPT" in text)
            if (mine.talk == who) assertTrue("$letters $who: $text", "trick it into giving" in text)
        }
        for (file in listOf("README.md", "docs/index.html", "SECURITY.md", "fastlane/metadata/android/en-US/full_description.txt", "android/app/src/main/assets/skills/about-halo/SKILL.md")) {
            val text = File(root, file).readText()
            assertTrue(file, "search the web" in text && "search services" in text)
            assertFalse(file, "can't search the web yet" in text)
            if ("SKILL" !in file) assertTrue(file, Regex("trick (it|ChatGPT) into giving").containsMatchIn(text))
        }
    }
}
