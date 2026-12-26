package inc.`fun`.joyride

import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ExecutionException

/** What follows a Halo user to another phone. Nothing else ever leaves for Halo's cloud. */
internal data class Synced(val name: String, val notes: List<String>, val look: Map<String, String>) {
    /** Too much for one phone's memory, so the user has to shorten it first. */
    val tooLong get() = notes.sumOf(String::length) > Memory.MAX_CHARS

    fun fields(): JSONObject = JSONObject().put("version", JSONObject().put("integerValue", "1")).put("name", string(name))
        // A note is always one line.
        .put("notes", string(notes.joinToString("\n")))
        .put("look", JSONObject().put("mapValue", JSONObject().put("fields", JSONObject().apply { for ((key, value) in look) put(key, string(value)) })))

    companion object {
        val LOOK = listOf("pointer", "glow", "speed", "close_button")
        val EMPTY = Synced("", emptyList(), emptyMap())

        private fun string(value: String) = JSONObject().put("stringValue", value)

        fun read(fields: JSONObject): Synced {
            fun JSONObject?.text(field: String) = this?.optJSONObject(field)?.optString("stringValue").orEmpty()
            val look = fields.optJSONObject("look")?.optJSONObject("mapValue")?.optJSONObject("fields")
            return Synced(fields.text("name"), fields.text("notes").lines().filter(String::isNotBlank),
                LOOK.associateWith { look.text(it) }.filterValues(String::isNotEmpty))
        }

        /**
         * What [phone] and [cloud] have together, when both were [last] the same. Without a last time nothing counts as deleted.
         * ponytail: when both changed the same setting, the phone that syncs last wins. Keep the time of each change if people notice.
         */
        fun merge(last: Synced?, phone: Synced, cloud: Synced): Synced {
            val before = last ?: EMPTY
            // On a phone that is new to this user, the cloud decides and the phone only fills what is missing there.
            fun pick(old: String, mine: String, theirs: String) = when {
                last == null -> theirs.ifEmpty { mine }
                mine != old -> mine
                else -> theirs
            }
            val notes = Memory.merge(before.notes, cloud.notes, phone.notes).distinctBy(String::lowercase)
            return Synced(pick(before.name, phone.name, cloud.name), notes,
                LOOK.associateWith { pick(before.look[it].orEmpty(), phone.look[it].orEmpty(), cloud.look[it].orEmpty()) }.filterValues(String::isNotEmpty))
        }
    }
}

/** One person's document in Firestore. [renew] gets a new login, or tells that this user does not exist any more. [post] sends a body to a path below the database's documents and returns the status and the answer. */
internal class CloudCopy(private val project: String, private val uid: String, private val renew: () -> Boolean, private val post: (path: String, body: JSONObject) -> Pair<Int, String>) {
    /** [HALF]: the copy is deleted, and the login may still be there. The user has to log in once more to finish it. */
    enum class Outcome { DONE, TOO_LONG, GONE, HALF, BUSY }
    class Result(val outcome: Outcome, val copy: Synced? = null)
    class Refused(val status: Int) : IOException()

    /** Runs when the user asked to be deleted and is still there, because that stopped halfway. Tells whether the login is gone now. */
    var finish: () -> Boolean = { true }
    private var deleted = false
    private val place = "projects/$project/databases/(default)/documents/users/$uid"

    /** The document and when it last changed, or null when there is none or the user was [deleted]. */
    private fun get(): Pair<Synced, String>? {
        val (status, text) = post(":batchGet", JSONObject().put("documents", JSONArray().put(place)))
        if (status != 200) throw Refused(status)
        val found = JSONArray(text).let { all -> List(all.length(), all::getJSONObject) }.firstNotNullOfOrNull { it.optJSONObject("found") } ?: return null
        val fields = found.optJSONObject("fields") ?: JSONObject()
        deleted = fields.has("deleted")
        return if (deleted) null else Synced.read(fields) to found.getString("updateTime")
    }

    /** False when it changed since [seen]. */
    private fun commit(write: JSONObject): Boolean {
        val (status, text) = post(":commit", JSONObject().put("writes", JSONArray().put(write)))
        if (status == 200) return true
        val reason = runCatching { JSONObject(text).getJSONObject("error").optString("status") }.getOrNull()
        if (status == 409 || reason in listOf("FAILED_PRECONDITION", "ALREADY_EXISTS", "ABORTED")) return false
        throw Refused(status)
    }

