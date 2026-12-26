package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.Diary
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AboutHaloTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "CHANGELOG.md").exists() }

    @Test fun theGuideIsASkillAndNamesEverySetting() {
        val guide = AboutHalo.guide(File(root, "android/app/src/main/assets/skills/about-halo/SKILL.md").readText())
        val names = Regex("<string name=\"([^\"]+)\"[^>]*>(.*)</string>").findAll(listOf("strings", "account").joinToString("") { File(root, "android/app/src/main/res/values/$it.xml").readText() }).associate { it.groupValues[1] to it.groupValues[2] }
        for (setting in listOf("halo_user", "user_log_out", "user_delete", "providers", "memory", "workflows", "phone_voice", "setting_speed", "setting_pointer", "setting_glow", "setting_button", "phone_access", "send_apps", "default_assistant", "sign_out", "reset")) {
            val name = names.getValue(setting).replace('\u2019', '\'')
            assertTrue(name, name in guide)
        }
    }

    @Test fun copyingKeepsOnlyTheLastSessionsTimingEvents() {
        val header = "session 0.13.4 chatgpt chatgpt"
        val time = "12-25 18:33:33.598 "
        val events = listOf(header, "text ready", "asking", "answered draw done", "draw done in 187 ms", "drew 3", "app unavailable",
            "live voice refused: 429", "speech recognition failed: 7", "no picture: app without content", "Connection timed out · 3 pictures", "Connection lost · 4 pictures",
            "pinch done in 133 ms", "pinch refused in 1 ms", "Max session length hit · 24 pictures", "Could not start. Check Halo Controls and try again. · 0 pictures",
            "Could not start. Check Settings → Providers. · 0 pictures", "ChatGPT didn't accept your sign-in. Open Settings → Switch account. · 0 pictures",
            "Your ChatGPT plan has no voice time left right now. · 0 pictures",
            "The ChatGPT voice didn't start (error 503). Try again, or choose another voice under Settings → Providers. · 0 pictures")
        val lines = listOf("session 0.13.3 self self", "command open") + events + listOf("live turn.delta", "unexpected private text", "command open Dana",
            "no picture: private text", "private reason · 2 pictures", "live voice refused: private", "Could not start. Check private text. · 0 pictures",
            "The ChatGPT voice didn't start (error private). Try again, or choose another voice under Settings → Providers. · 0 pictures")
        assertEquals(events.joinToString("\n") { time + it }, Diary.lastSession(lines.map { time + it }))
        assertEquals("", Diary.lastSession(listOf(time + "asking")))
        val own = listOf("session 0.13.5 chatgpt phone", "text ready", "Your phone has too little free memory for its own voice right now. Close some apps and try again. · 0 pictures")
        assertEquals(own.joinToString("\n") { time + it }, Diary.lastSession(own.map { time + it }))
        // The third one is who answers questions, since there are three choices.
        for (three in listOf("session 0.14.0 chatgpt chatgpt self", "session 0.14.0 self phone chatgpt")) assertEquals(time + three, Diary.lastSession(listOf(time + three)))
        assertEquals("", Diary.lastSession(listOf(time + "session 0.14.0 self self phone")))
        assertEquals(201, Diary.lastSession(listOf(time + header) + List(250) { time + "asking" }).lines().size)
    }

    @Test fun onlyWhatExplainsAProblemIsKeptFromTheLog() {
        val lines = listOf("live turn.delta", "live link disconnected", "voice begins", "voice ended 633 ms ago", "asking", "answered tap type_text", "click done in 74 ms", "type_text refused in 10 ms",
            "type_text failed, because no text field was ready", "live voice refused: 429", "speaking", "list 12 things, 480 characters, 35 ms", "list allowed, 40 ms", "no list: protected, 1000 ms", "Session ended \u00b7 3 pictures").map { "12-24 18:33:33.598 $it" }
        assertEquals(listOf("live link disconnected", "answered tap type_text", "type_text refused in 10 ms", "type_text failed, because no text field was ready", "live voice refused: 429", "no list: protected, 1000 ms", "Session ended \u00b7 3 pictures"),
            Diary.problems(lines, 60).map { it.drop(19) })
        assertEquals(1, Diary.problems(lines, 1).size)
    }
}
