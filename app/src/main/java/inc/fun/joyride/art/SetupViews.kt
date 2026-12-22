// Adapted for Skydroid from nOS setup. Copyright 2026 Fun Limited Liability Company.
// SPDX-License-Identifier: Apache-2.0
package inc.`fun`.joyride.art

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.text.LineBreaker
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.OvershootInterpolator
import android.widget.*
import inc.`fun`.joyride.AccessGuide
import inc.`fun`.joyride.R
import inc.`fun`.joyride.skydive.Aura
import inc.`fun`.joyride.skydive.AuraView
import inc.`fun`.joyride.skydive.Look
import kotlin.math.roundToInt

internal fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
private val ink = 0xffe6e6e6.toInt()
private val muted = 0xffa1a1a6.toInt()

// MainActivity already accounts for the system bars and display cutout.
private fun View.setPagePadding(top: Int = 0) {
    val side = context.dp(30)
    setPadding(side, top, side, context.dp(24))
}

private fun Context.label(words: CharSequence, size: Int = 15, color: Int = muted, weight: Int = 500) =
    TextView(this).apply {
        text = words
        textSize = size.toFloat()
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextColor(color)
        setLineSpacing(dp(2).toFloat(), 1f)
        typeface = Typeface.create(Typeface.DEFAULT, weight, false)
        breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
    }

private fun Context.title(words: CharSequence) = label(words, 24, ink).apply {
    letterSpacing = -.008f
    isAccessibilityHeading = true
    minimumHeight = lineHeight
}

private fun Context.pill(words: String, primary: Boolean = true, tap: () -> Unit) =
    object : Button(this) {
        override fun setPressed(pressed: Boolean) {
            super.setPressed(pressed)
            val scale = if (pressed) .97f else 1f
            animate().scaleX(scale).scaleY(scale).alpha(if (pressed) .85f else 1f)
                .setInterpolator(if (pressed) null else OvershootInterpolator())
                .setDuration(if (pressed) 80 else 200).start()
        }
    }.apply {
        text = words
        isAllCaps = false
        textSize = 17f
        letterSpacing = 0f
        includeFontPadding = false
        gravity = Gravity.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        minimumHeight = dp(60)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        filterTouchesWhenObscured = true
        stateListAnimator = null
        setTextColor(if (primary) Color.BLACK else ink)
        background = GradientDrawable().apply {
            cornerRadius = dp(100).toFloat()
            setColor(if (primary) Color.WHITE else 0xff262626.toInt())
        }
        setOnClickListener { tap() }
    }

private fun Context.orb() = AuraView(this, circle = true)

internal class WelcomeView(context: Context, name: String, next: () -> Unit) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        setPagePadding()
        addView(FrameLayout(context).apply {
            addView(context.orb(), FrameLayout.LayoutParams(context.dp(240), context.dp(240), Gravity.CENTER))
        }, LayoutParams(MATCH_PARENT, context.dp(240), 1f))
        val title = if (name.isEmpty()) context.getString(R.string.welcome_title_no_name) else context.getString(R.string.welcome_title, name)
        addView(context.title(title), MATCH_PARENT, WRAP_CONTENT)
        addView(context.label(context.getString(R.string.welcome_detail), 17), LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(16)
            bottomMargin = context.dp(40)
        })
        addView(context.pill("Next", tap = next), MATCH_PARENT, WRAP_CONTENT)
    }
}

