package inc.`fun`.joyride.art

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import inc.`fun`.joyride.R
import inc.`fun`.joyride.skydive.Card
import inc.`fun`.joyride.skydive.Line
import inc.`fun`.joyride.skydive.Look

/** Asks before something critical. Only the user's own touch counts, so [mine] tells whether a touch can be Halo's. */
internal class ApprovalCard(context: Context, card: Card, language: String, hint: Line, mine: () -> Boolean,
    answer: (Boolean) -> Unit) : LinearLayout(context) {
    // The app itself is only in English, so Android never flips it. This card follows the conversation.
    private val hebrew = language == "he"

    private val since = SystemClock.uptimeMillis()
    private val below: TextView
    fun hint(text: String) { below.text = text }

    init {
        fun Line.shown() = words(language).text
        orientation = VERTICAL
        layoutDirection = LAYOUT_DIRECTION_LTR
        setPadding(context.dp(20), context.dp(18), context.dp(20), context.dp(14))
        background = GradientDrawable().apply {
            setColor(0xff1b1b20.toInt())
            cornerRadius = context.dp(28).toFloat()
            setStroke(context.dp(1), 0x33ffffff)
        }
        accessibilityPaneTitle = card.title.shown()
        addView(words(card.title.shown(), 20f, Color.WHITE).apply {
            isAccessibilityHeading = true
            val icon = context.getDrawable(Look(context).pointer.art)!!.apply { setBounds(0, 0, context.dp(24), context.dp(24)) }
            setCompoundDrawables(icon.takeIf { !hebrew }, null, icon.takeIf { hebrew }, null)
            compoundDrawablePadding = context.dp(10)
        })
        if (card.place.isNotBlank() || card.text.isNotBlank()) addView(Limited(context).apply {
            background = GradientDrawable().apply {
                setColor(0xff2a2a31.toInt())
                cornerRadius = context.dp(16).toFloat()
            }
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
                if (card.place.isNotBlank()) addView(words(card.place, 14f, 0xffb4b4ba.toInt()))
                if (card.text.isNotBlank()) addView(words(card.text, 16f, Color.WHITE))
            })
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(14) })
        addView(LinearLayout(context).apply {
            for (yes in listOf(hebrew, !hebrew)) addView(Button(context).apply {
                text = (if (yes) card.yes else card.no).shown()
                isAllCaps = false
                textSize = 16f
                stateListAnimator = null
                typeface = Typeface.create(Typeface.DEFAULT, 600, false)
                setTextColor(if (yes) 0xff160b33.toInt() else Color.WHITE)
                val shape = GradientDrawable().apply {
                    setColor(if (yes) context.getColor(R.color.halo_violet) else 0xff34343c.toInt())
                    cornerRadius = context.dp(26).toFloat()
                }
                background = RippleDrawable(ColorStateList.valueOf(0x44ffffff), shape, null)
                minimumHeight = context.dp(52)
                setOnClickListener { if (!mine()) answer(yes) }
            }, LayoutParams(0, WRAP_CONTENT, 1f).apply { if (yes != hebrew) leftMargin = context.dp(10) })
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(16) })
        below = words(hint.shown(), 14f, 0xffb4b4ba.toInt()).apply { gravity = Gravity.CENTER }
        addView(below,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(10) })
    }

    /** A touch that began this early was meant for the app, so it is no answer. */
    override fun onInterceptTouchEvent(event: MotionEvent) = event.downTime - since < 400

    private fun words(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = (if (hebrew) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        typeface = Typeface.create(Typeface.DEFAULT, 500, false)
    }

    /** A long message scrolls, so the buttons always stay on the screen. */
    private class Limited(context: Context) : ScrollView(context) {
        override fun onMeasure(width: Int, height: Int) =
            super.onMeasure(width, MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels * 3 / 10, MeasureSpec.AT_MOST))
    }
}

/** Dims the screen around the button that Halo asks about. */
internal class Spotlight(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private var hole = RectF()

    init { visibility = GONE }

    /** [spot] is in screen pixels. */
    fun show(shown: Boolean, spot: Rect?) {
        hole = RectF(spot ?: Rect()).apply { if (!isEmpty) inset(-context.dp(4).toFloat(), -context.dp(4).toFloat()) }
        visibility = if (shown) VISIBLE else GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val saved = canvas.saveLayer(null, null)
        canvas.drawColor(0x80080810.toInt())
        if (!hole.isEmpty) {
            val round = minOf(hole.height() / 2, context.dp(16).toFloat())
            paint.style = Paint.Style.FILL
            paint.xfermode = clear
            canvas.drawRoundRect(hole, round, round, paint)
            paint.xfermode = null
            paint.style = Paint.Style.STROKE
            paint.color = context.getColor(R.color.halo_violet)
            paint.strokeWidth = context.dp(3).toFloat()
            canvas.drawRoundRect(hole, round, round, paint)
        }
        canvas.restoreToCount(saved)
    }
}
