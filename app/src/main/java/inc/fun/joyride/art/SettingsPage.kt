package inc.`fun`.joyride.art

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import inc.`fun`.joyride.R

/** One row. Only the user may use a [personal] one, so it is locked while Halo can tap the screen. Without a [tap] it only says something. */
internal class Setting(val title: Int, val value: () -> String = { "" }, val personal: Boolean = false,
    val shown: () -> Boolean = { true }, val tap: (() -> Unit)? = null)

/** Everything the user can change, in one list of large rows. */
internal class SettingsPage(context: Context, version: String, val groups: List<Pair<Int, List<Setting>>>, private val live: () -> Boolean,
    private val locked: () -> Unit, back: () -> Unit) : LinearLayout(context) {
    private val updates = mutableListOf<() -> Unit>()

    init {
        orientation = VERTICAL
        setPadding(context.dp(16), context.dp(4), context.dp(16), context.dp(24))
        addView(ImageButton(context).apply {
            setImageResource(R.drawable.back)
            contentDescription = context.getString(R.string.back)
            background = null
            setOnClickListener { back() }
        }, context.dp(48), context.dp(48))
        addView(words(context.getString(R.string.settings), 28f).apply {
            isAccessibilityHeading = true
            setPadding(context.dp(8), context.dp(4), context.dp(8), 0)
        })
        for ((title, settings) in groups) group(title, settings)
        addView(words(context.getString(R.string.version, version), 14f, GREY).apply { gravity = Gravity.CENTER },
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(28) })
        addView(words(context.getText(R.string.home_credit), 14f, GREY).apply {
            gravity = Gravity.CENTER
            setLinkTextColor(Color.WHITE)
            movementMethod = LinkMovementMethod.getInstance()
        }, MATCH_PARENT, WRAP_CONTENT)
        update()
    }

    /** Shows the current values. Rows stay in place, so nothing moves under a finger. */
    fun update() = updates.forEach { it() }

    private fun words(text: CharSequence, size: Float, color: Int = Color.WHITE) = TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        typeface = Typeface.create(Typeface.DEFAULT, 500, false)
    }

    private fun group(title: Int, settings: List<Setting>) {
        val heading = words(context.getString(title), 14f, context.getColor(R.color.halo_violet)).apply {
            isAccessibilityHeading = true
            setPadding(context.dp(8), context.dp(24), context.dp(8), context.dp(8))
        }
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            clipToOutline = true
            background = GradientDrawable().apply {
                setColor(0xff1b1b20.toInt())
                cornerRadius = context.dp(20).toFloat()
            }
            showDividers = SHOW_DIVIDER_MIDDLE
            dividerDrawable = GradientDrawable().apply {
                setSize(0, maxOf(1, context.dp(1)))
                setColor(0x1fffffff)
            }
        }
        settings.forEach { card.addView(row(it), MATCH_PARENT, WRAP_CONTENT) }
        addView(heading)
        addView(card, MATCH_PARENT, WRAP_CONTENT)
        updates.add {
            val any = if (settings.any { it.shown() }) VISIBLE else GONE
            heading.visibility = any
            card.visibility = any
        }
    }

    private fun row(setting: Setting) = object : LinearLayout(context) {
        /** Halo can press a row and the session can end before the release, which would no longer look like Halo's. */
        var pressedLive = false
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) pressedLive = live()
            return super.dispatchTouchEvent(event)
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            if (setting.tap != null) info.className = Button::class.java.name
        }
    }.apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(60)
        setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
        if (setting.tap == null) {
            addView(words(context.getString(setting.title), 15f, GREY), MATCH_PARENT, WRAP_CONTENT)
            return@apply
        }
        background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), null, GradientDrawable().apply { setColor(Color.WHITE) })
        filterTouchesWhenObscured = true
        val value = words("", 15f, GREY).apply { gravity = Gravity.END }
        addView(words(context.getString(setting.title), 17f), LayoutParams(0, WRAP_CONTENT, 3f))
        addView(value, LayoutParams(0, WRAP_CONTENT, 2f).apply { marginStart = context.dp(12) })
        setOnClickListener {
            if (setting.personal && (live() || pressedLive)) locked() else setting.tap()
            pressedLive = false
        }
        updates.add {
            visibility = if (setting.shown()) VISIBLE else GONE
            val now = setting.value()
            if (value.text.toString() != now) value.text = now
            alpha = if (setting.personal && live()) .45f else 1f
        }
    }

    private companion object { const val GREY = 0xffb4b4ba.toInt() }
}
