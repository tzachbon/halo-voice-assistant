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

    /** Both have the same app ID, so on a phone the watch app would take Halo's place. Android refuses that only for a lower number. */
    @Test fun theWatchAppCanNeverReplaceHaloOnAPhone() {
        val watch = File(root, "android/wear/build.gradle.kts").readText()
        fun watch(name: String) = Regex("\\b$name = \"?([^\"\\s]+)").find(watch)!!.groupValues[1]
        assertTrue(watch("versionCode").toInt() < 1000 && watch("versionCode").toInt() < value("versionCode").toInt())
        assertEquals("Google Play services would not connect them", value("applicationId"), watch("applicationId"))
        assertEquals(value("versionName"), watch("versionName"))
    }

    /** Older rules refuse to delete a Halo user, so a release with the login needs the new ones first. A checksum that failed is no yes. */
    @Test fun aReleaseWithTheLoginNeedsItsRules() {
        val folder = kotlin.io.path.createTempDirectory("halo-release").toFile()
        try {
            fun tool(path: String, text: String) = File(folder, path).apply { parentFile.mkdirs(); writeText("#!/bin/sh\n$text\n"); setExecutable(true) }
            for (name in listOf("zipalign", "apksigner")) tool("sdk/build-tools/37.0.0/$name", "exit 0")
            tool("android/gradlew", "echo building; exit 9")
            tool("android/scripts/release.sh", File(root, "android/scripts/release.sh").readText().removePrefix("#!/bin/sh\n"))
            File(folder, "firestore.rules").writeText("rules")
            for (name in listOf("release.p12", "password")) File(folder, "key/$name").apply { parentFile.mkdirs(); writeText("made-up") }
            fun run(shasum: String, vararg set: Pair<String, String>): String {
                tool("bin/shasum", shasum)
                val process = ProcessBuilder("sh", File(folder, "android/scripts/release.sh").path).redirectErrorStream(true)
                process.environment().run {
                    keys.removeAll { it.startsWith("HALO_") }
                    putAll(mapOf("ANDROID_HOME" to "$folder/sdk", "SKYDROID_KEY_DIR" to "$folder/key", "PATH" to "$folder/bin:" + getValue("PATH")) + set)
                }
                return process.start().run { inputStream.bufferedReader().readText().also { waitFor() } }
            }
            val login = listOf("PROJECT", "APP", "KEY").map { "HALO_FIREBASE_$it" to "made-up" } + ("HALO_GOOGLE_CLIENT" to "made-up")
            val works = "echo ${"ab".repeat(32)}  firestore.rules"
            fun published(shasum: String, sum: String?) = "building" in run(shasum, *(login + listOfNotNull(sum?.let { "HALO_RULES_PUBLISHED" to it })).toTypedArray())
            assertTrue(published(works, "abababababab"))
            for (sum in listOf(null, "", "ababab", "cdcdcdcdcdcd")) assertFalse("$sum", published(works, sum))
            for (broken in listOf("exit 1", "exit 0", "echo ab")) for (sum in listOf(null, "", "ab")) assertFalse("$broken $sum", published(broken, sum))
            assertTrue("Without the login nobody needs them", "building" in run("exit 1", "HALO_WITHOUT_LOGIN" to "1"))
        } finally { folder.deleteRecursively() }
    }

    @Test fun updatesStillInstall() = assertEquals("Another app ID is another app, so nobody would get updates", "dev.tzach.joyride", value("applicationId"))
}