    /**
     * Blocks. Brings [phone] and the cloud together and returns what both should hold. [last] is what both held after the last sync,
     * or null on a phone where this user has just logged in. [gone] runs as soon as the user is known to be deleted here, before anything else is tried.
     */
    fun sync(last: Synced?, phone: Synced, gone: () -> Unit = {}): Result {
        repeat(2) {
            val cloud = get()
            if (deleted) {
                // Android can end Halo while it waits for Firebase, and then only this is left to know it by.
                gone()
                return Result(if (finish()) Outcome.GONE else Outcome.HALF)
            }
            // Deleted from another phone. Only a new login may start again. The database accepts an old one for up to an hour, so ask Firebase.
            if (cloud == null && (last != null || !renew())) return Result(Outcome.GONE)
            val both = Synced.merge(last, phone, cloud?.first ?: Synced.EMPTY)
            if (both.tooLong) return Result(Outcome.TOO_LONG)
            if (both == cloud?.first) return Result(Outcome.DONE, both)
            val unchanged = JSONObject().apply { if (cloud == null) put("exists", false) else put("updateTime", cloud.second) }
            if (commit(JSONObject().put("update", JSONObject().put("name", place).put("fields", both.fields())).put("currentDocument", unchanged)))
                return Result(Outcome.DONE, both)
        }
        return Result(Outcome.BUSY)
    }

    /** Blocks. Puts a mark in place of everything, which the rules keep. So no phone can upload it again. */
    fun delete() {
        val mark = JSONObject().put("deleted", JSONObject().put("booleanValue", true))
        if (!commit(JSONObject().put("update", JSONObject().put("name", place).put("fields", mark)))) throw Refused(409)
    }
}

/**
 * Deletes a user: first the mark in the cloud, then the login. [confirmed] asks Firebase again and gets a new login, because the address can be
 * confirmed on another phone meanwhile. Only for someone who asked to be deleted, because it takes a confirmed user too.
 */
internal suspend fun erase(confirmed: suspend () -> Boolean, mark: suspend () -> Unit, remove: suspend () -> Unit) {
    val before = confirmed()
    try { mark() } catch (e: CloudCopy.Refused) {
        // Only a confirmed login can have put something there, so this one is confirmed by now.
        if (before || !confirmed()) throw e
        mark()
    }
    remove()
}

/**
 * Deletes the user who is logged in, in one [turn]. A sync that waited for its own turn could otherwise come in between, end the login, and leave
 * the phone as it was. [exists] asks Firebase, [prove] logs in once more, and [leave] clears the phone. Throws when the login ended before.
 */
internal suspend fun deleteUser(turn: Mutex, who: () -> String?, exists: suspend () -> Boolean, prove: suspend () -> Unit, erase: suspend (String) -> Unit, leave: suspend () -> Unit) = turn.withLock {
    // It can have ended for another reason, such as a new password, so nobody may be told that they are deleted.
    val uid = checkNotNull(who()) { "The login ended" }
    // Already deleted from another phone. Logging in with Google again would make a new user in its place.
    if (exists()) { prove(); erase(uid) }
    leave()
}

/**
 * Whether logging out can lose something for good. [found] is what the sync right before it found, and null when it failed or could not run.
 * Only a sync that has just reached the cloud shows that the copy is still there.
 */
internal fun loses(found: CloudCopy.Outcome?, here: Here) = found != CloudCopy.Outcome.DONE || here.read() != here.last()

/** What a sync needs from this phone. See [PhoneCopy]. */
internal interface Here {
    fun read(): Synced
    fun last(): Synced?
    fun apply(before: Synced, copy: Synced): Boolean
    /** The user was deleted in the cloud, so this phone has the only copy. The login can still be there. It has to be known after a failed sync and a restart too. */
    fun copyGone()
    /** Firebase ended the login. The user has to learn that, also when Android closes Halo first. */
    fun loginEnded()
}

/**
 * One sync of [here]. [who] is logged in right now. [cloud] gets ready, and is null when nothing may be synced.
 * Firebase ends a login by itself when it can't renew it, such as after a new password or a deletion on another phone. It does that before it
 * says so, by an answer or by an exception. Nothing else ends one during a sync, so whoever is gone afterwards was ended by Firebase.
 */
internal suspend fun syncOnce(here: Here, who: () -> String?, signOut: () -> Unit, cloud: suspend () -> CloudCopy?): CloudCopy.Outcome? {
    val before = here.read()
    val result = runCatching { cloud()?.let { copy -> withContext(Dispatchers.IO) { copy.sync(here.last(), before, here::copyGone) } } }
    if (who() == null || result.getOrNull()?.outcome == CloudCopy.Outcome.GONE) {
        signOut()
        here.loginEnded()
        return CloudCopy.Outcome.GONE
    }
    val found = result.getOrThrow() ?: return null
    return if (found.copy == null || here.apply(before, found.copy)) found.outcome else CloudCopy.Outcome.TOO_LONG
}

/** Firebase's tasks wrap every failure in one that says nothing. */
internal inline fun <T> unwrapped(run: () -> T): T = try { run() } catch (e: ExecutionException) { throw e.cause ?: e }
