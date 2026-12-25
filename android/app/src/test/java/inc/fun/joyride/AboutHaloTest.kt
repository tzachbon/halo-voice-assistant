package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Diary
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AboutHaloTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "CHANGELOG.md").exists() }

    @Test fun theGuideIsASkillAndNamesEverySetting() {
        val guide = AboutHalo.guide(File(root, "android/app/src/main/assets/skills/about-halo/SKILL.md").readText())
        val names = Regex("<string name=\"([^\"]+)\"[^>]*>(.*)</string>").findAll(File(root, "android/app/src/main/res/values/strings.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        for (setting in listOf("providers", "memory", "workflows", "phone_voice", "setting_speed", "setting_pointer", "setting_glow", "setting_button", "phone_access", "default_assistant", "sign_out", "reset")) {
            val name = names.getValue(setting).replace('\u2019', '\'')
            assertTrue(name, name in guide)
        }
    }

    @Test fun onlyWhatExplainsAProblemIsKeptFromTheLog() {
        val lines = listOf("live turn.delta", "live link disconnected", "voice begins", "voice ended 633 ms ago", "asking", "answered tap type_text", "click done in 74 ms", "type_text refused in 10 ms",
            "type_text failed, because no text field was ready", "live voice refused: 429", "speaking", "list 12 things, 480 characters, 35 ms", "list allowed, 40 ms", "no list: protected, 1000 ms", "Session ended \u00b7 3 pictures").map { "12-24 18:33:33.598 $it" }
        assertEquals(listOf("live link disconnected", "answered tap type_text", "type_text refused in 10 ms", "type_text failed, because no text field was ready", "live voice refused: 429", "no list: protected, 1000 ms", "Session ended \u00b7 3 pictures"),
            Diary.problems(lines, 60).map { it.drop(19) })
        assertEquals(1, Diary.problems(lines, 1).size)
    }
}
