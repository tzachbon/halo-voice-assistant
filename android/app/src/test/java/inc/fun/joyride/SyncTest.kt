package inc.`fun`.joyride

import inc.`fun`.joyride.CloudCopy.Outcome
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class SyncTest {
    private fun copy(name: String = "", vararg notes: String, look: Map<String, String> = emptyMap()) = Synced(name, notes.toList(), look)

    /** Enough of Firestore for one document. [between] runs once, after a read and before the write. */
    private class Store(var saved: Synced? = null) {
        var time = 1
        /** The mark that a deletion leaves. The rules let nobody replace or remove it. */
        var marked = false
        var between: () -> Unit = {}
        /** Firebase gives a deleted user no new login. */
        var exists = true
        var renewed = 0
        val bodies = mutableListOf<String>()
        fun put(copy: Synced?) { saved = copy; time++ }
        fun post(path: String, body: JSONObject): Pair<Int, String> {
            bodies += body.toString()
            if (path == ":batchGet" && marked) return 200 to """[{"found":{"fields":{"deleted":{"booleanValue":true}},"updateTime":"t$time"}}]"""
            if (path == ":batchGet") return 200 to JSONArray().put(saved?.let { JSONObject().put("found", JSONObject().put("fields", it.fields()).put("updateTime", "t$time")) }
                ?: JSONObject().put("missing", "x")).toString()
            between().also { between = {} }
            val write = body.getJSONArray("writes").getJSONObject(0)
            if (write.has("delete")) return (200 to "{}").also { put(null) }
            if (write.getJSONObject("update").getJSONObject("fields").has("deleted")) return (200 to "{}").also { put(null); marked = true }
            val wanted = write.getJSONObject("currentDocument")
            if (if (saved == null && !marked) wanted.optBoolean("exists", true) else wanted.optString("updateTime") != "t$time")
                return 400 to """{"error":{"status":"FAILED_PRECONDITION"}}"""
            put(Synced.read(write.getJSONObject("update").getJSONObject("fields")))
            return 200 to "{}"
        }
        val cloud = CloudCopy("p", "sam", { renewed++; exists }, ::post)
    }

    @Test fun theFirstPhoneUploadsAndTheSecondGetsEverything() {
        val store = Store()
        val first = copy("Sam", "likes tea", "אוהב קפה", look = mapOf("pointer" to "COMET"))
        assertEquals(first, store.cloud.sync(null, first).copy)
        assertEquals(first, store.cloud.sync(null, Synced.EMPTY).copy)
        assertEquals(first, store.saved)
    }

    @Test fun anEmptyPhoneNeverDeletesAnything() {
        val both = Synced.merge(null, Synced.EMPTY, copy("Sam", "a", "b", look = mapOf("glow" to "CALM")))
        assertEquals(copy("Sam", "a", "b", look = mapOf("glow" to "CALM")), both)
    }

    @Test fun changesOnTwoPhonesAreBothKept() {
        val last = copy("Sam", "a", "b", look = mapOf("pointer" to "HALO", "glow" to "CALM"))
        val phone = copy("Sam", "a", "from here", look = mapOf("pointer" to "ARROW", "glow" to "CALM"))
        val cloud = copy("Samuel", "a", "b", "from there", look = mapOf("pointer" to "HALO", "glow" to "VIVID"))
        val both = Synced.merge(last, phone, cloud)
        assertEquals("Samuel", both.name)
        assertEquals("The phone forgot b", listOf("a", "from there", "from here"), both.notes)
        assertEquals(mapOf("pointer" to "ARROW", "glow" to "VIVID"), both.look)
    }

    @Test fun theSameNoteOnBothSidesIsKeptOnce() {
        assertEquals(listOf("Likes tea", "b"), Synced.merge(null, copy("", "likes tea", "b"), copy("", "Likes tea")).notes)
        assertEquals(listOf("a", "new"), Synced.merge(copy("", "a"), copy("", "a", "new"), copy("", "a", "new")).notes)
    }

    @Test fun aNameThatWasClearedStaysCleared() {
        assertEquals("", Synced.merge(copy("Sam"), copy(""), copy("Sam")).name)
        assertEquals("", Synced.merge(copy("Sam"), copy("Sam"), copy("")).name)
    }

    @Test fun tooMuchTogetherChangesNothing() {
        val store = Store(copy("", "x".repeat(2000)))
        val result = store.cloud.sync(null, copy("", "y".repeat(1500)))
        assertEquals(Outcome.TOO_LONG, result.outcome)
        assertNull(result.copy)
        assertEquals(copy("", "x".repeat(2000)), store.saved)
    }

    @Test fun aChangeInBetweenIsMergedAndNotOverwritten() {
        val store = Store(copy("", "a"))
        store.between = { store.put(copy("", "a", "other phone")) }
        val result = store.cloud.sync(copy("", "a"), copy("", "a", "this phone"))
        assertEquals(listOf("a", "other phone", "this phone"), result.copy!!.notes)
        assertEquals(result.copy, store.saved)
    }

    @Test fun aFirstUploadDoesNotReplaceOneThatWasFaster() {
        val store = Store()
        store.between = { store.put(copy("", "other phone")) }
        assertEquals(listOf("other phone", "this phone"), store.cloud.sync(null, copy("", "this phone")).copy!!.notes)
    }

    @Test fun aDeletedUserIsNotBroughtBack() {
        val store = Store(copy("Sam"))
        store.cloud.delete()
        store.cloud.delete()
        store.exists = false
        assertEquals(Outcome.GONE, store.cloud.sync(copy("Sam"), copy("Sam", "note")).outcome)
        assertNull(store.saved)
    }

    /** The database still accepts the login of a deleted user for a while, so this phone has to ask Firebase. */
    @Test fun aPhoneThatNeverSyncedDoesNotBringADeletedUserBack() {
        val store = Store()
        store.exists = false
        assertEquals(Outcome.GONE, store.cloud.sync(null, copy("Sam", "note")).outcome)
        assertNull(store.saved)
    }

    @Test fun aUserWhoIsDeletedWhileAPhoneSyncsStaysDeleted() {
        val store = Store(copy("", "a"))
        store.between = { store.put(null); store.exists = false }
        assertEquals(Outcome.GONE, store.cloud.sync(null, copy("", "b")).outcome)
        assertNull(store.saved)
    }

    /** This phone was told that the user exists, and then the user was deleted on another one before the first upload arrived. */
    @Test fun aLateFirstUploadDoesNotBringADeletedUserBack() {
        val store = Store()
        store.between = { store.between = {}; store.cloud.delete(); store.exists = false }
        assertEquals(Outcome.GONE, store.cloud.sync(null, copy("Sam", "note")).outcome)
        assertNull(store.saved)
    }

    /** The copy was deleted and the login was not. A sync never deletes it, because only the user can ask for that. They learn it, and nothing here is lost. */
    @Test fun aDeletionThatStoppedHalfwayIsNotSilent() {
        val store = Store(copy("Sam"))
        store.cloud.delete()
        val phone = Phone(copy("Sam", "note"), copy("Sam"))
        repeat(2) { assertEquals(Outcome.HALF, phone.sync { store.cloud }) }
        assertEquals("Still logged in, so it can be finished in Settings", "sam" to 0, phone.login to phone.asked)
        assertEquals(copy("Sam", "note"), phone.here)
        assertNull(store.saved)
        assertTrue(phone.half)
        // The user finished it on another phone.
        store.exists = false
        assertEquals(Outcome.GONE, phone.sync { store.cloud })
        assertEquals(null to 1, phone.login to phone.asked)
        assertEquals(copy("Sam", "note"), phone.here)
    }

    /** The mark says that the copy is gone, and nothing about who may delete the login. So a sync that finds it reads, asks Firebase whether the login is there, and stops. */
    @Test fun findingTheMarkOnlyReadsAndAsks() {
        for (login in listOf("there", "gone", "unknown")) {
            val store = Store(copy("Sam", "note"))
            store.cloud.delete()
            val calls = mutableListOf<String>()
            val phone = Phone(copy("Sam", "note"), copy("Sam", "note"))
            val cloud = CloudCopy("p", "sam", { calls += "ask"; if (login == "unknown") throw java.io.IOException() else login == "there" }) { path, body -> calls += path; store.post(path, body) }
            if (login == "unknown") assertThrows(java.io.IOException::class.java) { phone.sync { cloud } }
            else assertEquals(if (login == "there") Outcome.HALF else Outcome.GONE, phone.sync { cloud })
            assertEquals(login, listOf(":batchGet", "ask"), calls)
            assertEquals("Everything here stays", copy("Sam", "note"), phone.here)
            // Without an answer the login counts as there, and the warning is known already.
            assertEquals(login, if (login == "gone") null else "sam", phone.login)
            assertEquals(login, login != "gone", phone.half)
            assertTrue(login, loses(null, phone))
        }
    }

    /** This phone was in sync, so logging out looked harmless. Then the user is deleted elsewhere, and the sync before the log out can't reach anything. */
    @Test fun theOnlyCopyIsNotTakenForASyncedOne() {
        val store = Store()
        val phone = Phone(copy("Sam", "note"))
        assertEquals(Outcome.DONE, phone.sync { store.cloud })
        assertEquals(phone.read(), phone.last())
        store.cloud.delete()
        assertEquals(Outcome.HALF, phone.sync { store.cloud })
        assertThrows(java.io.IOException::class.java) { phone.sync { CloudCopy("p", "sam", { true }) { _, _ -> throw java.io.IOException() } } }
        assertTrue("Known also when the last sync failed", phone.half)
        assertNotEquals("It would be lost for good", phone.read(), phone.last())
    }

    /** Android ends Halo while Firebase is asked whether the login is still there. The phone was in sync before, so nothing else would tell. */
    @Test fun theMarkIsKnownBeforeFirebaseIsAsked() {
        val store = Store(copy("Sam", "note"))
        val phone = Phone(copy("Sam", "note"), copy("Sam", "note"))
        store.cloud.delete()
        var asked = false
        val dying = CloudCopy("p", "sam", {
            asked = true
            assertTrue(phone.half)
            assertNull(phone.last())
            throw java.util.concurrent.CancellationException("Android ended Halo")
        }, store::post)
        assertThrows(java.util.concurrent.CancellationException::class.java) { phone.sync { dying } }
        assertTrue(asked && phone.half && phone.login == "sam")
        assertTrue("A log out after the restart, offline", loses(null, phone))
    }

    /** The phone is full, for example. Then nothing is asked of Firebase, the login stays, and a log out still warns. */
    @Test fun aMarkThatCannotBeWrittenDownStopsTheSync() {
        val store = Store(copy("Sam", "note"))
        store.cloud.delete()
        val phone = Phone(copy("Sam", "note"), copy("Sam", "note"))
        phone.full = true
        val asked = store.renewed
        assertThrows(IllegalStateException::class.java) { phone.sync { store.cloud } }
        assertEquals(asked, store.renewed)
        assertEquals("sam" to 0, phone.login to phone.asked)
        assertEquals(copy("Sam", "note"), phone.here)
        // After a restart nothing of it is known, so only the sync before the log out can tell.
        assertFalse(phone.half)
        assertTrue(loses(null, phone))
    }

    @Test fun onlyAFreshSyncMakesALogOutHarmless() {
        val phone = Phone(copy("Sam", "note"), copy("Sam", "note"))
        assertFalse(loses(Outcome.DONE, phone))
        for (other in listOf(null, Outcome.HALF, Outcome.GONE, Outcome.BUSY, Outcome.TOO_LONG)) assertTrue("$other", loses(other, phone))
        phone.here = copy("Sam", "note", "newer")
        assertTrue("Changed since then", loses(Outcome.DONE, phone))
    }

    /** What happens around a deletion. A sync ends the login when it finds the mark, as [syncOnce] does. */
    private class Turns(var exists: Boolean = true) {
        val turn = kotlinx.coroutines.sync.Mutex()
        var login: String? = "sam"
        val steps = mutableListOf<String>()
        suspend fun sync() = turn.withLock { steps += if (login == null) "sync with nobody" else "sync"; login = null }
        suspend fun delete(prove: suspend () -> Unit = {}) = deleteUser(turn, { login }, { exists }, { steps += "prove"; prove() }, { steps += "erase $it"; login = null }) { steps += "leave" }
    }

    /** Halo goes to the background while the user logs in once more, and that starts a sync. It waits, also when it asks first. */
    @Test fun aSyncCannotComeBetweenTheLoginAndTheDeletion() = kotlinx.coroutines.runBlocking {
        val halo = Turns()
        var waiting: kotlinx.coroutines.Job? = null
        halo.delete {
            waiting = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { halo.sync() }
            repeat(5) { kotlinx.coroutines.yield() }
        }
        waiting!!.join()
        assertEquals(listOf("prove", "erase sam", "leave", "sync with nobody"), halo.steps)
    }

    /** The sync was there first and ended the login, so nobody is told that they are deleted, and the phone stays as it is. */
    @Test fun aDeletionWithoutALoginIsNoSuccess() {
        val halo = Turns()
        assertThrows(IllegalStateException::class.java) { kotlinx.coroutines.runBlocking {
            halo.turn.lock()
            val deletion = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { halo.delete() }
            halo.login = null
            halo.turn.unlock()
            deletion.await()
        } }
        assertEquals(emptyList<String>(), halo.steps)
        assertFalse("The next one gets its turn", halo.turn.isLocked)
    }

    /** Someone who is deleted already only has to leave. Another login with Google would make a new user. */
    @Test fun aDeletedUserOnlyLeaves() {
        val halo = Turns(exists = false)
        kotlinx.coroutines.runBlocking { halo.delete() }
        assertEquals(listOf("leave"), halo.steps)
    }

    /** What one phone does to a user, step by step. [between] runs right before the step with that name. */
    private class Deleting(val store: Store, var confirmed: Boolean) {
        val steps = mutableListOf<String>()
        var between: (String) -> Unit = {}
        // The login that the database sees is only as new as the last time it was renewed.
        private var token = confirmed
        private fun step(name: String) { between(name); steps += name }
        fun run() = kotlinx.coroutines.runBlocking {
            erase({ step("ask"); token = confirmed; token }, {
                step("mark")
                // As the rules do it: without a confirmed address, only where nothing is.
                if (!token && store.saved != null) throw CloudCopy.Refused(403)
                store.cloud.delete()
            }) { step("remove"); store.exists = false }
        }
    }

    @Test fun anUnconfirmedUserLeavesNothingWhenAnotherPhoneConfirms() {
        // The other phone confirms the address and uploads at each point in between.
        for ((moment, steps) in listOf("mark" to listOf("ask", "mark", "ask", "mark", "remove"), "remove" to listOf("ask", "mark", "remove"))) {
            val store = Store()
            val phone = Deleting(store, confirmed = false)
            phone.between = { if (it == moment) { phone.between = {}; phone.confirmed = true; store.cloud.sync(null, copy("Sam", "note")) } }
            phone.run()
            assertEquals(moment, steps, phone.steps)
            assertNull(moment, store.saved)
            assertTrue(moment, store.marked && !store.exists)
            assertEquals("Also later", Outcome.GONE, store.cloud.sync(null, copy("Sam", "note")).outcome)
            assertNull(store.saved)
        }
    }

    /** Confirmed at any point in between, and nothing was uploaded. They asked to be deleted, so they are. */
    @Test fun aUserWhoConfirmsWhileTheyAreDeletedIsDeleted() {
        for (moment in listOf("ask", "mark", "remove")) {
            val store = Store()
            val phone = Deleting(store, confirmed = false)
            phone.between = { if (it == moment) phone.confirmed = true }
            phone.run()
            assertTrue(moment, store.marked && !store.exists)
            assertEquals(moment, Outcome.GONE, store.cloud.sync(null, copy("Sam", "note")).outcome)
        }
    }

    /** Firebase can't delete a user only while they are unconfirmed, so only an explicit deletion may delete one. */
    @Test fun correctingAnAddressDeletesNothing() {
        val source = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.map { java.io.File(it, "app/src/main/java/inc/fun/joyride/HaloUser.kt") }.first { it.exists() }.readText()
        fun body(name: String) = source.substringAfter("suspend fun $name(").substringBefore("\n    }\n")
        for (word in listOf("erase", "mark", "remove", "delete", "cloud")) assertFalse(word, Regex("\\b$word\\(").containsMatchIn(body("discard")))
        assertTrue("erase(" in body("delete"))
        assertEquals("Nothing else deletes a user", 1, Regex("\\berase\\(").findAll(source).count())
        assertEquals("Nor the login alone, such as a sync that finds the mark", 1, Regex("current!!\\.delete\\(").findAll(source).count())
    }

    /** The mark is there and the login could not be deleted, such as offline. That is known, and trying again finishes it. */
    @Test fun aLoginThatStaysAfterTheMarkCanBeDeletedLater() {
        val store = Store(copy("Sam"))
        val phone = Deleting(store, confirmed = true)
        phone.between = { if (it == "remove") throw java.io.IOException() }
        assertThrows(java.io.IOException::class.java) { phone.run() }
        assertTrue(store.marked && store.exists && store.saved == null)
        phone.between = {}
        phone.run()
        assertFalse(store.exists)
    }

    /** Without the mark the login stays, so the user can try again. */
    @Test fun aDeletionWithoutTheMarkKeepsTheLogin() {
        for (confirmed in listOf(true, false)) {
            val steps = mutableListOf<String>()
            assertThrows(CloudCopy.Refused::class.java) { kotlinx.coroutines.runBlocking {
                erase({ confirmed }, { steps += "mark"; throw CloudCopy.Refused(403) }) { steps += "remove" } } }
            assertEquals(listOf("mark"), steps)
        }
    }

    @Test fun aNewLoginIsAskedForOnlyToStart() {
        val store = Store()
        store.cloud.sync(null, copy("Sam"))
        store.cloud.sync(copy("Sam"), copy("Sam", "a"))
        assertEquals(1, store.renewed)
    }

    @Test fun nothingIsSentWhenNothingChanged() {
        val store = Store(copy("Sam", "a"))
        store.cloud.sync(copy("Sam", "a"), copy("Sam", "a"))
        assertEquals(1, store.bodies.size)
    }

    @Test fun onlyTheListedFieldsAreUploaded() {
        val fields = copy("Sam", "a", look = mapOf("glow" to "CALM")).fields()
        assertEquals(setOf("version", "name", "notes", "look"), fields.keys().asSequence().toSet())
        val odd = JSONObject(fields.toString()).put("token", JSONObject().put("stringValue", "secret"))
        odd.getJSONObject("look").getJSONObject("mapValue").getJSONObject("fields").put("voice", JSONObject().put("stringValue", "SELF"))
        assertEquals(copy("Sam", "a", look = mapOf("glow" to "CALM")), Synced.read(odd))
    }

    /** The same calls against Google's own emulator and Halo's real rules. Runs only inside `npm --prefix functions run sync`. */
    @Test fun theRealDatabaseAcceptsIt() {
        val host = System.getenv("FIRESTORE_EMULATOR_HOST")
        assumeTrue(host != null)
        fun part(json: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
        val uid = "sam${System.nanoTime()}"
        // The emulator takes unsigned logins.
        fun token(uid: String, login: String) = part("""{"alg":"none"}""") + "." + part("""{"sub":"$uid","user_id":"$uid","aud":"demo-halo","iss":"https://securetoken.google.com/demo-halo",""" +
            """"iat":0,"exp":9999999999,"auth_time":0,$login}""") + "."
        val google = """"firebase":{"sign_in_provider":"google.com","identities":{}}"""
        fun password(verified: Boolean) = """"email_verified":$verified,"firebase":{"sign_in_provider":"password","identities":{}}"""
        fun phone(uid: String, login: String, before: (String) -> Unit = {}) = CloudCopy("demo-halo", uid, { true }) { path, body ->
            before(path)
            val request = URL("http://$host/v1/projects/demo-halo/databases/(default)/documents$path").openConnection() as HttpURLConnection
            request.requestMethod = "POST"
            request.doOutput = true
            request.setRequestProperty("Content-Type", "application/json")
            request.setRequestProperty("Authorization", "Bearer ${token(uid, login)}")
            request.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = request.responseCode
            status to (if (status == 200) request.inputStream else request.errorStream).use { String(it.readBytes()) }
        }
        val cloud = phone(uid, google)
        val first = copy("Sam", "likes tea", "אוהב קפה", look = mapOf("pointer" to "COMET"))
        assertEquals(first, cloud.sync(null, first).copy)
        assertEquals(first, cloud.sync(null, Synced.EMPTY).copy)
        val next = cloud.sync(first, first.copy(notes = listOf("likes tea")))
        assertEquals(listOf("likes tea"), next.copy!!.notes)
        assertEquals(next.copy, cloud.sync(null, Synced.EMPTY).copy)
        cloud.delete()
        cloud.delete()
        assertEquals("Its login is still there", Outcome.HALF, cloud.sync(first, first).outcome)
        assertEquals("Also a phone that just logged in with a login that still counts", Outcome.HALF, cloud.sync(null, first).outcome)
        // The user is deleted after this phone saw that nothing is there, and before its first upload.
        var late = true
        assertEquals(Outcome.HALF, phone("$uid-late", google) { if (it == ":commit" && late) { late = false; phone("$uid-late", google).delete() } }.sync(null, first).outcome)
        assertFalse(late)
        // Without a confirmed address: nothing but the mark, and only where nothing is.
        val unconfirmed = phone("$uid-new", password(false))
        val confirmed = phone("$uid-new", password(true))
        assertEquals(403, assertThrows(CloudCopy.Refused::class.java) { unconfirmed.sync(null, first) }.status)
        assertEquals(first, confirmed.sync(null, first).copy)
        assertEquals(403, assertThrows(CloudCopy.Refused::class.java) { unconfirmed.delete() }.status)
        assertEquals(first, confirmed.sync(null, Synced.EMPTY).copy)
        phone("$uid-typo", password(false)).run { delete(); delete() }
        assertEquals(Outcome.HALF, phone("$uid-typo", password(true)).sync(null, first).outcome)
    }

    /** A phone that is logged in. Firebase ends that login by itself, just before it says that it can't be renewed. */
    private class Phone(var here: Synced, var last: Synced? = null) : Here {
        var login: String? = "sam"
        var asked = 0
        override fun read() = here
        override fun last() = last
        override fun apply(before: Synced, copy: Synced): Boolean {
            val next = Synced.merge(before, here, copy)
            if (next.tooLong) return false
            here = next
            last = copy
            return true
        }
        override fun loginEnded() { asked++; half = false }
        override fun copyGone() { check(!full); half = true; last = null }
        var full = false
        var half = false
        fun sync(cloud: () -> CloudCopy?) = kotlinx.coroutines.runBlocking { syncOnce(this@Phone, { login }, { login = null }) { cloud() } }
    }

    @Test fun aLoginThatEndsByItselfIsNotSilent() {
        // The password was changed on another phone, so the next request can't get a token.
        val changed = Phone(copy("Sam", "note"), copy("Sam"))
        assertEquals(Outcome.GONE, changed.sync { CloudCopy("p", "sam", { true }) { _, _ -> changed.login = null; throw IllegalStateException("token expired") } })
        assertEquals("A Halo that needs a user asks again", 1, changed.asked)
        assertEquals("Nothing is lost here", copy("Sam", "note"), changed.here)
        // The user was deleted, and this phone never synced.
        val deleted = Phone(copy("Sam", "note"))
        assertEquals(Outcome.GONE, deleted.sync { CloudCopy("p", "sam", { deleted.login = null; false }, Store()::post) })
        assertEquals(1, deleted.asked)
        // The same while it looks whether the address was confirmed meanwhile.
        val unconfirmed = Phone(copy("Sam"))
        assertEquals(Outcome.GONE, unconfirmed.sync { unconfirmed.login = null; throw IllegalStateException("user not found") })
    }

    @Test fun aSyncThatOnlyFailsKeepsTheLogin() {
        val phone = Phone(copy("Sam"))
        assertThrows(java.io.IOException::class.java) { phone.sync { CloudCopy("p", "sam", { true }) { _, _ -> throw java.io.IOException() } } }
        assertEquals("sam" to 0, phone.login to phone.asked)
        assertNull("Nothing may be synced yet", phone.sync { null })
        assertEquals("sam" to 0, phone.login to phone.asked)
        val store = Store(copy("", "from there"))
        assertEquals(Outcome.DONE, phone.sync { store.cloud })
        assertEquals(copy("Sam", "from there"), phone.here)
    }

    @Test fun homeSaysWhatIsWrongForAsLongAsItIs() {
        fun home(message: String = "", live: Boolean = false, ended: Boolean = false, outcome: Outcome? = null, half: Boolean = false, deleting: Boolean = false, unsure: Boolean = false, unclaimed: Boolean = false) = notice(message, live, ended, outcome, half, deleting, unsure, unclaimed)
        assertNull("The session comes first", home("Listening", live = true, ended = true, outcome = Outcome.TOO_LONG))
        assertEquals("Also when the sync ended during a session", R.string.user_too_long_help, home(outcome = Outcome.TOO_LONG))
        assertEquals("Also after a restart", R.string.user_ended, home(ended = true))
        assertEquals("An update that asks for the address", R.string.user_unclaimed_help, home(unclaimed = true))
        assertEquals("The deletion comes first", R.string.user_pending_help, home(unclaimed = true, deleting = true))
        assertEquals(R.string.user_half_help, home(half = true))
        assertEquals("What an older sync found is over", R.string.user_half_help, home(half = true, outcome = Outcome.TOO_LONG))
        assertEquals("The answer to the mark never came", R.string.user_pending_help, home(deleting = true, outcome = Outcome.TOO_LONG))
        assertEquals("Now it is known", R.string.user_half_help, home(deleting = true, half = true))
        assertEquals("The login ended, so more is unknown", R.string.user_unsure_help, home(unsure = true, ended = true))
        assertNull("An error of the session comes first", home("Halo Controls didn\u2019t connect.", ended = true))
        for (fine in listOf(Outcome.DONE, Outcome.BUSY, Outcome.GONE, null)) assertNull("$fine", home(outcome = fine))
    }

    @Test fun theRealReasonOfAFailureIsKept() {
        val offline = java.io.IOException("offline")
        assertSame(offline, assertThrows(java.io.IOException::class.java) { unwrapped { throw java.util.concurrent.ExecutionException(offline) } })
        assertEquals("fine", unwrapped { "fine" })
    }
}
