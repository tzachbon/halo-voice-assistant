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

    @Test fun theStoreTextFits() = assertTrue("Stores allow 4000 characters", File(root, "fastlane/metadata/android/en-US/full_description.txt").readText().length <= 4000)

    @Test fun theAppCarriesItsLicenses() = listOf("LICENSE", "NOTICE").forEach {
        assertEquals("Copy $it to the app's assets again", File(root, it).readText(), File(root, "android/app/src/main/assets/licenses/$it").readText())
    }

    /** Both have the same app ID, so on a phone the watch app would take Halo's place. Android refuses that only for a lower number. */
    @Test fun theWatchAppCanNeverReplaceHaloOnAPhone() {
        val watch = File(root, "android/wear/build.gradle.kts").readText()
        fun watch(name: String) = Regex("\\b$name = \"?([^\"\\s]+)").find(watch)!!.groupValues[1]
        assertTrue(watch("versionCode").toInt() < 1000 && watch("versionCode").toInt() < value("versionCode").toInt())
        assertEquals("Google Play services would not connect them", value("applicationId"), watch("applicationId"))
        assertEquals(value("versionName"), watch("versionName"))
    }

    @Test fun updatesStillInstall() = assertEquals("Another app ID is another app, so nobody would get updates", "dev.tzach.joyride", value("applicationId"))
}
