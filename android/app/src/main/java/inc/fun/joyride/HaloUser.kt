package inc.`fun`.joyride

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.GoogleAuthProvider
import inc.`fun`.joyride.CloudCopy.Outcome
import inc.`fun`.joyride.skydive.Diary
import inc.`fun`.joyride.skydive.SkydiveForeground
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Everything on this phone that belongs to the person and not to the app, and whose it is. It needs no login, so it also works after one ended. */
internal class PhoneCopy(private val context: Context) : Here {
    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val store = prefs("halo_user")
    private val look = prefs("look")
    private val memory = Memory(context)

    /**
     * Throws when the phone can't write it down. Android keeps such a change in memory until the next start, so what was there is put back first.
     * Otherwise a sync could go on as if a deletion was over, or nobody would finish clearing the phone.
     */
    private fun write(change: SharedPreferences.Editor.() -> Unit) {
        val before = store.all
        if (store.edit().apply(change).commit()) return
        store.edit().clear().apply { for ((key, value) in before) if (value is Boolean) putBoolean(key, value) else putString(key, value as String) }.commit()
        error("Not written")
    }

    val owner get() = store.getString("uid", null)
    /** Nothing here came from anyone yet, so there is nothing to ask about. */
    val bare get() = read() == Synced.EMPTY && SERVERS.all { prefs(it).all.isEmpty() } && !ChatLogin(context).signedIn && Skills(context).all().isEmpty()

    /** Without a last copy nothing counts as forgotten, also when the cloud copy was deleted meanwhile. */
    fun take(uid: String) = store.edit().putString("uid", uid).remove("last").remove("deleting").remove("half").remove("left").apply()
    /** Whether this came with another login than [uid]. Only the user knows whether that was them too. */
    fun foreign(uid: String) = owner != null && owner != uid && !bare
    /** What is here joins the first person who logs in. Anything from another login stays [foreign] until the user answers. */
    fun own(uid: String) { if (owner != uid && !foreign(uid)) take(uid) }
    /** Whether what is here may go to the cloud of [uid]. Never while a deletion or the clearing of this phone isn't finished. */
    fun syncs(uid: String) = !foreign(uid) && !deleting && !leaving
    /**
     * The user wants another address than that of [uid]. What is here can have been synced with it, so it stays theirs and the next person is asked, see [foreign].
     * A deletion that isn't finished stays known too. Android can end Halo before it logs out, so this login counts as logged out from here on.
     */
    fun giveUp(uid: String) = write { remove("last").remove("agreed").putString("given_up", uid) }
    fun gaveUp(uid: String) = store.getString("given_up", null) == uid
    /** Someone has just logged in. That can be the login that was given up before. When it ends, a deletion is worth telling again. */
    fun arrive() = store.edit().remove("ended").remove("half").remove("last").remove("given_up").remove("told").apply()

    /**
     * The user says here that the address of [uid] is theirs. For a mistyped one, a stranger can open the link.
     * A full phone can't write down that an address was given up. So only this lets a password login sync, and when it is missing or lost, nothing is uploaded.
     */
    fun agree(uid: String) = store.edit().putString("agreed", uid).apply()
    fun agreed(uid: String) = store.getString("agreed", null) == uid
    /** Google's own logins can't be mistyped. For a password, Firebase has to have [verified] the address too. */
    fun confirmed(uid: String, google: Boolean, verified: Boolean) = google || verified && agreed(uid)

    /** A Halo that was new when it asked for a login asks again at the next start. */
    fun askAgain() { prefs("setup").run { if (getBoolean("needs_user", false)) edit().remove("asked_user").apply() } }

    /** Whether the cloud copy is surely gone. The login can still be there. */
    val half get() = store.getBoolean("half", false)
    // Without a last copy, everything here counts as not synced. When the phone can't write it down, what comes next must not happen either.
    // It is true all the same, so until the next start Halo goes on knowing it.
    override fun copyGone() = check(store.edit().putBoolean("half", true).remove("last").commit()) { "Not written" }

    override fun loginEnded() {
        store.edit().putBoolean("ended", true).remove("half").remove("told").apply()
        askAgain()
    }
    /** Until the user logs in again, or says that they don't want to. */
    val ended get() = store.getBoolean("ended", false)
    fun seen() = store.edit().remove("ended").remove("half").putBoolean("told", true).apply()
    /** They know that a deletion may not be finished. It is still kept, for when the same person logs in again. */
    val told get() = store.getBoolean("told", false)

    /** The user asked to be deleted, and it can stop halfway. */
    val deleting get() = store.getBoolean("deleting", false)
    fun startDeleting() = write { putBoolean("deleting", true).remove("told") }
    /** The phone is being cleared. The mark is written first and goes last, so it is always finished. */
    val leaving get() = store.getBoolean("leaving", false)
    fun startLeaving() = write { putBoolean("leaving", true) }