/** The two account and access steps share a title, a picture and a footer. */
internal class SetupView(
    context: Context, access: Boolean, back: () -> Unit, private val primary: () -> Unit, skip: () -> Unit
) : LinearLayout(context) {
    private val heading = context.title("")
    private val detail = context.label("").apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val steps = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
    }
    private val action = context.pill("", tap = primary)
    private val later = context.pill("Skip for now", false, skip)
    private val center: FrameLayout

    init {
        orientation = VERTICAL
        setPagePadding(top = context.dp(4))
        addView(ImageButton(context).apply {
            setImageResource(R.drawable.back)
            contentDescription = "Back"
            background = null
            setOnClickListener { back() }
        }, LayoutParams(context.dp(48), context.dp(48)).apply { marginStart = -context.dp(18) })
        addView(heading, MATCH_PARENT, WRAP_CONTENT)
        center = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                if (getChildAt(0) !is AuraView) return
                val side = minOf(context.dp(if (access) 344 else 280), measuredWidth, measuredHeight)
                val exact = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
                getChildAt(0).measure(exact, exact)
            }
        }
        center.addView(context.orb(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        addView(center, LayoutParams(MATCH_PARENT, context.dp(180), 1f))
        addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(20) })
        addView(steps, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(20) })
        addView(action, MATCH_PARENT, WRAP_CONTENT)
        addView(later, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
    }

    fun showAccessHelp(retrying: Boolean, appInfo: () -> Unit, guide: () -> Unit,
                       profile: AccessGuide = AccessGuide.ANDROID) {
        detail.setTextColor(ink)
        detail.textSize = 17f
        val galaxy = profile != AccessGuide.ANDROID
        val artwork = center.getChildAt(0)
        val controls = context.getString(R.string.controls_name)
        later.background = null
        later.setTextColor(muted)
        later.textSize = 15f
        if (retrying) {
            if (artwork is GalaxyGuideView) {
                center.removeAllViews()
                center.addView(context.orb(),
                    FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
            }
            val retry = if (galaxy) context.getString(R.string.galaxy_retry, controls)
                else TextUtils.expandTemplate(context.getText(R.string.retry_help), controls)
            show(context.getString(if (galaxy) R.string.retry_title else R.string.access_turn_on_title), retry,
                context.getString(R.string.open_accessibility), canSkip = true)
            action.setOnClickListener { primary() }
            later.setText(R.string.still_blocked)
            later.setOnClickListener { guide() }
        } else {
            if (artwork !is GalaxyGuideView) {
                center.removeAllViews()
                center.addView(GalaxyGuideView(context, profile), MATCH_PARENT, MATCH_PARENT)
            }
            show(context.getString(if (galaxy) R.string.access_help_title else R.string.access_allow_title),
                if (galaxy) context.getString(R.string.galaxy_help, controls) else context.getText(R.string.access_help),
                context.getString(R.string.open_app_info), canSkip = true)
            action.setOnClickListener { appInfo() }
            later.setText(if (galaxy) R.string.open_accessibility else R.string.access_step_one)
            later.setOnClickListener { primary() }
        }
        if (!galaxy) showSteps(if (retrying) 4 else 2)
    }

    /** A short silent animation that repeats. Tap it to pause. It stays still when animations are off. */
    fun showClip(clip: Int, description: Int) {
        if (center.getChildAt(0) is ImageView) return
        val picture = ImageDecoder.decodeDrawable(ImageDecoder.createSource(resources, clip))
        center.removeAllViews()
        center.addView(ImageView(context).apply {
            setImageDrawable(picture)
            contentDescription = context.getString(description)
            (picture as? AnimatedImageDrawable)?.let { film ->
                if (ValueAnimator.areAnimatorsEnabled()) film.start()
                setOnClickListener { if (film.isRunning) film.stop() else film.start() }
            }
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { setMargins(0, context.dp(12), 0, context.dp(16)) })
    }

    /** The stock Android steps, counted from 1. [show] hides them again. */
    fun showSteps(current: Int) {
        if (steps.childCount == 0) for (words in resources.getStringArray(R.array.access_steps)) {
            steps.addView(context.label(words).apply { gravity = Gravity.START },
                LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(6) })
        }
        for (i in 0 until steps.childCount) {
            val now = i + 1 == current
            val row = steps.getChildAt(i) as TextView
            row.setTextColor(if (now) ink else muted)
            row.typeface = Typeface.create(Typeface.DEFAULT, if (now) 700 else 400, false)
            row.stateDescription = if (now) context.getString(R.string.access_current_step) else null
        }
        steps.visibility = VISIBLE
    }

    fun show(title: String, body: CharSequence, button: String, canSkip: Boolean = false, busy: Boolean = false) {
        heading.text = title
        detail.text = body
        steps.visibility = GONE
        action.text = button
        action.isEnabled = !busy
        action.alpha = if (busy) .6f else 1f
        later.visibility = if (canSkip) VISIBLE else GONE
    }
}

