package inc.`fun`.joyride

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.skydive.Look
import inc.`fun`.joyride.skydive.Said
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

    /** A session as it keeps itself. */
    private fun session(said: Said) = Talks.of(context).keep(said) { Look(context).keepTalks }.also {
        said.add(Said.Who.YOU, "What should we give Robert?")
    }

    @Test fun noTalkIsLeftForTheNextPerson() {
        assertTrue(phone.bare)
        session(Said({ 1_000L })).end()
        assertEquals(1, Talks.of(context).list().get().size)
        assertFalse("They are about someone", phone.bare)
        // What Halo still works on is about them too.
        TaskRun.tasks(context).add(1_000L, "Find a present for Robert")
        Look(context).keepTalks = false
        phone.wipe()
        assertTrue(Talks.of(context).list().get().isEmpty())
        assertTrue(TaskRun.tasks(context).all().isEmpty())
        assertTrue("The choice was theirs too", Look(context).keepTalks)
        assertTrue(phone.bare)
    }

    /** Logging out ends the session a moment before, and its last lines are written on another thread. */
    @Test fun aSessionThatIsEndingWritesNothingAfterTheClearing() {
        for (ended in listOf(true, false)) {
            val said = Said({ 1_000L })
            val keeping = session(said)
            said.add(Said.Who.HALO, "A book.")
            if (ended) keeping.end()
            phone.wipe()
            said.add(Said.Who.YOU, "Robert hates books")
            keeping.named().get()
            keeping.end()
            assertTrue("$ended", Talks.of(context).list().get().isEmpty())
            assertTrue("$ended", Talks.of(context).none)
        }
    }

    /** The mark stays, so the next start tries again. */
    @Test fun talksThatCannotBeDeletedKeepThePhoneUncleared() {
        session(Said({ 1_000L })).end()
        assertEquals(1, Talks.of(context).list().get().size)
        val talks = File(folder, "talks")
        assertTrue(talks.setWritable(false))
        try {
            assertThrows(IllegalStateException::class.java) { phone.wipe() }
            assertTrue(phone.leaving && HaloUser(context).unfinished)
        } finally { talks.setWritable(true) }
        phone.wipe()
        assertTrue(phone.bare && !phone.leaving)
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
