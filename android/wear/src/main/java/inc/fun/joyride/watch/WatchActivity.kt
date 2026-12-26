package inc.`fun`.joyride.watch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SweepGradient
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Halo on the watch: what it does now, what it last said, and its questions. The button and the icon both start a talk at once. */
class WatchActivity : Activity() {
    private lateinit var ring: Ring
    private lateinit var scroll: ScrollView
    private lateinit var all: LinearLayout
    // What the views were made for. They stay as long as this does, so nothing moves under a finger.
    private var made: Any? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ring = Ring(this)
        all = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        // Round, so the first and the last line need room.
        val width = resources.displayMetrics.widthPixels
        all.setPadding(width / 8, width / 5, width / 8, width / 4)
        scroll = ScrollView(this).apply { isFillViewport = true; addView(all); isFocusableInTouchMode = true }
        setContentView(FrameLayout(this).apply { setBackgroundColor(Color.BLACK); addView(ring); addView(scroll) })
        if (state == null) arrive(intent)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); arrive(intent) }

    private fun arrive(intent: Intent) {
        // From the watch face, the user only wants to see it.
        if (intent.action == "show") return
        // From the list of recent apps, Android repeats what once opened it.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return refresh()
        val running = WatchCall.active
        if (running == null) talk() else if (intent.action == Intent.ACTION_ASSIST) running.again()
    }

    private fun talk() {
        val missing = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty() && !asked) { asked = true; return requestPermissions(missing.toTypedArray(), 1) }
        if (Manifest.permission.RECORD_AUDIO in missing) return refresh()
        startForegroundService(Intent(this, WatchCall::class.java))
    }
    private var asked = false
    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) { if (names.isNotEmpty()) talk() }

    override fun onStart() {
        super.onStart()
        WatchCall.changed = update
        refresh()
    }
    override fun onStop() {
        super.onStop()
        // Another one of these can be open by now.
        if (WatchCall.changed === update) WatchCall.changed = {}
    }
    private val update: () -> Unit = ::refresh

    // When the buttons last changed. A finger that was already on its way was meant for the ones before.
    private var since = 0L
    override fun dispatchTouchEvent(event: MotionEvent) = event.downTime - since < SETTLE_MS || super.dispatchTouchEvent(event)

    private fun refresh() {
        val now = WatchCall.shown
        val live = WatchCall.active != null
        ring.state = if (live) now.state else ""
        val card = now.card
        val next: Any = card ?: if (live) "live ${now.muted}" else "over"
        val status = when {
            !live && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> getString(R.string.needs_microphone)
            !live -> now.line.ifEmpty { getString(R.string.over) }
            now.muted -> getString(R.string.muted)
            else -> getString(when (now.state) { "listening" -> R.string.listening; "speaking" -> R.string.speaking; "working" -> R.string.working; else -> R.string.connecting })
        }
        if (made != next) {
            made = next
            since = SystemClock.uptimeMillis()
            all.removeAllViews()
            when {
                card != null -> ask(card)
                live -> {
                    words("status", 15f, GREY)
                    words("line", 18f)
                    button(getString(if (now.muted) R.string.unmute else R.string.mute)) { WatchCall.active?.mute(!now.muted) }
                    button(getString(R.string.stop)) { WatchCall.active?.stop() }
                }
                else -> {
                    words("status", 17f)
                    button(getString(R.string.talk), strong = true) { asked = false; talk() }
                    if (getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) != true) {
                        words("help", 14f, GREY).text = getString(R.string.use_button_help)
                        button(getString(R.string.use_button)) { try { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) } catch (_: ActivityNotFoundException) {} }
                    }
                    if (!WatchCall.secure(this)) words("pin", 14f, GREY).text = getString(R.string.no_pin)
                }
            }
            scroll.scrollTo(0, 0)
            scroll.requestFocus()
        }
        if (card == null) {
            all.findViewWithTag<TextView>("status")?.text = status
            all.findViewWithTag<TextView>("line")?.text = now.line
        }
    }

    /** All of the message stands above the buttons, so the user passes it before they can agree. */
    private fun ask(card: Asked) {
        words("title", 17f).apply { text = card.title; isAccessibilityHeading = true; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE }
        if (card.place.isNotEmpty()) words("place", 14f, GREY).text = card.place
        if (card.text.isNotEmpty()) words("text", 18f).text = card.text
        button(card.yes, strong = true) { WatchCall.active?.answer(card, true) }
        button(card.no) { WatchCall.active?.answer(card, false) }
    }

    private fun words(name: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        tag = name
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        setPadding(0, dp(4), 0, dp(4))
        all.addView(this, MATCH_PARENT, WRAP_CONTENT)
    }
    private fun button(name: String, strong: Boolean = false, tap: () -> Unit) = Button(this).apply {
        text = name
        isAllCaps = false
        textSize = 16f
        setTextColor(if (strong) Color.BLACK else Color.WHITE)
        backgroundTintList = ColorStateList.valueOf(if (strong) VIOLET else 0xff2c2c36.toInt())
        minHeight = dp(52)
        setOnClickListener { tap() }
        all.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** A thin ring along the edge that shows whether Halo hears the user. */
    @SuppressLint("ViewConstructor")
    private class Ring(context: Context) : View(context) {
        var state = ""
            set(value) { if (field != value) { field = value; invalidate() } }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * context.resources.displayMetrics.density }
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            paint.shader = SweepGradient(w / 2f, h / 2f, intArrayOf(VIOLET, 0xff5fd3e8.toInt(), 0xff6f8dff.toInt(), VIOLET), null)
        }
        override fun onDraw(canvas: Canvas) {
            if (state.isEmpty()) return
            paint.alpha = when (state) { "listening", "speaking" -> 255; "working" -> 170; else -> 70 }
            canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f - paint.strokeWidth, paint)
        }
    }

    private companion object {
        const val SETTLE_MS = 400L
        const val VIOLET = 0xffa98bff.toInt()
        const val GREY = 0xffb8b8c4.toInt()
    }
}
