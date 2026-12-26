package inc.`fun`.joyride

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.text.InputFilter
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import inc.`fun`.joyride.art.*
import inc.`fun`.joyride.skydive.Look
import inc.`fun`.joyride.skydive.Provider
import inc.`fun`.joyride.skydive.SkydiveForeground
import inc.`fun`.joyride.skydive.ToolCall
import kotlinx.coroutines.*

/** Any app can supply the preview. Only the person holding the phone can supply the question. */
class ShareText : ComponentActivity() {
    private val look by lazy { Look(this) }
    private val user by lazy { HaloUser(applicationContext) }
    private lateinit var question: EditText
    private var sent = false
    private lateinit var approved: String
    private val destination get() = if (look.talk == Provider.CHATGPT) ChatLogin(this).destination else ServerSettings(this).destination
    private val locked get() = getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked

    private fun ready() = !locked && SkydiveForeground.active == null && look.keepTalks &&
        getSharedPreferences("setup", MODE_PRIVATE).getBoolean("finished", false) &&
        !HaloUser.working && !user.unfinished && !user.foreign && !user.deleting &&
        (if (look.talk == Provider.CHATGPT) ChatLogin(this).signedIn else ServerSettings(this).ready)

    private fun close(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val state = savedInstanceState
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (locked || state?.getBoolean("sent") == true || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return finish()
        val shared = runCatching {
            if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain" || intent.data != null ||
                intent.hasExtra(Intent.EXTRA_STREAM)) null
            // ClipData can carry a preview thumbnail. Never read it or open a URI.
            else intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.length <= 8000 }
                ?.replace(ToolCall.tags, "")?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: return close(R.string.share_invalid)
        if (!ready()) return close(R.string.share_unavailable)
        val provider = look.talk
        approved = destination
        if (state != null && state.getString("destination") != approved) return finish()
        question = EditText(this).apply {
            hint = getString(R.string.share_question)
            filters = arrayOf(InputFilter.LengthFilter(1000))
            minimumHeight = dp(56)
            setText(state?.getString("question"))
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPagePadding(dp(24))
            addView(this@ShareText.title(getString(R.string.share_text)))
            addView(text(shared, 16f).apply {
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = box(0xff1b1b20.toInt(), 16)
            }, MATCH_PARENT, WRAP_CONTENT)
            addView(question, MATCH_PARENT, WRAP_CONTENT)
            addView(label(getString(R.string.share_notice, getString(if (provider == Provider.CHATGPT) R.string.chatgpt else R.string.your_server))).apply {
                setPadding(0, dp(12), 0, dp(16))
            })
            addView(pill(getString(R.string.send)) {
                val words = question.text.toString().trim()
                if (words.isEmpty()) question.error = question.hint
                else if (!ready() || provider != look.talk || approved != destination) close(R.string.share_unavailable)
                else if (!sent) {
                    sent = true
                    question.isEnabled = false
                    send(words, shared, approved)
                }
            }, MATCH_PARENT, WRAP_CONTENT)
            addView(pill(getString(android.R.string.cancel), false) { if (!sent) finish() }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        setContentView(ScrollView(this).apply {
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            addView(page, MATCH_PARENT, WRAP_CONTENT)
        })
        lifecycleScope.launch { SkydiveForeground.session.collect { if (it != null) finish() } }
    }

    private fun send(words: String, shared: String, destination: String) {
        val app = applicationContext
        lifecycleScope.launch {
            val queued = withContext(NonCancellable + Dispatchers.IO) {
                val talks = Talks.of(app)
                val id = talks.begin(words, outside = true).get() ?: return@withContext false
                try {
                    TaskRun.add(app, id, words, typed = true, shared = shared, destination = destination)
                    true
                } catch (_: Exception) {
                    talks.delete(id).get()
                    false
                }
            }
            close(if (queued) R.string.share_sent else R.string.not_sent)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val out = outState
        out.putBoolean("sent", sent)
        if (::approved.isInitialized) out.putString("destination", approved)
        if (!sent && ::question.isInitialized) out.putString("question", question.text.toString())
    }
}