    override fun read() = Synced(memory.name, memory.notes, Synced.LOOK.associateWith { look.getString(it, null).orEmpty() }.filterValues(String::isNotEmpty))
    /** What the phone and the cloud both held after the last sync. */
    override fun last() = store.getString("last", null)?.let { Synced.read(JSONObject(it)) }

    /** Takes over [copy], with what changed here since [before]. False when both together are too long, and then nothing changes. */
    override fun apply(before: Synced, copy: Synced): Boolean {
        val next = Synced.merge(before, read(), copy)
        if (next.tooLong) return false
        memory.name = next.name
        memory.notes = next.notes
        look.edit().apply { for (key in Synced.LOOK) next.look[key]?.let { putString(key, it) } ?: remove(key) }.apply()
        store.edit().putString("last", copy.fields().toString()).apply()
        return true
    }

    /** Leaves nothing for the next person, and setup starts again. Blocks. It can run again when it stopped halfway. */
    fun wipe() {
        startLeaving()
        // Android keeps this switch, so nothing below clears it.
        WristService.turn(context, false)
        ChatLogin(context).signOut()
        for (name in SERVERS + listOf("account", "memory", "look", "voice")) check(prefs(name).edit().clear().commit())
        check(Skills(context).clear())
        // It names nobody, but the next person could ask Halo what went wrong here.
        Diary.clear(context)
        check(prefs("setup").edit().remove("finished").remove("providers").remove("asked_user").putBoolean("needs_user", true).commit())
        write { clear().putBoolean("left", true) }
    }
    /** Cleared, and nobody has logged in since. */
    val left get() = store.getBoolean("left", false)

    private companion object { val SERVERS = listOf(ServerSettings.ANSWERS, ServerSettings.SPEECH) }
}

/** The person who uses Halo. Their memory and look follow them to another phone. A session never waits for any of this. */
internal class HaloUser(private val context: Context) {
    private val auth by lazy { FirebaseAuth.getInstance(app(context.applicationContext)) }
    /** False in a build without a Firebase project, such as a contributor's. Then nothing asks for a login. */
    val available = listOf(R.string.firebase_project, R.string.firebase_app, R.string.firebase_key, R.string.google_login_client).all { context.getString(it).isNotEmpty() }
    private val current get() = if (available) auth.currentUser?.takeUnless { phone.gaveUp(it.uid) } else null
    private val phone = PhoneCopy(context)

    val email get() = current?.email.orEmpty()
    val loggedIn get() = current != null
    val byGoogle get() = current?.providerData?.any { it.providerId == GoogleAuthProvider.PROVIDER_ID } == true
    /** What Firebase and its rules go by. For a password, someone opened the mail to that address. */
    private val verified get() = byGoogle || current?.isEmailVerified == true
    /** The same, and the user said here that it was them. */
    val confirmed get() = current?.let { phone.confirmed(it.uid, byGoogle, it.isEmailVerified) } == true
    /** Someone opened the mail, and nobody said here that it was them. Such as after an update from a Halo that didn't ask. */
    val unclaimed get() = verified && !confirmed && !foreign
    val foreign get() = current?.uid?.let(phone::foreign) == true
    val settled get() = confirmed && !foreign
    /** A deletion that stopped halfway. Nothing is synced any more, and the user can finish it. Someone else can't. */
    val deleting get() = loggedIn && !foreign && phone.deleting
    /** The same, and the copy in the cloud is surely gone. Also when another phone began it. */
    val half get() = phone.half && phone.owner.let { it != null && it == current?.uid }
    /** The user asked to be deleted, and then the login ended. It can have been deleted, or ended for another reason, and nobody can ask Firebase any more. */
    val unsure get() = available && phone.deleting && !phone.told && !loggedIn
    // Android can end Halo right after Firebase deleted the login, and before that was written down.
    val ended get() = available && (phone.ended || phone.half && !loggedIn)
    /** Someone who is still logged in was told nothing yet, and a new login clears it by itself. */
    fun seen() { if (!loggedIn) phone.seen() }
    /** Whether something here is not in the cloud. */
    val unsynced get() = phone.read() != phone.last()

    /**
     * Android ended Halo while it was clearing the phone. Nothing personal may be shown or used before [tidy]. A deletion that only began is no
     * reason to clear anything: the login can have ended for another reason, and a build without Firebase never has one.
     */
    val unfinished get() = !working && phone.leaving
    fun tidy() {
        if (available) auth.signOut()
        phone.wipe()
    }

