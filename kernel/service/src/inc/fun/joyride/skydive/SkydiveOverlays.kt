package inc.`fun`.joyride.skydive

import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.view.WindowManager.LayoutParams.*
import android.widget.*
import inc.`fun`.joyride.R
import inc.`fun`.joyride.art.ApprovalCard
import inc.`fun`.joyride.art.SettingsPanel
import inc.`fun`.joyride.art.Spotlight
import org.json.JSONObject
import kotlin.math.roundToInt

/** The cursor, ink and messages never intercept user touches. */
internal class SkydiveOverlays(private val ax: SkydiveWindows, announcementMs: Long,
    /** Runs when the user closes the settings panel by touch. */
    private val closed: () -> Unit = {},
    /** Runs when the user taps the close button. */
    private val stop: () -> Unit = {}) : AutoCloseable {
    private val wm = ax.getSystemService(WindowManager::class.java)!!
    private fun dp(v: Int) = (v * ax.resources.displayMetrics.density).roundToInt()
    private fun layout(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(w, h, TYPE_ACCESSIBILITY_OVERLAY,
        FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN or flags, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
    private val topInset = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
        WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
    private val banner = SkydiveAnnouncement(ax, announcementMs)
    private val aura = AuraView(ax).apply { state = Aura.CONNECTING }
    private val ink = SkydiveInk(ax)
    private val pointer = SkydivePointer(ax)
    private val spotlight = Spotlight(ax)
    private val layer = FrameLayout(ax).apply {
        clipChildren = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(spotlight, MATCH_PARENT, MATCH_PARENT)
        addView(aura, MATCH_PARENT, MATCH_PARENT)
        addView(ink, MATCH_PARENT, MATCH_PARENT)
        addView(pointer, MATCH_PARENT, MATCH_PARENT)
        addView(banner, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { setMargins(dp(16), topInset + dp(8), dp(16), dp(48)) })
    }
    init {
        pointer.connecting()
        wm.addView(layer, layout(MATCH_PARENT, MATCH_PARENT, FLAG_NOT_TOUCHABLE or FLAG_KEEP_SCREEN_ON))
        val look = Look(ax)
        // Posted, because this first runs while Android is still adding the layer.
        look.watch(layer) { layer.post { tab(look.closeButton == CloseButton.ON && layer.isAttachedToWindow) } }
    }

    private var tab: View? = null

    /** A small × at the edge. It works also when Halo cannot hear the user. */
    private fun tab(wanted: Boolean) {
        if (wanted == (tab != null)) return
        if (!wanted) {
            wm.removeViewImmediate(tab)
            tab = null
            return
        }
        tab = ImageButton(ax).apply {
            setImageResource(R.drawable.close)
            contentDescription = ax.getString(R.string.stop_session)
            stateListAnimator = null
            alpha = .72f
            val round = dp(26).toFloat()
            background = GradientDrawable().apply {
                setColor(0xff101014.toInt())
                setStroke(maxOf(1, dp(1)), 0x66ffffff)
                cornerRadii = floatArrayOf(round, round, 0f, 0f, 0f, 0f, round, round)
            }
            setOnClickListener { stop() }
        }.also { view ->
            wm.addView(view, layout(dp(32), dp(52), 0).apply {
                gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
                // Beside a camera hole or the navigation buttons, not under them.
                setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                title = "Halo close button"
            })
        }
    }

    private fun View.holds(x: Float, y: Float): Boolean {
        val at = IntArray(2).also(::getLocationOnScreen)
        return Rect(at[0], at[1], at[0] + width, at[1] + height).contains(x.roundToInt(), y.roundToInt())
    }

    /** Whether a touch that starts here would press the close button or the card. Only the user may do that. Android rounds a touch too. */
    fun covers(x: Float, y: Float) = listOfNotNull(tab, asked).any { it.holds(x, y) }

    /** Whether a touch here goes to Halo's settings panel. */
    fun panel(x: Float, y: Float) = settings?.holds(x, y) == true

    private var asked: ApprovalCard? = null
    /** Says how the open card can be answered now. */
    fun hint(text: String) { asked?.hint(text) }

    /** Shows [card] in place of the last one, or none. */
    fun ask(card: Card?, language: String, hint: Line, mine: () -> Boolean, answer: (Boolean) -> Unit) {
        asked?.let(wm::removeViewImmediate)
        asked = null
        spotlight.show(card != null, card?.spot)
        if (card == null) return
        pointer.dismissGreeting()
        banner.dismiss()
        val metrics = wm.currentWindowMetrics
        val safe = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val room = metrics.bounds.width() - safe.left - safe.right - dp(24)
        // Never over the button it asks about.
        val above = card.spot != null && card.spot.centerY() > metrics.bounds.height() / 2
        asked = ApprovalCard(ContextThemeWrapper(ax, R.style.App), card, language, hint, mine, answer).also { view ->
            wm.addView(view, layout(minOf(room, dp(400)), WRAP_CONTENT, 0).apply {
                gravity = (if (above) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
                y = (if (above) safe.top else safe.bottom) + dp(12)
                title = "Halo question"
            })
        }
    }

    fun connected(greeting: String?, stay: Boolean = false) {
        if (greeting != null) pointer.greet(greeting, stay) else pointer.finishConnecting()
    }

    fun show(state: Aura) { aura.state = state }
    fun hear(bands: DoubleArray) {
        aura.hear(bands)
        pointer.hear(bands.average().toFloat())
    }
    fun work() = aura.work()
    fun working(on: Boolean) { aura.busy = on }

    fun dismissGreeting() = pointer.dismissGreeting()

    fun announce(value: String) = banner.show(value).also { if (it) pointer.dismissGreeting() }

    fun unmark() = ink.clear()

    fun draw(params: JSONObject, width: Int, height: Int): Boolean {
        if (!layer.isAttachedToWindow) return false
        if (params.optBoolean("clear")) {
            ink.clear()
            banner.dismiss()
            return true
        }
        return ink.add(params, width, height).also { if (it) pointer.dismissGreeting() }
    }

    // The only part that takes touches. It never takes focus, so the app below stays in use.
    private var settings: View? = null

    /** True when the panel appeared or went away. */
    fun settings(open: Boolean): Boolean {
        if (open == (settings != null)) return false
        if (!open) {
            wm.removeViewImmediate(settings)
            settings = null
            return true
        }
        pointer.dismissGreeting()
        val metrics = wm.currentWindowMetrics
        val safe = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val room = metrics.bounds.width() - safe.left - safe.right - dp(24)
        settings = ScrollView(ax).apply {
            addView(SettingsPanel(ContextThemeWrapper(ax, R.style.App)) {
                settings(false)
                closed()
            })
        }.also { view ->
            wm.addView(view, layout(minOf(room, dp(400)), WRAP_CONTENT, 0).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = safe.bottom + dp(12)
                title = "Halo settings"
            })
        }
        return true
    }

    fun point(x: Float, y: Float, press: Boolean, travelMs: Long = 100) {
        pointer.point(x, y, press, travelMs)
    }

    fun targetChanged(available: Boolean) {
        ink.clear()
        pointer.targetChanged(available)
        banner.dismiss()
    }

    fun showEndPill(message: String): Boolean {
        if (SkydiveWindows.instance !== ax || layer.parent == null ||
            ax.getSystemService(android.app.KeyguardManager::class.java)!!.isKeyguardLocked ||
            !ax.getSystemService(android.os.PowerManager::class.java)!!.isInteractive) return false
        close()
        val icon = ax.getDrawable(Look(ax).pointer.art)!!.apply { setBounds(0, 0, dp(18), dp(18)) }
        val notice = TextView(ax).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            background = GradientDrawable().apply {
                setColor(0xff101014.toInt())
                cornerRadius = dp(32).toFloat()
                setStroke(maxOf(1, dp(1) - 1), 0x55ffffff)
            }
            text = message
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(7)
            setPadding(dp(17), dp(8), dp(17), dp(8))
            minimumHeight = dp(36)
        }
        wm.addView(notice, layout(WRAP_CONTENT, WRAP_CONTENT, FLAG_NOT_TOUCHABLE).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = topInset + dp(6)
            title = "Halo session end"
        })
        ax.keepEndPill(notice, 5_000L)
        return true
    }

    override fun close() {
        settings(false)
        asked?.let(wm::removeViewImmediate)
        asked = null
        tab(false)
        targetChanged(false)
        if (layer.parent != null) wm.removeViewImmediate(layer)
    }
}
