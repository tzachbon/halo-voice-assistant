package inc.`fun`.joyride.art

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import inc.`fun`.joyride.R
import inc.`fun`.joyride.skydive.*

/** Halo's own settings, shown over any app during a session and in a dialog on Home. Each tap applies at once. */
internal class SettingsPanel(context: Context, done: () -> Unit) : LinearLayout(context) {
    private val look = Look(context)
    private val marks = mutableListOf<() -> Unit>()

    init {
        orientation = VERTICAL
        layoutDirection = LAYOUT_DIRECTION_LTR // The panel is in English.
        setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(16))
        background = GradientDrawable().apply {
            setColor(0xff1b1b20.toInt())
            cornerRadius = context.dp(28).toFloat()
            setStroke(context.dp(1), 0x33ffffff)
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(words(R.string.settings, 20f).apply { isAccessibilityHeading = true }, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(Button(context).apply {
                setText(R.string.done)
                isAllCaps = false
                textSize = 16f
                background = null
                stateListAnimator = null
                setTextColor(context.getColor(R.color.halo_violet))
                minimumHeight = context.dp(48)
                setOnClickListener { done() }
            }, WRAP_CONTENT, WRAP_CONTENT)
        }, MATCH_PARENT, WRAP_CONTENT)
        heading(R.string.setting_pointer)
        for (row in Pointer.entries.chunked(4)) row(row, 4, { look.pointer }) { look.pointer = it }
        heading(R.string.setting_glow)
        row(Glow.entries, 3, { look.glow }) { look.glow = it }
        heading(R.string.setting_speed)
        row(Speed.entries, 3, { look.speed }) { look.speed = it }
        addView(words(R.string.settings_hint, 14f, 0xffb4b4ba.toInt()), LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(14)
        })
        look.watch(this) { marks.forEach { it() } }
    }

    private fun words(text: Int, size: Float, color: Int = Color.WHITE) = TextView(context).apply {
        setText(text)
        textSize = size
        setTextColor(color)
        typeface = Typeface.create(Typeface.DEFAULT, 500, false)
    }

    private fun heading(text: Int) = addView(words(text, 14f, 0xffb4b4ba.toInt()).apply { isAccessibilityHeading = true },
        LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })

    private fun <E : Enum<E>> row(options: List<E>, columns: Int, now: () -> E, choose: (E) -> Unit) {
        val row = LinearLayout(context).apply { weightSum = columns.toFloat() }
        for (option in options) row.addView(choice(option, now, choose), LayoutParams(0, WRAP_CONTENT, 1f).apply {
            setMargins(context.dp(3), context.dp(6), context.dp(3), 0)
        })
        addView(row, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun <E : Enum<E>> choice(option: E, now: () -> E, choose: (E) -> Unit) = object : LinearLayout(context) {
        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = "android.widget.RadioButton"
            info.isCheckable = true
            info.isChecked = isSelected
        }
    }.apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        minimumHeight = context.dp(48)
        setPadding(0, context.dp(8), 0, context.dp(8))
        contentDescription = option.label
        val shape = GradientDrawable().apply { cornerRadius = context.dp(14).toFloat() }
        background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), shape, null)
        if (option is Pointer) addView(ImageView(context).apply { setImageResource(option.art) }, context.dp(44), context.dp(44))
        val name = TextView(context).apply {
            text = option.label
            textSize = if (option is Pointer) 13f else 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(name, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (option is Pointer) topMargin = context.dp(4) })
        setOnClickListener { choose(option) }
        marks.add {
            val chosen = now() == option
            isSelected = chosen
            shape.setColor(if (chosen) 0x40a98bff else 0x14ffffff)
            shape.setStroke(context.dp(2), if (chosen) context.getColor(R.color.halo_violet) else Color.TRANSPARENT)
            name.typeface = Typeface.create(Typeface.DEFAULT, if (chosen) 700 else 400, false)
        }
    }
}
