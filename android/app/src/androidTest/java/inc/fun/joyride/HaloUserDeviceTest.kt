package inc.`fun`.joyride

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import java.io.File

/** What stays on the phone when people come and go. It works on stores of its own. Only the key of the ChatGPT sign-in is shared with the installed Halo. */
class HaloUserDeviceTest {
    private val real = InstrumentationRegistry.getInstrumentation().targetContext
    private val used = mutableSetOf<String>()
    private val folder = File(real.cacheDir, "halo-user-test")
    private val context = object : ContextWrapper(real) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = real.getSharedPreferences("test_$name", mode).also { used += "test_$name" }
        override fun getNoBackupFilesDir() = folder
        override fun getExternalFilesDir(type: String?) = folder
    }
    private fun prefs(name: String) = context.getSharedPreferences(name, 0)
    private val phone get() = PhoneCopy(context)

    // Clearing also deletes the key of a real sign-in.
    @Before fun nobodyIsSignedIn() = assumeFalse(real.getSharedPreferences("account", 0).contains("session"))

    @Before @After fun empty() {
        folder.deleteRecursively()
        for (name in listOf("halo_user", "account", "memory", "look", "voice", "setup", ServerSettings.ANSWERS, ServerSettings.SPEECH)) prefs(name).edit().clear().commit()
        used.forEach(real::deleteSharedPreferences)
    }

    private fun live() {
        Memory(context).run { name = "Dana"; notes = listOf("likes tea") }
        prefs("look").edit().putString("pointer", "COMET").putString("voice", "SELF").commit()
        prefs(ServerSettings.ANSWERS).edit().putString("address", "https://example.invalid/v1").commit()
        prefs("account").edit().putString("session", "test-only").commit()
        prefs("setup").edit().putBoolean("finished", true).putBoolean("asked_user", true).commit()
        assertTrue(Skills(context).save("Order my usual", "", "Open the app"))
    }

    @Test fun nothingIsLeftForTheNextPerson() {
        live()
        val logs = listOf("halo-log.txt", "halo-log-old.txt").map { File(folder, it).apply { writeText("12-24 18:33:33.598 server request failed\n") } }
        phone.take("first")
        phone.wipe()
        assertTrue("The log is about them too", logs.none(File::exists))
        for (name in listOf("account", "memory", "look", "voice", ServerSettings.ANSWERS, ServerSettings.SPEECH)) assertEquals(name, emptyMap<String, Any>(), prefs(name).all)
        assertEquals("Only that someone left", mapOf("left" to true), prefs("halo_user").all)
        assertTrue(Skills(context).all().isEmpty())
        assertTrue(phone.bare && phone.owner == null && !phone.leaving)
        phone.own("second")
        assertFalse("A login from now on counts", phone.left)
        assertFalse("Setup starts again", prefs("setup").getBoolean("finished", false))
        assertTrue("With the login", prefs("setup").getBoolean("needs_user", false))
    }

    /** Otherwise the watch of someone who left could still reach the next person's Halo. Android keeps that switch, not Halo. */
    @Test fun theWatchOfSomeoneWhoLeftReachesNobody() {
        live()
        WristService.turn(context, true)
        try {
            assertTrue(WristService.on(context))
            phone.wipe()
            assertFalse(WristService.on(context))
        } finally { WristService.turn(context, false) }
    }

    /** Android can end Halo at any point, so the mark is there before anything is gone and stays until all of it is. */
    @Test fun clearingThatStoppedHalfwayIsFinished() {
        live()
        phone.take("first")
        phone.startLeaving()
        prefs("memory").edit().clear().commit()
        assertTrue(HaloUser(context).unfinished)
        phone.wipe()
        assertFalse(HaloUser(context).unfinished)
        assertTrue(phone.bare)
    }

    @Test fun aDeletionWithoutALoginIsFinishedToo() {
        live()
        phone.startDeleting()
        assertTrue(HaloUser(context).unfinished)
    }

    @Test fun theFirstLoginOwnsWhatIsHereAndTheNextOneIsAsked() {
        live()
        phone.own("first")
        assertEquals("first", phone.owner)
        assertFalse(phone.foreign("first"))
        phone.startDeleting()
        phone.own("second")
        assertEquals("Not before they answered", "first", phone.owner)
        assertTrue(phone.foreign("second"))
        phone.take("second")
        assertFalse(phone.foreign("second"))
        assertFalse("That was the first person's wish", phone.deleting)
        assertEquals("They kept it", listOf("likes tea"), Memory(context).notes)
    }

    /** Logging out asks first when nothing would come back. That has to hold after a restart too. */
    @Test fun aDeletedCloudCopyIsRememberedAfterARestart() {
        live()
        phone.take("first")
        assertTrue(phone.apply(phone.read(), phone.read()))
        assertEquals("In sync", phone.read(), phone.last())
        phone.copyGone()
        PhoneCopy(context).run {
            assertTrue(half)
            assertNotEquals("Nothing here is in the cloud any more", read(), last())
            assertEquals(listOf("likes tea"), Memory(context).notes)
            take("second")
            assertFalse("That was the first person's", half)
            copyGone()
            assertTrue(PhoneCopy(context).half)
            seen()
            assertFalse("They know now", PhoneCopy(context).half)
            assertNotEquals("Still not in the cloud", read(), last())
        }
    }

    /** Android tells that it could not write, and Halo must not go on as if it had. */
    @Test fun aFailedWriteIsNotIgnored() {
        val full = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = context.getSharedPreferences(name, mode).let { real ->
                object : SharedPreferences by real {
                    override fun edit() = editor(real.edit())
                    private fun editor(it: SharedPreferences.Editor): SharedPreferences.Editor = object : SharedPreferences.Editor by it {
                        override fun putBoolean(key: String, value: Boolean) = editor(it.putBoolean(key, value))
                        override fun remove(key: String) = editor(it.remove(key))
                        override fun commit() = false
                    }
                }
            }
        }
        assertThrows(IllegalStateException::class.java) { PhoneCopy(full).startDeleting() }
        assertThrows(IllegalStateException::class.java) { PhoneCopy(full).copyGone() }
        assertFalse(phone.deleting || phone.half)
    }

    /** The deletion only began. Nobody may be told that the copy is gone. */
    @Test fun aDeletionThatOnlyBeganIsNotHalf() {
        live()
        phone.take("first")
        phone.startDeleting()
        assertTrue(phone.deleting && !phone.half)
        // They correct the address instead, so nothing here may be cleared at the next start.
        phone.release("first")
        assertFalse(phone.deleting || HaloUser(context).unfinished)
        assertEquals(listOf("likes tea"), Memory(context).notes)
    }

    @Test fun aCorrectedAddressIsNotAnotherPerson() {
        live()
        phone.own("typo")
        phone.release("typo")
        assertFalse(phone.foreign("right"))
        phone.own("right")
        assertEquals("right", phone.owner)
        assertEquals(listOf("likes tea"), Memory(context).notes)
    }

    @Test fun theEndOfALoginIsRememberedUntilTheUserKnows() {
        live()
        prefs("setup").edit().putBoolean("needs_user", true).commit()
        phone.own("first")
        phone.loginEnded()
        assertTrue("Also after a restart", PhoneCopy(context).ended)
        assertFalse("This Halo needs a user, so it asks again", prefs("setup").getBoolean("asked_user", false))
        assertEquals(listOf("likes tea"), Memory(context).notes)
        phone.seen()
        assertFalse(phone.ended)
    }

    @Test fun nobodyIsAskedAboutAnEmptyPhone() {
        phone.own("first")
        assertFalse(phone.foreign("second"))
        phone.own("second")
        assertEquals("second", phone.owner)
    }

    @Test fun aNoteThatIsAddedDuringASyncIsKeptOnce() {
        val before = phone.read()
        Memory(context).notes = listOf("likes tea", "from here")
        assertTrue(phone.apply(before, Synced("Dana", listOf("Likes tea", "from there"), mapOf("pointer" to "COMET"))))
        assertEquals(listOf("Likes tea", "from there", "from here"), Memory(context).notes)
        assertEquals("Dana", Memory(context).name)
        assertNotEquals("The new note still has to be uploaded", phone.last(), phone.read())
    }

    @Test fun tooMuchTogetherChangesNothing() {
        val before = phone.read()
        Memory(context).notes = listOf("x".repeat(2000))
        assertFalse(phone.apply(before, Synced("", listOf("y".repeat(1500)), emptyMap())))
        assertEquals(listOf("x".repeat(2000)), Memory(context).notes)
        assertNull(phone.last())
    }

    @Test fun aPhoneWithOnlyAWorkflowIsNotBare() {
        assertTrue(phone.bare)
        Skills(context).save("Order my usual", "", "Open the app")
        assertFalse(phone.bare)
    }
}
