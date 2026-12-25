package inc.`fun`.joyride.art

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListPopupWindow
import android.widget.TextView
import inc.`fun`.joyride.Choice
import inc.`fun`.joyride.PhoneVoice
import inc.`fun`.joyride.R
import inc.`fun`.joyride.skydive.Provider

internal const val GREY = 0xffb4b4ba.toInt()

internal fun Context.text(words: CharSequence, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
    text = words
    textSize = size
    setTextColor(color)
    typeface = Typeface.create(Typeface.DEFAULT, 500, false)
}

internal fun Context.box(color: Int, round: Int, line: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(round).toFloat()
    if (line != 0) setStroke(dp(1), line)
}

internal fun LinearLayout.head(back: () -> Unit) {
    orientation = LinearLayout.VERTICAL
    setPadding(context.dp(16), context.dp(4), context.dp(16), context.dp(24))
    addView(ImageButton(context).apply {
        setImageResource(R.drawable.back)
        contentDescription = context.getString(R.string.back)
        background = null
        setOnClickListener { back() }
    }, context.dp(48), context.dp(48))
}

/** A list that drops down from the view. */
private fun View.drop(options: List<CharSequence>, use: (Int) -> Unit) {
    ListPopupWindow(context).apply {
        anchorView = this@drop
        isModal = true
        setBackgroundDrawable(context.box(0xff33333b.toInt(), 14))
        setAdapter(ArrayAdapter(context, android.R.layout.simple_list_item_1, options))
        setOnItemClickListener { _, _, index, _ -> dismiss(); use(index) }
        show()
        // Such as when a session starts, which closes the page but not the list.
        val watch = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {}
            override fun onViewDetachedFromWindow(view: View) = dismiss()
        }
        this@drop.addOnAttachStateChangeListener(watch)
        setOnDismissListener { this@drop.removeOnAttachStateChangeListener(watch) }
    }
}

/** What Halo is connected to. [open] changes it. */
internal class Connection(val name: Int, val detail: String, val status: Int, val open: (() -> Unit)? = null)