/** The pointer with a small lock attached. */
private class SkydiveAccessView(context: Context, switch: () -> Unit) :
    LinearLayout(context) {
    private val title = context.title("")
    private val detail = context.label("").apply {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setLinkTextColor(0xffa98bff.toInt())
        movementMethod = LinkMovementMethod.getInstance()
    }
    private val action = context.pill(context.getString(R.string.switch_account), tap = switch)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(context.dp(30), 0, context.dp(30), 0)
        val side = context.dp(204)
        addView(AccessArt(context), side, side)
        addView(title, MATCH_PARENT, WRAP_CONTENT)
        addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(10) })
        addView(action, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = context.dp(24)
            action.setPadding(context.dp(28), context.dp(12), context.dp(28), context.dp(12))
        })
    }

    fun show(signing: Boolean, finishing: Boolean, canResume: Boolean, error: String?) {
        title.setText(if (signing) R.string.switch_account else R.string.skydive_access_title)
        detail.text = when {
            signing && !finishing -> "Finish sign-in in your browser, then return here."
            signing || !error.isNullOrEmpty() -> error
            else -> context.getText(R.string.skydive_access_detail)
        }
        detail.visibility = if (detail.text.isEmpty()) GONE else VISIBLE
        action.text = when {
            finishing -> "Finishing sign-in…"
            !signing -> context.getString(R.string.switch_account)
            canResume -> "Continue sign-in"
            else -> "Opening sign-in…"
        }
        action.isEnabled = !signing || canResume
        action.alpha = if (action.isEnabled) 1f else .6f
    }
}

