package inc.`fun`.joyride

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ReleaseTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "CHANGELOG.md").exists() }
    private val build = File(root, "android/app/build.gradle.kts").readText()
    private fun value(name: String) = Regex("\\b$name = \"?([^\"\\s]+)").find(build)!!.groupValues[1]

    @Test fun everyVersionHasItsNotes() {
        assertTrue("Add \"## ${value("versionName")}\" to CHANGELOG.md", "\n## ${value("versionName")}\n" in File(root, "CHANGELOG.md").readText())
        val notes = File(root, "fastlane/metadata/android/en-US/changelogs/${value("versionCode")}.txt")
        assertTrue("Add $notes", notes.exists())
        assertTrue("$notes has more than the 500 characters that stores allow", notes.readText().length <= 500)
    }

    @Test fun theAppCarriesItsLicenses() = listOf("LICENSE", "NOTICE").forEach {
        assertEquals("Copy $it to the app's assets again", File(root, it).readText(), File(root, "android/app/src/main/assets/licenses/$it").readText())
    }

    @Test fun updatesStillInstall() = assertEquals("Another app ID is another app, so nobody would get updates", "dev.tzach.joyride", value("applicationId"))
}
