package inc.`fun`.joyride.art

import android.content.Context
import android.text.BidiFormatter
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import inc.`fun`.joyride.R
import inc.`fun`.joyride.Talks
import inc.`fun`.joyride.skydive.Look

/** The talks that Halo kept: the list of all, or the [one] with this ID. It is empty until [list] or [talk] fills it. */
internal class TalksView(context: Context, private val one: Long?, private val look: Look, provider: String, private val open: (Long) -> Unit,
    /** Asks this question first. Without an ID it is about all of them. */
    private val delete: (Long?, String) -> Unit,
    /** Opens the web page of a source. */
    private val visit: (String) -> Unit, back: () -> Unit) : LinearLayout(context) {
    private companion object {
        // Someone can have hundreds, and every row is a few views.
        const val STEP = 50
    }

    private val problem = context.text("", 15f).apply {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
    }
    private val content = LinearLayout(context).apply { orientation = VERTICAL }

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
                    update()
                }, MATCH_PARENT, WRAP_CONTENT)
            }, MATCH_PARENT, WRAP_CONTENT)
            addView(kept)
            update()
        }
        addView(problem)
        addView(content, MATCH_PARENT, WRAP_CONTENT)
    }

    /** Says that something went wrong. What is shown stays. */
    fun problem(words: Int) { problem.text = context.getString(words) }

    fun list(all: List<Talks.Head>) {
        content.removeAllViews()
        if (all.isEmpty()) {
            content.addView(words(R.string.no_talks))
            return
        }
        val card = card()
        content.addView(card, MATCH_PARENT, WRAP_CONTENT)
        fill(card, all, R.string.older_talks) { talk ->
            row(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(context.text(date(talk.id), 14f, GREY))
                addView(context.text(talk.first.ifEmpty { context.getString(R.string.talk_unreadable) }, 17f).apply {
                    maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                }, MATCH_PARENT, WRAP_CONTENT)
            }) { open(talk.id) }
        }
        button(context.pill(context.getString(R.string.delete_talks), false) { delete(null, context.getString(R.string.delete_talks_help)) })
    }

    fun talk(talk: Talks.Kept) {
        content.removeAllViews()
        val lines = LinearLayout(context).apply { orientation = VERTICAL }
        content.addView(lines, MATCH_PARENT, WRAP_CONTENT)
        if (talk.lines.isEmpty()) lines.addView(words(R.string.talk_unreadable))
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