private class AccessArt(context: Context) : View(context) {
    private val pointer = requireNotNull(context.getDrawable(Look(context).pointer.art)).apply { setBounds(53, 61, 175, 183) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = RadialGradient(120f, 120f, 120f, 0x667d4dff, Color.TRANSPARENT, Shader.TileMode.CLAMP)

    override fun onDraw(canvas: Canvas) = with(canvas) {
        save()
        scale(this@AccessArt.width / 240f, this@AccessArt.height / 240f)
        paint.style = Paint.Style.FILL
        paint.shader = glow
        drawCircle(120f, 120f, 120f, paint)
        paint.shader = null
        save()
        rotate(-9f, 114f, 122f)
        pointer.draw(this)
        restore()
        paint.color = 0xff7d4dff.toInt()
        drawCircle(159f, 153f, 25f, paint)
        paint.color = Color.WHITE
        drawRoundRect(149f, 150f, 169f, 165f, 4f, 4f, paint)
        paint.strokeWidth = 3.6f
        paint.style = Paint.Style.STROKE
        drawRoundRect(153f, 141f, 165f, 158f, 6f, 6f, paint)
        restore()
    }
}

internal class HomeView(context: Context, start: () -> Unit, options: (View) -> Unit) :
    FrameLayout(context) {
    private val art = context.orb()
    private val control = FrameLayout(context)
    private var access: SkydiveAccessView? = null
    private val footer = LinearLayout(context)
    private val status = context.label("").apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val menu = ImageButton(context).apply {
        setImageResource(R.drawable.more)
        setBackgroundResource(R.drawable.more_background)
        contentDescription = context.getString(R.string.more_options)
        filterTouchesWhenObscured = true
        setOnClickListener { options(it) }
    }
    private val button = object : Button(context) {
        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            if (isLongClickable) info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                AccessibilityNodeInfo.ACTION_LONG_CLICK, context.getString(R.string.more_options)))
        }

        override fun setPressed(pressed: Boolean) {
            super.setPressed(pressed)
            val scale = if (pressed) .94f else 1f
            (parent as? View)?.animate()?.scaleX(scale)?.scaleY(scale)
                ?.setInterpolator(if (pressed) null else OvershootInterpolator())
                ?.setDuration(if (pressed) 80 else 240)?.start()
        }
    }.apply {
        background = null
        isAllCaps = false
        letterSpacing = -.02f
        includeFontPadding = false
        stateListAnimator = null
        setTextColor(Color.WHITE)
        textSize = 23f
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        gravity = Gravity.CENTER
        filterTouchesWhenObscured = true
        setOnClickListener { start() }
        setOnLongClickListener { options(menu); true }
    }

    init {
        val size = context.dp(264)
        addView(menu, LayoutParams(context.dp(48), context.dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = context.dp(8)
            marginEnd = context.dp(14)
        })
        control.addView(art, MATCH_PARENT, MATCH_PARENT)
        control.addView(button, MATCH_PARENT, MATCH_PARENT)
        addView(control, LayoutParams(size, size, Gravity.CENTER))
        status.setPadding(context.dp(20), 0, context.dp(20), 0)
        addView(status, MATCH_PARENT, WRAP_CONTENT)
        footer.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPagePadding()
            addView(context.label(context.getText(R.string.home_credit), size = 14).apply {
                // Match the bottom baseline of the standard setup captions.
                setLastBaselineToBottomHeight(status.paint.fontMetricsInt.descent)
                setLinkTextColor(ink)
                movementMethod = LinkMovementMethod.getInstance()
            })
        }
        addView(footer, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
    }

    // Keep the button centered unless the footer or a multi-line error would overlap it.
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        val required = (access?.measuredHeight ?: control.measuredHeight) +
            (if (access == null) status.measuredHeight else 0) + footer.measuredHeight + context.dp(96)
        if (measuredHeight < required) super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(required, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        access?.let {
            // Center the visible artwork and controls between the menu and footer.
            // The top 52dp of the illustration is just the glow.
            val top = (menu.bottom + footer.top - it.height - context.dp(52)) / 2
            it.offsetTopAndBottom(top - it.top)
            return
        }
        val room = footer.top - status.measuredHeight - context.dp(32)
        control.offsetTopAndBottom(minOf(0, room - control.bottom))
        status.offsetTopAndBottom(control.bottom + context.dp(16) - status.top)
    }

    fun showAccount(signing: Boolean, finishing: Boolean, canResume: Boolean, error: String?, switch: () -> Unit) {
        control.visibility = GONE
        status.visibility = GONE
        menu.visibility = if (signing) INVISIBLE else VISIBLE
        val panel = access ?: SkydiveAccessView(context, switch).also {
            access = it
            addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
        }
        panel.show(signing, finishing, canResume, error)
    }

    fun show(live: Boolean, pending: Boolean, message: String, addWidget: (() -> Unit)? = null) {
        access?.let {
            removeView(it)
            access = null
            control.visibility = VISIBLE
        }
        art.state = if (live) Aura.LISTENING else Aura.IDLE
        button.text = if (live) "Stop" else "Start"
        button.contentDescription = context.getString(if (live) R.string.stop_session else R.string.start_voice)
        button.isEnabled = live || !pending
        button.isLongClickable = !live && !pending
        menu.visibility = if (pending) INVISIBLE else VISIBLE
        if (addWidget != null && !live && !pending && message.isEmpty()) {
            status.setText(R.string.add_widget)
            status.setTextColor(0xffa98bff.toInt())
            status.minimumHeight = context.dp(48)
            status.setOnClickListener { addWidget() }
            status.isFocusable = true
            status.visibility = VISIBLE
        } else {
            status.setOnClickListener(null)
            status.isClickable = false
            status.isFocusable = false
            status.minimumHeight = 0
            status.setTextColor(muted)
            status.text = message
            status.visibility = if (message.isEmpty()) GONE else VISIBLE
        }
    }
}
