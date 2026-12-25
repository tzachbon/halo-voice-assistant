package inc.`fun`.joyride

import inc.`fun`.joyride.CloudCopy.Outcome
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

    /** The copy was deleted and the login was not. Otherwise nobody could ever use that address again. */
    @Test fun aDeletionThatStoppedHalfwayIsFinished() {
        val store = Store(copy("Sam"))
        var finished = 0
        store.cloud.finish = { finished++ }
        store.cloud.sync(null, copy("Sam"))
        assertEquals(0, finished)
        store.cloud.delete()
        assertEquals(Outcome.GONE, store.cloud.sync(null, copy("Sam", "note")).outcome)
        assertEquals(1, finished)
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
        val token = part("""{"alg":"none"}""") + "." + part("""{"sub":"$uid","user_id":"$uid","aud":"demo-halo","iss":"https://securetoken.google.com/demo-halo",""" +
            """"iat":0,"exp":9999999999,"auth_time":0,"firebase":{"sign_in_provider":"google.com","identities":{}}}""") + "."
        val cloud = CloudCopy("demo-halo", uid, { true }) { path, body ->
            val request = URL("http://$host/v1/projects/demo-halo/databases/(default)/documents$path").openConnection() as HttpURLConnection
            request.requestMethod = "POST"
            request.doOutput = true
            request.setRequestProperty("Content-Type", "application/json")
            request.setRequestProperty("Authorization", "Bearer $token")
            request.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = request.responseCode
            status to (if (status == 200) request.inputStream else request.errorStream).use { String(it.readBytes()) }
        }
        val first = copy("Sam", "likes tea", "אוהב קפה", look = mapOf("pointer" to "COMET"))
        assertEquals(first, cloud.sync(null, first).copy)
        assertEquals(first, cloud.sync(null, Synced.EMPTY).copy)
        val next = cloud.sync(first, first.copy(notes = listOf("likes tea")))
        assertEquals(listOf("likes tea"), next.copy!!.notes)
        assertEquals(next.copy, cloud.sync(null, Synced.EMPTY).copy)
        cloud.delete()
        cloud.delete()
        assertEquals(Outcome.GONE, cloud.sync(first, first).outcome)
        assertEquals("Also a phone that just logged in with a login that still counts", Outcome.GONE, cloud.sync(null, first).outcome)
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
        override fun loginEnded() { asked++ }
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
        fun home(message: String = "", live: Boolean = false, ended: Boolean = false, outcome: Outcome? = null) = notice(message, live, ended, outcome)
        assertNull("The session comes first", home("Listening", live = true, ended = true, outcome = Outcome.TOO_LONG))
        assertEquals("Also when the sync ended during a session", R.string.user_too_long_help, home(outcome = Outcome.TOO_LONG))
        assertEquals("Also after a restart", R.string.user_ended, home(ended = true))
        assertNull("An error of the session comes first", home("Halo Controls didn\u2019t connect.", ended = true))
        for (fine in listOf(Outcome.DONE, Outcome.BUSY, Outcome.GONE, null)) assertNull("$fine", home(outcome = fine))
    }

    @Test fun theRealReasonOfAFailureIsKept() {
        val offline = java.io.IOException("offline")
        assertSame(offline, assertThrows(java.io.IOException::class.java) { unwrapped { throw java.util.concurrent.ExecutionException(offline) } })
        assertEquals("fine", unwrapped { "fine" })
    }
}
