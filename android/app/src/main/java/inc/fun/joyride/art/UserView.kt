package inc.`fun`.joyride.art

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.util.Log
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import inc.`fun`.joyride.CloudCopy.Outcome
import inc.`fun`.joyride.HaloUser
import inc.`fun`.joyride.MainActivity
import inc.`fun`.joyride.R
import kotlinx.coroutines.launch

/** What went wrong, in words that say what to do. Null when the user closed it themselves. */
internal fun loginError(failure: Throwable): Int? = when (failure) {
    is GetCredentialCancellationException, is kotlinx.coroutines.CancellationException -> null
    is NoCredentialException -> R.string.user_error_no_google
    // Firebase answered, so it is not the connection.
    is inc.`fun`.joyride.CloudCopy.Refused -> R.string.user_error
    is FirebaseNetworkException, is java.io.IOException -> R.string.user_error_offline
    is FirebaseTooManyRequestsException -> R.string.user_error_often
    is FirebaseAuthException -> when (failure.errorCode) {
        "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND", "ERROR_INVALID_CREDENTIAL", "ERROR_INVALID_LOGIN_CREDENTIALS" -> R.string.user_error_wrong
        "ERROR_EMAIL_ALREADY_IN_USE", "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL", "ERROR_CREDENTIAL_ALREADY_IN_USE" -> R.string.user_error_exists
        "ERROR_WEAK_PASSWORD" -> R.string.user_error_weak
        "ERROR_INVALID_EMAIL" -> R.string.user_error_address
        "ERROR_USER_MISMATCH" -> R.string.user_error_other_person
        else -> R.string.user_error
    }
    else -> R.string.user_error
}

private fun Activity.field(hint: Int, type: Int, fill: String) = EditText(this).apply {
    setHint(hint)
    contentDescription = getString(hint)
    inputType = InputType.TYPE_CLASS_TEXT or type
    // Android gives passwords another font, and the hint with them.
    typeface = android.graphics.Typeface.DEFAULT
    setAutofillHints(fill)
    setPadding(dp(16), 0, dp(16), 0)
    minimumHeight = dp(52)
    background = box(0xff26262c.toInt(), 14, 0x33ffffff)
}

/**
 * Logging in, confirming an email, and whose data is on the phone. [later] is null when Halo needs a user.
 * It moves on by itself once the user is settled, see MainActivity.refresh. [next] goes on without that.
 */
internal class UserView(private val activity: Activity, private val user: HaloUser, private val back: () -> Unit,
    private val later: (() -> Unit)?, private val next: () -> Unit) : LinearLayout(activity) {
    companion object {
        // Turning the phone makes a new screen while a login is still running, so these outlive the old one.
        var busy = false
            private set
        private var typing = false
        private var address = ""
        private var status = ""
        fun reset() { typing = false; address = ""; status = "" }
    }

    private val email = activity.field(R.string.user_address, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, View.AUTOFILL_HINT_EMAIL_ADDRESS)
    private val password = activity.field(R.string.user_password, InputType.TYPE_TEXT_VARIATION_PASSWORD, View.AUTOFILL_HINT_PASSWORD)
    private val line = activity.text("", 15f).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private var drawn: Any? = null

    init {
        email.setText(address)
        email.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(text: android.text.Editable) { address = text.toString().trim() }
            override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) {}
        })
        update()
    }

    private fun words(id: Int, vararg with: Any) = activity.getString(id, *with)
    private fun button(name: Int, primary: Boolean = false, tap: () -> Unit) =
        addView(activity.pill(words(name), primary) { if (!busy) tap() }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = activity.dp(12) })

    /** Draws only what changed, so typed text stays. */
    fun update() {
        line.text = if (busy) words(R.string.user_wait) else status
        val now = listOf(user.loggedIn, user.confirmed, user.foreign, typing)
        if (now != drawn) { drawn = now; draw() }
    }

    /** Closes what is open here. False when the page itself should close. */
    fun close(): Boolean = when {
        busy -> true
        // Nobody may go on with someone else's data before this is answered.
        user.foreign -> true.also { run { user.stepBack() } }
        typing && !user.loggedIn -> true.also { typing = false; status = ""; update() }
        else -> false
    }

    private fun draw() {
        removeAllViews()
        head(back)
        val foreign = user.foreign
        val confirming = user.loggedIn && !user.confirmed
        addView(activity.text(words(if (foreign) R.string.user_foreign_title else if (confirming) R.string.user_confirm_title else R.string.user_title), 28f).apply {
            isAccessibilityHeading = true
            setPadding(activity.dp(8), activity.dp(4), activity.dp(8), 0)
        })
        addView(activity.text(if (foreign) words(R.string.user_foreign_help, user.email) else if (confirming) words(R.string.user_confirm_help, user.email) else words(R.string.user_help), 15f, GREY).apply {
            setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(12))
        })
        if (typing && !user.loggedIn) for (view in listOf(email, password))
            addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = activity.dp(12) })
        addView(line, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(activity.dp(8), activity.dp(12), activity.dp(8), 0) })
        addView(View(activity), LayoutParams(MATCH_PARENT, activity.dp(24), 1f))
        if (foreign) {
            button(R.string.user_foreign_keep, true) { run { user.keep() } }
            button(R.string.user_foreign_clear) { HaloUser.hold({ user.clearOthers() }) { status = it?.let(::loginError)?.let { id -> words(id) }.orEmpty() } }
        } else if (confirming) {
            button(R.string.user_confirmed, true) { run { if (!user.check()) status = words(R.string.user_not_confirmed) } }
            button(R.string.user_again) { run { user.sendConfirmation(); status = words(R.string.user_sent, user.email) } }
            button(R.string.user_other) { run { val was = user.email; typing = true; if (!user.discard()) status = words(R.string.user_address_stays, was) } }
            button(R.string.user_continue) { next() }
        } else if (typing) {
            button(R.string.user_log_in, true) { typed { address, secret -> user.password(address, secret) } }
            button(R.string.user_create) { typed { address, secret -> user.create(address, secret) } }
            button(R.string.user_forgot) {
                val to = address
                if (to.isEmpty()) say(R.string.user_error_address) else run { user.forgot(to); status = words(R.string.user_sent, to) }
            }
        } else {
            button(R.string.user_google, true) { run { user.google(activity) } }
            button(R.string.user_email) { typing = true; status = ""; update() }
            later?.let { button(R.string.user_later, tap = it) }
        }
    }

    private fun say(id: Int) { status = words(id); update() }
    private fun typed(use: suspend (String, String) -> Unit) {
        val to = address
        val secret = password.text.toString()
        if (to.isEmpty() || secret.isEmpty()) say(R.string.user_error_fields) else run { use(to, secret); password.setText("") }
    }

    private fun run(work: suspend () -> Unit) {
        busy = true
        status = ""
        update()
        HaloUser.scope.launch {
            val failure = runCatching { work() }.exceptionOrNull()
            busy = false
            if (failure != null) {
                Log.w("Joyride", "Login failed: " + failure.javaClass.simpleName)
                status = loginError(failure)?.let { words(it) }.orEmpty()
            }
            // This screen may be gone by now.
            update()
            MainActivity.update()
        }
    }
}