/** Who does what, in three lists. In the first setup it ends with a button. */
internal class ProvidersView(context: Context, private val choice: () -> Choice,
    private val connections: () -> List<Connection>, private val note: () -> String, first: Boolean,
    private val pick: (Choice) -> Unit, next: () -> Unit, back: () -> Unit) : LinearLayout(context) {
    private val updates = mutableListOf<() -> Unit>()
    private val links = LinearLayout(context).apply {
        orientation = VERTICAL
        background = context.box(0xff1b1b20.toInt(), 20)
        clipToOutline = true
    }
    private val linksTitle = heading(R.string.connections)
    private val hint = context.text("", 14f, GREY).apply { setPadding(context.dp(8), context.dp(14), context.dp(8), 0) }

    init {
        head(back)
        addView(context.text(context.getString(if (first) R.string.providers_first else R.string.providers), 28f).apply {
            isAccessibilityHeading = true
            setPadding(context.dp(8), context.dp(4), context.dp(8), 0)
        })
        addView(if (first) context.text(context.getString(R.string.providers_mix), 15f, GREY).apply { setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(20)) }
            else heading(R.string.providers_who))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            background = context.box(0xff1b1b20.toInt(), 20)
            setPadding(context.dp(16), context.dp(4), context.dp(16), context.dp(16))
            choice(R.string.brain, R.string.brain_help, { choice().brain }) { choice().copy(brain = it) }
            choice(R.string.voice, R.string.voice_help, { choice().voice }) { choice().copy(voice = it) }
            choice(R.string.talk, R.string.talk_help, { choice().talk }) { choice().copy(picked = it) }
        }, MATCH_PARENT, WRAP_CONTENT)
        if (!first) {
            addView(linksTitle)
            addView(links, MATCH_PARENT, WRAP_CONTENT)
        }
        addView(hint)
        if (first) {
            addView(View(context), LayoutParams(MATCH_PARENT, context.dp(24), 1f))
            addView(context.pill(context.getString(R.string.next_step), tap = next), MATCH_PARENT, WRAP_CONTENT)
        }
        update()
    }

    private fun heading(words: Int) = context.text(context.getString(words), 14f, context.getColor(R.color.halo_violet)).apply {
        isAccessibilityHeading = true
        setPadding(context.dp(8), context.dp(24), context.dp(8), context.dp(8))
    }

    private fun LinearLayout.choice(name: Int, help: Int, now: () -> Provider, with: (Provider) -> Choice) {
        addView(context.text(context.getString(name), 17f).apply { setPadding(0, context.dp(14), 0, 0) })
        addView(context.text(context.getString(help), 14f, GREY).apply { setPadding(0, context.dp(2), 0, context.dp(10)) })
        val field = Button(context).apply {
            isAllCaps = false
            textSize = 16f
            stateListAnimator = null
            setTextColor(Color.WHITE)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(52)
            setPadding(context.dp(16), 0, context.dp(16), 0)
            background = context.box(0xff26262c.toInt(), 14, 0x33ffffff)
            filterTouchesWhenObscured = true
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.expand, 0)
            setOnClickListener { view ->
                val offered = Choice.offered(voice = name == R.string.voice, fits = now() == Provider.PHONE || PhoneVoice.fits(context))
                view.drop(offered.map { option(name, it, it == now()) }) { index -> with(offered[index]).let { if (it != choice()) pick(it) } }
            }
        }
        addView(field, MATCH_PARENT, WRAP_CONTENT)
        updates.add {
            field.text = now().title
            field.contentDescription = "${context.getString(name)}: ${now().title}"
        }
    }

    private fun option(name: Int, which: Provider, chosen: Boolean) = SpannableStringBuilder(which.title + if (chosen) "  \u2713" else "").apply {
        val start = length
        append("\n").append(context.getString(when {
            which == Provider.CHATGPT -> R.string.chatgpt_help
            which == Provider.PHONE -> R.string.own_voice_help
            name == R.string.voice -> R.string.self_voice_help
            else -> R.string.self_help
        }))
        setSpan(RelativeSizeSpan(.8f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(GREY), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    fun update() {
        updates.forEach { it() }
        hint.text = note()
        hint.visibility = if (hint.text.isEmpty()) GONE else VISIBLE
        val all = connections()
        links.removeAllViews()
        for (link in all) links.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(60)
            setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(context.text(context.getString(link.name), 17f))
                if (link.detail.isNotEmpty()) addView(context.text(link.detail, 14f, GREY))
            }, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(context.text(context.getString(link.status), 15f, GREY))
            filterTouchesWhenObscured = true
            link.open?.let { open -> setOnClickListener { open() } }
        }, MATCH_PARENT, WRAP_CONTENT)
        linksTitle.visibility = if (all.isEmpty()) GONE else VISIBLE
        links.visibility = linksTitle.visibility
    }
}

/** Downloads or removes the voice that runs on the phone. It asks about the download again and again, because Android runs that. */
internal class OwnVoiceView(context: Context, private val voice: PhoneVoice, private val check: () -> Unit, private val next: () -> Unit, back: () -> Unit) : LinearLayout(context) {
    private val status = context.text("", 15f).apply {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(context.dp(8), context.dp(16), context.dp(8), 0)
    }
    private val main = context.pill("", tap = ::act)
    private val remove = context.pill("", false) { voice.remove(); update() }
    private val again = Runnable { update() }
    private var checking = false