    suspend fun google(activity: Activity) = enter(ask(activity))
    /** Shows Google's own account picker. Throws when it is closed. */
    private suspend fun ask(activity: Activity): AuthCredential {
        val option = GetSignInWithGoogleOption.Builder(context.getString(R.string.google_login_client)).build()
        // A child of its own, so only waiting for the picker can be given up, and never what follows.
        val answer = coroutineScope {
            async { CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build()).credential }
                .also { picking = it }.await()
        }
        check(answer is CustomCredential)
        return GoogleAuthProvider.getCredential(GoogleIdTokenCredential.createFrom(answer.data).idToken, null)
    }

    suspend fun password(email: String, password: String) = enter(EmailAuthProvider.getCredential(email, password))

    private suspend fun enter(credential: AuthCredential) = turn.withLock {
        finishLeaving()
        await(auth.signInWithCredential(credential))
        arrive()
    }

    suspend fun create(email: String, password: String) {
        turn.withLock {
            finishLeaving()
            await(auth.createUserWithEmailAndPassword(email, password))
            arrive()
        }
        sendConfirmation()
    }

    /** Nobody logs in on a phone that is still being cleared, because the next start would clear what is theirs. */
    private suspend fun finishLeaving() { if (phone.leaving) withContext(Dispatchers.IO) { phone.wipe() } }

    private fun arrive() {
        outcome = null
        val uid = auth.currentUser!!.uid
        // They typed the password of a confirmed address. One that was given up here is asked about again.
        val agrees = verified && !phone.gaveUp(uid)
        phone.arrive()
        if (agrees) phone.agree(uid)
        phone.own(uid)
    }

    suspend fun keep() = turn.withLock {
        check(!phone.leaving) { "Clearing has begun" }
        phone.take(current!!.uid)
    }
    suspend fun clearOthers() = turn.withLock {
        val uid = current!!.uid
        val agreed = phone.agreed(uid)
        withContext(Dispatchers.IO) { phone.wipe() }
        phone.take(uid)
        if (agreed) phone.agree(uid)
    }

    /** Ends the login and touches nothing else. */
    suspend fun stepBack() = turn.withLock {
        auth.signOut()
        phone.askAgain()
    }

    /**
     * For a mistyped address. It only ends the login, and what is on the phone stays. A stranger can have opened the link, so that changes nothing.
     * It deletes nothing: another phone can confirm the address at any moment, and Firebase can't delete a user only while they are unconfirmed.
     * When it can't be written down, they stay logged in, and still nothing is synced, see [PhoneCopy.agree].
     */
    suspend fun discard() = turn.withLock {
        phone.giveUp(current!!.uid)
        auth.signOut()
        phone.askAgain()
    }

    suspend fun sendConfirmation() { await(current!!.sendEmailVerification()) }
    suspend fun forgot(email: String) { await(auth.sendPasswordResetEmail(email)) }

    /** The user says that they opened the mail. The old login still says no, so it is renewed at once. */
    suspend fun check(): Boolean = turn.withLock {
        val user = current ?: return false
        await(user.reload())
        // Without this, a phone that can't write asks again after a restart, and uploads nothing until then.
        if (verified) {
            await(user.getIdToken(true))
            phone.agree(user.uid)
        }
        confirmed
    }

    private fun cloud(uid: String) =
        CloudCopy(context.getString(R.string.firebase_project), uid, ::renew) { path, body -> post(path, body, unwrapped { Tasks.await(current!!.getIdToken(false)) }.token!!) }

    private fun noUser(e: Exception) = e is FirebaseAuthInvalidUserException && e.errorCode == "ERROR_USER_NOT_FOUND"
    /** Whether the address is confirmed by now. The login is new afterwards, so the database sees the same. */
    private suspend fun fresh(): Boolean {
        await(current!!.reload())
        await(current!!.getIdToken(true))
        return verified
    }
    private suspend fun mark(uid: String) = withContext(Dispatchers.IO) { cloud(uid).delete() }
    /** Also fine when another phone was faster. */
    private suspend fun remove() { try { await(current!!.delete()) } catch (e: FirebaseAuthInvalidUserException) { if (!noUser(e)) throw e } }

    /** Gets a new login from Firebase. False when this user was deleted. */
    private fun renew(): Boolean = try {
        unwrapped { Tasks.await(current!!.getIdToken(true)) }
        true
    } catch (e: FirebaseAuthInvalidUserException) {
        // It also means a disabled user or a changed password.
        if (e.errorCode == "ERROR_USER_NOT_FOUND") false else throw e
    }

    /** Null when there is nothing to sync with. Throws when Firebase can't be reached. */
    suspend fun sync(): Outcome? = turn.withLock { syncNow() }

    private suspend fun syncNow(): Outcome? {
        // Android can have ended Halo right before it logged out.
        val uid = current?.uid ?: return null.also { if (available) auth.signOut() }
        if (phone.leaving) return null
        phone.own(uid)
        outcome = try {
            syncOnce(phone, { current?.uid }, auth::signOut) {
                if (confirmed && phone.syncs(uid)) cloud(uid) else null
            }
        } catch (e: Exception) {
            outcome = null
            throw e
        }
        return outcome
    }

    /** Clears the phone for the next person. False when something could be lost for good, and then nothing happens unless the user wants it [anyway]. */
    suspend fun logOut(anyway: Boolean): Boolean = turn.withLock {
        // In the same turn, so nothing can change between the check and the clearing.
        if (!anyway && loses(runCatching { syncNow() }.getOrNull(), phone)) return false
        leave()
        true
    }

    private suspend fun leave() {
        phone.startLeaving()
        auth.signOut()
        withContext(Dispatchers.IO) { phone.wipe() }
        outcome = null
        // Otherwise Google would pick the same account again without asking.
        runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
            .onFailure { Log.w("Joyride", "Google keeps its last choice: " + it.javaClass.simpleName) }
    }

    /**
     * Deletes the cloud copy, then the login, then what is on the phone. Firebase allows it only right after a login, so the user logs in once more,
     * with Google or [password]. Also an unconfirmed user leaves the mark, see [erase]. It can run again when it stopped halfway.
     */
    suspend fun delete(activity: Activity, password: String) = deleteUser(turn, { current?.uid }, { withContext(Dispatchers.IO) { renew() } },
        prove = { await(current!!.reauthenticate(if (byGoogle) ask(activity) else EmailAuthProvider.getCredential(email, password))) },
        erase = { uid -> erase(::fresh, { phone.startDeleting(); mark(uid); phone.copyGone() }) { remove() } }, ::leave)

    private fun post(path: String, body: JSONObject, token: String): Pair<Int, String> {
        val project = context.getString(R.string.firebase_project)
        val request = URL("https://firestore.googleapis.com/v1/projects/$project/databases/(default)/documents$path").openConnection() as HttpsURLConnection
        try {
            // A redirect could carry the login to another host.
            request.instanceFollowRedirects = false
            request.connectTimeout = 10_000
            request.readTimeout = 15_000
            request.requestMethod = "POST"
            request.doOutput = true
            request.setRequestProperty("Content-Type", "application/json")
            request.setRequestProperty("Authorization", "Bearer $token")
            request.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = request.responseCode
            return status to (if (status == 200) request.inputStream else request.errorStream)?.use { String(it.readNBytes(262_144)) }.orEmpty()
        } finally { request.disconnect() }
    }

    private suspend fun <T> await(task: Task<T>): T = withContext(Dispatchers.IO) {
        unwrapped { Tasks.await(task) }
    }

    companion object {
        // One login, sync or deletion at a time, also when two screens ask.
        private val turn = Mutex()
        private var picking: Job? = null
        /**
         * Halo is in front again. Android can close Google's picker without an answer, such as when the user comes back through Halo's icon.
         * An answer comes at about the same time, so it gets a moment. A picker that opens later is another job.
         */
        fun pickerGone() {
            val open = picking?.takeIf { it.isActive } ?: return
            // Turning the phone brings Halo to the front for a moment too, behind a picker that is still open.
            scope.launch { delay(3_000); if (MainActivity.inFront) open.cancel() }
        }
        // They go on when a screen closes, so none stops halfway because of that.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineName("Halo user"))
        /** How the last sync ended. Null when there was none, or when it failed. Home shows it, see [notice]. */
        @Volatile var outcome: Outcome? = null
            private set
        /** The phone is about to be cleared, so nothing personal can change and no session can start. */
        var working = false
            private set

        /** Ends a session, holds everything else back while [work] runs, and then tells how it went. For the main thread. */
        fun hold(work: suspend () -> Unit, then: (Throwable?) -> Unit) {
            if (working) return
            working = true
            SkydiveForeground.active?.end()
            MainActivity.update()
            scope.launch {
                val failure = runCatching { work() }.exceptionOrNull()
                if (failure != null) Log.w("Joyride", "Halo user: " + failure.javaClass.simpleName)
                working = false
                then(failure)
                MainActivity.update()
            }
        }

        /** Whatever goes wrong waits for the next time. */
        fun syncSoon(context: Context) {
            val app = context.applicationContext
            scope.launch {
                runCatching { HaloUser(app).sync() }.onFailure { Log.w("Joyride", "Not synced: " + it.javaClass.simpleName) }
                MainActivity.update()
            }
        }

        // The values are public. The database rules protect the data, not these.
        private fun app(context: Context) = FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
            .setProjectId(context.getString(R.string.firebase_project)).setApplicationId(context.getString(R.string.firebase_app))
            .setApiKey(context.getString(R.string.firebase_key)).build()).also {
            // Firebase saves a sign-out a moment later, and Android can have ended Halo before that.
            if (PhoneCopy(context).left) FirebaseAuth.getInstance(it).signOut()
        }
    }
}