/** What Settings offers someone who is logged in. */
internal object UserMenu {
    fun open(activity: MainActivity, user: HaloUser) {
        val unconfirmed = !user.confirmed
        activity.show(AlertDialog.Builder(activity).setTitle(user.email)
            .setMessage(when {
                user.deleting || HaloUser.outcome == Outcome.HALF -> R.string.user_half_help
                unconfirmed -> R.string.user_unconfirmed_help
                HaloUser.outcome == Outcome.TOO_LONG -> R.string.user_too_long_help
                HaloUser.outcome == Outcome.DONE && !user.unsynced -> R.string.user_synced
                else -> R.string.user_not_synced
            })
            .setPositiveButton(R.string.user_log_out) { _, _ -> askLogOut(activity, user) }
            .setNeutralButton(R.string.user_delete) { _, _ -> askDelete(activity, user) }
            .setNegativeButton(if (unconfirmed) R.string.user_confirm_title else android.R.string.cancel) { _, _ -> if (unconfirmed) activity.confirmUser() }.show())
    }

    private fun askLogOut(activity: MainActivity, user: HaloUser) = activity.show(AlertDialog.Builder(activity).setTitle(R.string.user_log_out).setMessage(R.string.user_log_out_help)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.user_log_out) { _, _ ->
            var lost = false
            HaloUser.hold({
                // Nothing can change here until the phone is clear, so what is synced now is all there is.
                runCatching { user.sync() }
                // After half a deletion, or one on another phone, nothing would come back.
                lost = user.unsynced || user.deleting || HaloUser.outcome == Outcome.HALF || !user.loggedIn
                if (!lost) user.logOut()
            }) { failure -> if (lost) MainActivity.whenVisible { askLose(it, user) } else left(user, failure, null) }
        }.show())

    private fun askLose(activity: MainActivity, user: HaloUser) = activity.show(AlertDialog.Builder(activity).setTitle(R.string.user_log_out).setMessage(R.string.user_log_out_lost)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.user_log_out_anyway) { _, _ -> HaloUser.hold({ user.logOut() }) { left(user, it, null) } }.show())

    private fun askDelete(activity: MainActivity, user: HaloUser) {
        val password = activity.field(R.string.user_password, InputType.TYPE_TEXT_VARIATION_PASSWORD, View.AUTOFILL_HINT_PASSWORD)
        val google = user.byGoogle
        val form = LinearLayout(activity).apply { setPadding(activity.dp(20), activity.dp(12), activity.dp(20), 0); addView(password, MATCH_PARENT, WRAP_CONTENT) }
        activity.show(AlertDialog.Builder(activity).setTitle(R.string.user_delete).setMessage(R.string.user_delete_help).apply { if (!google) setView(form) }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (google) R.string.user_google else R.string.user_delete) { _, _ ->
                val secret = password.text.toString().ifEmpty { " " }
                HaloUser.hold({
                    // Logging in with Google again would make a new user in its place.
                    if (user.gone()) user.logOut() else {
                        if (google) user.google(activity, again = true) else user.password(user.email, secret, again = true)
                        user.delete()
                    }
                }) { left(user, it, R.string.user_deleted) }
            }.show())
    }

    /** The phone is clear, or [failure] says why not. */
    private fun left(user: HaloUser, failure: Throwable?, done: Int?) = MainActivity.whenVisible { activity ->
        // Firebase ended the login while it tried, see syncOnce.
        val words = if (failure == null) done else if (user.loggedIn || user.unfinished) loginError(failure) else R.string.user_ended
        if (!user.loggedIn) activity.afterLeaving()
        if (words != null) activity.show(AlertDialog.Builder(activity).setMessage(words).setPositiveButton(android.R.string.ok, null).show())
    }
}