    init {
        head(back)
        addView(context.text(context.getString(R.string.own_voice_title), 28f).apply {
            isAccessibilityHeading = true
            setPadding(context.dp(8), context.dp(4), context.dp(8), 0)
        })
        addView(context.text(context.getString(R.string.own_voice_notice), 15f, GREY).apply { setPadding(context.dp(8), context.dp(8), context.dp(8), 0) })
        addView(status)
        addView(View(context), LayoutParams(MATCH_PARENT, context.dp(24), 1f))
        addView(main, MATCH_PARENT, WRAP_CONTENT)
        addView(remove, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
        update()
    }

    private fun act() { if (voice.ready) next() else { voice.download(); update() } }

    fun update() {
        removeCallbacks(again)
        val (state, part) = voice.state()
        val words = when (state) {
            PhoneVoice.State.MISSING -> ""
            PhoneVoice.State.WAITING -> context.getString(R.string.own_voice_waiting)
            PhoneVoice.State.LOADING -> context.getString(R.string.own_voice_loading, part)
            PhoneVoice.State.CHECKING -> context.getString(R.string.own_voice_checking)
            PhoneVoice.State.FAILED -> context.getString(R.string.own_voice_failed)
            PhoneVoice.State.READY -> context.getString(R.string.own_voice_ready)
        }
        // Setting the same text again would make a screen reader repeat it every second.
        if (status.text.toString() != words) status.text = words
        val ready = state == PhoneVoice.State.READY
        val loading = state == PhoneVoice.State.WAITING || state == PhoneVoice.State.LOADING
        val busy = loading || state == PhoneVoice.State.CHECKING
        main.text = context.getString(if (ready) R.string.next_step else R.string.own_voice_download)
        main.visibility = if (busy) GONE else VISIBLE
        remove.text = context.getString(if (loading) R.string.own_voice_stop else R.string.own_voice_remove)
        // A failed download can have left some of the files.
        remove.visibility = if (ready || loading || state == PhoneVoice.State.FAILED) VISIBLE else GONE
        if (state != PhoneVoice.State.CHECKING) checking = false
        else if (!checking) { checking = true; check() }
        if (busy) postDelayed(again, 1_000)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(again)
        super.onDetachedFromWindow()
    }
}

/** What the user typed about a server. [key] is empty when they typed none. */
internal class ServerForm(val address: String, val key: String, val model: String, val voice: String)

/** One of the user's own servers. [list] reads its models, which also shows whether it can be reached. */
internal class ServerView(context: Context, speech: Boolean, now: ServerForm, hasKey: Boolean, notice: String,
    private val list: (ServerForm, (Result<List<String>>) -> Unit) -> Unit, save: (ServerForm) -> Unit, usePhone: () -> Unit, back: () -> Unit) : LinearLayout(context) {
    private val address = field(R.string.server_address, now.address, InputType.TYPE_TEXT_VARIATION_URI)
    private val key = field(if (hasKey) R.string.server_key_saved else if (speech) R.string.server_key_optional else R.string.server_key, "",
        InputType.TYPE_TEXT_VARIATION_PASSWORD)
    private val model = field(R.string.server_model, now.model, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    private val voice = field(R.string.server_voice, now.voice, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    private val status = context.text("", 14f, GREY).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val form get() = ServerForm(address.text.toString(), key.text.toString().trim(), model.text.toString().trim(), voice.text.toString().trim())

    init {
        head(back)
        addView(context.text(context.getString(if (speech) R.string.voice_server_title else R.string.server_title), 28f).apply {
            isAccessibilityHeading = true
            setPadding(context.dp(8), context.dp(4), context.dp(8), 0)
        })
        addView(context.text(notice, 15f, GREY).apply {
            setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(12))
        })
        for (view in listOf(address, key, model)) addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
        addView(context.pill(context.getString(R.string.choose_model), false, ::choose), LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
        addView(status, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(context.dp(8), context.dp(10), context.dp(8), 0) })
        if (speech) addView(voice, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
        addView(View(context), LayoutParams(MATCH_PARENT, context.dp(24), 1f))
        addView(context.pill(context.getString(R.string.server_save)) { save(form) }, MATCH_PARENT, WRAP_CONTENT)
        if (speech) addView(context.pill(context.getString(R.string.use_phone_voice), false, usePhone),
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
    }

    private fun field(hint: Int, text: String, type: Int) = EditText(context).apply {
        setHint(hint)
        contentDescription = context.getString(hint)
        inputType = InputType.TYPE_CLASS_TEXT or type
        setText(text)
        setPadding(context.dp(16), 0, context.dp(16), 0)
        minimumHeight = context.dp(52)
        background = context.box(0xff26262c.toInt(), 14, 0x33ffffff)
    }

    private fun choose() {
        status.setText(R.string.server_checking)
        list(form) { found ->
            if (!isAttachedToWindow) return@list
            val names = found.getOrNull().orEmpty()
            status.text = when {
                found.isFailure -> context.getString(R.string.server_unreachable, found.exceptionOrNull()?.message ?: "")
                names.isEmpty() -> context.getString(R.string.server_no_models)
                else -> resources.getQuantityString(R.plurals.server_models, names.size, names.size)
            }
            if (names.isNotEmpty()) model.drop(names) { model.setText(names[it]) }
        }
    }
}
