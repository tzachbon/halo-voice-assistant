package inc.`fun`.joyride.art

import android.content.Context
import android.graphics.Color
import android.text.BidiFormatter
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import inc.`fun`.joyride.R
import inc.`fun`.joyride.Talks
import inc.`fun`.joyride.skydive.Look
import inc.`fun`.joyride.skydive.SkydiveForeground

/** The talks that Halo kept: the list of all, or the [one] with this ID. It is empty until [list] or [talk] fills it. */
internal class TalksView(context: Context, private val one: Long?, private val look: Look, provider: String, private val open: (Long) -> Unit,
    /** Asks this question first. Without an ID it is about all of them. */
    private val delete: (Long?, String) -> Unit,
    /** Opens the web page of a source. */
    private val visit: (String) -> Unit,
    /** Talks with Halo in this talk, or in a new one. */
    private val goOn: (Long) -> Unit = {},
    /** The user looks for other words. */
    private val find: () -> Unit = {},
    /** The user typed something, in this talk or in a new one. */
    private val write: (String) -> Unit = {}, back: () -> Unit) : LinearLayout(context) {
    private companion object {
        // Someone can have hundreds, and every row is a few views.
        const val STEP = 50
    }

    private val problem = context.text("", 15f).apply {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
    }
    private val content = LinearLayout(context).apply { orientation = VERTICAL }
    private val search = EditText(context).apply {
        hint = context.getString(R.string.search_talks)
        setSingleLine()
        setTextColor(Color.WHITE)
        setHintTextColor(GREY)
        minimumHeight = context.dp(48)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(text: Editable) = find()
        })
    }
    private val draft = EditText(context).apply {
        id = View.generateViewId()
        hint = context.getString(R.string.write_to_halo)
        maxLines = 6
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setTextColor(Color.WHITE)
        setHintTextColor(GREY)
        minimumHeight = context.dp(48)
    }
    // Without keeping talks, the answer would have no place.
    private val writing = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(draft, MATCH_PARENT, WRAP_CONTENT)
        addView(context.pill(context.getString(R.string.send), false) { draft.text.toString().trim().takeIf(String::isNotEmpty)?.let(write) }, MATCH_PARENT, WRAP_CONTENT)
        visibility = if (look.keepTalks) VISIBLE else GONE
    }
    /** It is sent, so the field is free for the next one. */
    fun written() = draft.text.clear()
    private val answering = context.text(context.getString(R.string.halo_answers), 15f, GREY).apply {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
        visibility = GONE
    }

    /** What the user looks for in the list. */
    val query get() = search.text.toString().trim()

    init {
        head(back)
        addView(context.text(if (one == null) context.getString(R.string.talks) else date(one), 28f).apply {
            isAccessibilityHeading = true
            setPadding(context.dp(8), context.dp(4), context.dp(8), 0)
        })
        if (one == null) {
            addView(context.text(context.getString(R.string.talks_help, provider), 15f, GREY).apply { setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(20)) })
            val kept = context.text("", 14f, GREY).apply {
                accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
                setPadding(context.dp(8), context.dp(10), context.dp(8), 0)
            }
            val value = context.text("", 15f, GREY)
            fun update() {
                value.text = context.getString(if (look.keepTalks) R.string.on else R.string.off)
                kept.text = context.getString(if (look.keepTalks) R.string.talks_on else R.string.talks_off)
            }
            addView(card().apply {
                addView(row(context.text(context.getString(R.string.keep_talks), 17f), value, { look.keepTalks }) {
                    look.keepTalks = !look.keepTalks
                    writing.visibility = if (look.keepTalks) VISIBLE else GONE
                    update()
                }, MATCH_PARENT, WRAP_CONTENT)
            }, MATCH_PARENT, WRAP_CONTENT)
            addView(kept)
            update()
            addView(context.pill(context.getString(R.string.new_talk), true) { goOn(SkydiveForeground.NEW) }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(20) })
            addView(writing, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
            addView(search, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
        }
        addView(problem)
        addView(content, MATCH_PARENT, WRAP_CONTENT)
        if (one != null) {
            addView(answering)
            addView(writing, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
        }
    }

    /** Says that something went wrong. What is shown stays. */
    fun problem(words: Int) { problem.text = context.getString(words) }

    fun list(all: List<Talks.Head>) {
        content.removeAllViews()
        if (all.isEmpty()) {
            content.addView(words(if (query.isEmpty()) R.string.no_talks else R.string.no_talks_found))
            return
        }
        val card = card()
        content.addView(card, MATCH_PARENT, WRAP_CONTENT)
        fill(card, all, R.string.older_talks) { talk ->
            row(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(context.text(date(talk.last), 14f, GREY))
                addView(context.text(talk.first.ifEmpty { context.getString(R.string.talk_unreadable) }, 17f).apply {
                    maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                }, MATCH_PARENT, WRAP_CONTENT)
            }) { open(talk.id) }
        }
        // Below a search it could look like deleting only what was found.
        if (query.isEmpty()) button(context.pill(context.getString(R.string.delete_talks), false) { delete(null, context.getString(R.string.delete_talks_help)) })
    }

    /** [works]: Halo still works on something of it. */
    fun talk(talk: Talks.Kept, works: Boolean = false) {
        content.removeAllViews()
        answering.visibility = if (works) VISIBLE else GONE
        val lines = LinearLayout(context).apply { orientation = VERTICAL }
        content.addView(lines, MATCH_PARENT, WRAP_CONTENT)
        if (talk.lines.isEmpty()) lines.addView(words(R.string.talk_unreadable))
        else content.addView(context.pill(context.getString(R.string.continue_talk), true) { goOn(talk.id) }, 0, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(16) })
        fill(lines, talk.lines, R.string.more_of_talk, ::line)
        // Hebrew words must not turn the sentence around them.
        val first = BidiFormatter.getInstance().unicodeWrap(talk.first).orEmpty()
        button(context.pill(context.getString(R.string.delete_this_talk), false) { delete(talk.id, context.getString(R.string.delete_talk, date(talk.id)) + if (first.isEmpty()) "" else "\n\n$first") }.apply {
            contentDescription = context.getString(R.string.delete_talk_button, date(talk.id), first)
        })
    }

    /** One thing that was said. Each text has its own direction, so Hebrew and English can follow each other. */
    private fun line(line: Talks.Line) = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(context.dp(8), context.dp(10), context.dp(8), context.dp(10))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            // Who said it and what are read together.
            isScreenReaderFocusable = true
            addView(context.text("${context.getString(if (line.you) R.string.you else R.string.app_name)} · ${DateUtils.formatDateTime(context, line.at, DateUtils.FORMAT_SHOW_TIME)}", 14f,
                if (line.you) GREY else context.getColor(R.color.halo_violet)))
            addView(context.text(line.text, 17f), MATCH_PARENT, WRAP_CONTENT)
        }, MATCH_PARENT, WRAP_CONTENT)
        for (source in line.sources) {
            val site = Talks.site(source.url)
            val title = source.title.trim().ifEmpty { site ?: source.url }
            // Anything but a web page is only text.
            if (site == null) addView(context.text(title, 15f, GREY).apply { setPadding(0, context.dp(8), 0, 0) }, MATCH_PARENT, WRAP_CONTENT)
            else addView(card().apply {
                addView(row(LinearLayout(context).apply {
                    orientation = VERTICAL
                    addView(context.text(title, 15f), MATCH_PARENT, WRAP_CONTENT)
                    addView(context.text(site, 14f, GREY))
                }) { visit(source.url) }.apply { contentDescription = context.getString(R.string.open_source, title, site) }, MATCH_PARENT, WRAP_CONTENT)
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(8) })
        }
    }

    /** Adds the first of [all] to [into], and a button for more. */
    private fun <T> fill(into: LinearLayout, all: List<T>, more: Int, view: (T) -> View) {
        for (each in all.take(STEP)) into.addView(view(each), MATCH_PARENT, WRAP_CONTENT)
        val rest = all.drop(STEP)
        if (rest.isNotEmpty()) {
            lateinit var next: View
            next = row(context.text(context.getString(more), 17f)) {
                val at = into.indexOfChild(next)
                into.removeView(next)
                fill(into, rest, more, view)
                // The button had the focus of a screen reader, and it is gone.
                into.getChildAt(at).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
            }
            into.addView(next, MATCH_PARENT, WRAP_CONTENT)
        }
    }

    private fun date(at: Long) = DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME)
    private fun words(text: Int) = context.text(context.getString(text), 15f, GREY).apply { setPadding(context.dp(8), context.dp(8), context.dp(8), 0) }
    private fun button(view: View) = content.addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(24) })
    private fun card() = LinearLayout(context).apply {
        orientation = VERTICAL
        background = context.box(0xff1b1b20.toInt(), 20)
        clipToOutline = true
    }

    private fun row(what: View, value: View? = null, on: (() -> Boolean)? = null, tap: () -> Unit) = object : LinearLayout(context) {
        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = (if (on == null) Button::class.java else Switch::class.java).name
            info.isCheckable = on != null
            info.isChecked = on?.invoke() == true
        }
    }.apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(60)
        setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
        filterTouchesWhenObscured = true
        addView(what, LayoutParams(0, WRAP_CONTENT, 1f))
        value?.let { addView(it, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = context.dp(12) }) }
        setOnClickListener { tap() }
    }
}
