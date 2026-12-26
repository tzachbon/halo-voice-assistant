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
import kotlinx.coroutines.runBlocking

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

    /** The login can have ended for another reason, such as a new password. Only a clearing that began is finished by itself. */
    @Test fun aDeletionThatOnlyBeganClearsNothing() {
        live()
        phone.take("first")
        phone.startDeleting()
        for (copyIsGone in listOf(false, true)) {
            if (copyIsGone) phone.copyGone()
            HaloUser(context).run {
                assertFalse(loggedIn || unfinished)
                assertEquals("Only a build with the login says so", available, unsure)
            }
            assertEquals(listOf("likes tea"), Memory(context).notes)
        }
        phone.seen()
        assertFalse("They don't want to log in now", HaloUser(context).unsure)
        phone.own("first")
        assertTrue("The same person logs in again and can finish it", phone.deleting && !phone.foreign("first"))
        phone.arrive()
        assertEquals("When that login ends too, they are told again", available(), HaloUser(context).unsure)
        phone.seen()
        phone.startDeleting()
        assertEquals("Another try is told again", available(), HaloUser(context).unsure)
        phone.startLeaving()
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

    /** Android's own store, as far as Halo uses it: a write that fails is lost at the next start, and until then Halo sees it. */
    private class Store(private val disk: MutableMap<String, Any?>) : SharedPreferences {
        /** How many writes still fit. */
        var room = Int.MAX_VALUE
        private val now = disk.toMutableMap()
        override fun getAll() = now.toMap()
        override fun getString(key: String, or: String?) = now[key] as String? ?: or
        override fun getBoolean(key: String, or: Boolean) = now[key] as Boolean? ?: or
        override fun contains(key: String) = key in now
        override fun getStringSet(key: String, or: Set<String>?) = or
        override fun getInt(key: String, or: Int) = or
        override fun getLong(key: String, or: Long) = or
        override fun getFloat(key: String, or: Float) = or
        override fun registerOnSharedPreferenceChangeListener(it: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(it: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit() = object : SharedPreferences.Editor {
            private val changes = mutableListOf<() -> Unit>()
            private fun later(change: () -> Unit) = apply { changes += change }
            override fun putString(key: String, value: String?) = later { now[key] = value }
            override fun putBoolean(key: String, value: Boolean) = later { now[key] = value }
            override fun putStringSet(key: String, value: Set<String>?) = later { now[key] = value }
            override fun putInt(key: String, value: Int) = later { now[key] = value }
            override fun putLong(key: String, value: Long) = later { now[key] = value }
            override fun putFloat(key: String, value: Float) = later { now[key] = value }
            override fun remove(key: String) = later { now.remove(key) }
            override fun clear() = later { now.clear() }
            override fun commit(): Boolean {
                changes.forEach { it() }
                if (room == 0) return false
                room--
                disk.clear()
                disk.putAll(now)
                return true
            }
            override fun apply() { commit() }
        }
    }
    private fun available() = HaloUser(context).available
    private fun on(store: Store) = PhoneCopy(object : ContextWrapper(context) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = if (name == "halo_user") store else context.getSharedPreferences(name, mode)
    })

    /** Android tells that it could not write, and Halo must not go on as if it had. */
    @Test fun aFailedWriteIsNotIgnored() {
        for (write in listOf(PhoneCopy::startDeleting, PhoneCopy::copyGone, PhoneCopy::startLeaving)) {
            val disk = mutableMapOf<String, Any?>("uid" to "first")
            val store = Store(disk).apply { room = 0 }
            assertThrows(IllegalStateException::class.java) { write(on(store)) }
            assertEquals("Nothing of it after a restart", mapOf("uid" to "first"), disk)
            assertFalse("Halo said that it didn't work, so nothing may be cleared later", on(store).leaving)
            store.room = Int.MAX_VALUE
            write(on(store))
            assertNotEquals("Another try writes it", mapOf("uid" to "first"), disk)
        }
    }

    /** They correct the address while the phone is full, with and without a deletion that failed before. A stranger can open the link meanwhile. */
    @Test fun anAddressThatCouldNotBeCorrectedKeepsEverything() {
        live()
        fun PhoneCopy.uploads() = confirmed("typo", google = false, verified = true) && syncs("typo")
        for (start in listOf(mapOf("uid" to "typo"), mapOf("uid" to "typo", "deleting" to true))) {
            val disk = start.toMutableMap<String, Any?>()
            val store = Store(disk).apply { room = 0 }
            // "Use another address" stops here, before it logs out.
            assertThrows(IllegalStateException::class.java) { on(store).giveUp("typo") }
            // A sync comes before the next try, also after a restart that brings the login back.
            for ((where, now) in listOf("in memory" to on(store), "after a restart" to on(Store(disk)))) {
                now.own("typo")
                assertNull("Nothing to sync with, $where", runBlocking { syncOnce(now, { "typo" }, { fail("Signed out") }) { if (now.uploads()) throw AssertionError("Uploads $where") else null } })
                assertEquals("What was known stays known $where", start, mapOf("uid" to now.owner) + if (now.deleting) mapOf("deleting" to true) else emptyMap())
            }
        }
        val disk = mutableMapOf<String, Any?>("uid" to "typo", "deleting" to true)
        val store = Store(disk).apply { room = 0 }
        assertThrows(IllegalStateException::class.java) { on(store).giveUp("typo") }
        assertThrows("The second try fails too", IllegalStateException::class.java) { on(store).giveUp("typo") }
        store.room = Int.MAX_VALUE
        on(store).giveUp("typo")
        // Android can end Halo right here, before it logs out.
        assertTrue("The next start knows that this login is given up", on(Store(disk)).run { gaveUp("typo") && !gaveUp("right") })
        assertTrue("The deletion isn't forgotten", on(Store(disk)).run { deleting && !leaving && owner == "typo" })
        on(Store(disk.toMutableMap())).run {
            arrive()
            assertFalse("They log in with it again after all", gaveUp("typo"))
        }
        assertEquals(listOf("likes tea"), Memory(context).notes)
    }

    /** Whoever logs in next is asked, whether or not something is known about an older sync. It can be gone after a login or a deletion. */
    @Test fun anotherAddressAsksWhoseDataThisIs() {
        live()
        // The first is an update from a Halo that never asked for the address, and had synced.
        for (start in listOf(mapOf("uid" to "first", "last" to "{}"), mapOf("uid" to "first"), mapOf("uid" to "first", "agreed" to "first"), mapOf("uid" to "first", "deleting" to true))) {
            val store = Store(start.toMutableMap<String, Any?>())
            on(store).giveUp("first")
            on(store).run {
                assertFalse("They have to say again that it is theirs", confirmed("first", google = false, verified = true))
                arrive()
                own("second")
                agree("second")
                assertTrue("$start", foreign("second") && !syncs("second") && owner == "first")
                take("second")
                assertTrue("It's mine, keep it", syncs("second") && !deleting && confirmed("second", google = false, verified = true))
            }
        }
        Memory(context).run { name = ""; notes = emptyList() }
        empty()
        val store = Store(mutableMapOf("uid" to "typo"))
        on(store).giveUp("typo")
        on(store).run { arrive(); own("right"); assertTrue("Nothing is here, so nobody is asked", syncs("right") && owner == "right") }
    }

    /** That Firebase knows the address isn't enough, because a stranger can have opened the link. Only what the user says here counts, and losing it uploads nothing. */
    @Test fun onlyTheUserConfirmsTheirAddress() {
        val disk = mutableMapOf<String, Any?>("uid" to "first")
        val store = Store(disk)
        assertFalse(on(store).confirmed("first", google = false, verified = true))
        assertTrue("Google's can't be mistyped", on(store).confirmed("first", google = true, verified = true))
        store.room = 0
        on(store).agree("first")
        assertTrue(on(store).confirmed("first", google = false, verified = true))
        assertFalse("Not without the mail", on(store).confirmed("first", google = false, verified = false))
        assertFalse("Nobody else", on(store).confirmed("second", google = false, verified = true))
        assertFalse("It could not be written down, so Halo asks again", on(Store(disk)).confirmed("first", google = false, verified = true))
        store.room = Int.MAX_VALUE
        on(store).agree("first")
        assertTrue("Also after a restart", on(Store(disk)).confirmed("first", google = false, verified = true))
    }

    /** Everything is cleared, and only that can't be written down. It is still finished later, and nothing is synced before. */
    @Test fun clearingThatCannotBeWrittenDownIsFinishedLater() {
        live()
        val disk = mutableMapOf<String, Any?>("uid" to "first", "last" to "{}")
        val store = Store(disk).apply { room = 1 }
        repeat(2) {
            assertThrows(IllegalStateException::class.java) { on(store).wipe() }
            for (now in listOf(on(store), on(Store(disk)))) assertTrue("Still to do", now.leaving && !now.left && !now.syncs("first"))
        }
        assertTrue(phone.bare)
        on(Store(disk.toMutableMap())).run {
            arrive()
            own("second")
            assertTrue("Someone else logs in, and it is still to do", leaving && !syncs("second"))
        }
        store.room = Int.MAX_VALUE
        on(store).wipe()
        assertEquals(mapOf("left" to true), disk)
    }

    /** The deletion only began. Nobody may be told that the copy is gone. */
    @Test fun aDeletionThatOnlyBeganIsNotHalf() {
        live()
        phone.take("first")
        phone.startDeleting()
        assertTrue(phone.deleting && !phone.half)
        // They take another address instead, so nothing here may be cleared at the next start.
        phone.giveUp("first")
        assertFalse(HaloUser(context).unfinished)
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
