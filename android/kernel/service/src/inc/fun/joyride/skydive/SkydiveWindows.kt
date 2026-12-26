package inc.`fun`.joyride.skydive

import android.os.SystemClock
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.PowerManager
import android.text.InputType
import android.text.Spanned
import android.text.style.URLSpan
import android.view.View
import android.view.WindowManager
import android.view.accessibility.*
import android.view.inputmethod.EditorInfo
import inc.`fun`.joyride.MainActivity
import inc.`fun`.joyride.Names
import inc.`fun`.joyride.StartWidget

class SkydiveWindows : AccessibilityService() {
    companion object {
        // The most that Halo reads of one window.
        internal const val NODES = 800
        // An app that is busy answers slowly, once for every node. What Halo can't read in this time belongs to the user.
        internal const val READ_MS = 3_000L
        // The most that a model gets of one page.
        private const val LONGEST = 8_000
        // Where Chrome and web views put the address of a link.
        private const val ADDRESS = "AccessibilityNodeInfo.targetUrl"
        var instance: SkydiveWindows? = null
            private set
        // In Chrome and most others, Samsung Internet and Firefox.
        private val BARS = setOf("url_bar", "location_bar_edit_text", "mozac_browser_toolbar_url_view", "mozac_browser_toolbar_edit_url_view")
        /** Whether [node] is where a browser shows its address. */
        internal fun address(node: AccessibilityNodeInfo) = node.viewIdResourceName?.substringAfterLast('/') in BARS
        private fun web(address: String) = address.length < 1_000 && (address.startsWith("https://") || address.startsWith("http://"))
        private const val NO_FOCUS = "nothing has the focus"
        private const val NO_CONTENT = "app without content"
    }
    override fun onServiceConnected() {
        instance = this
        Diary.open(this)
        Diary.note("controls connected")
        // Restore the widget if Android killed the previous process before the session could end.
        StartWidget.refresh(this)
        MainActivity.update()
    }
    override fun onUnbind(intent: Intent): Boolean {
        Diary.note("controls disconnected")
        dismissEndAlert()
        binding = null
        instance = null
        SkydiveForeground.active?.end()
        MainActivity.update()
        return super.onUnbind(intent)
    }
    override fun onInterrupt() { Diary.note("controls interrupted"); SkydiveForeground.active?.end() }
    // Also the ones that are closed by now.
    private val own = mutableSetOf<Int>()
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val active = SkydiveForeground.active ?: return
        if (event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) active.interruptInput()
        // It comes also when that window is already gone again. Halo's own card and banner are windows too.
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.mapTo(own) { it.id }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.windowId >= 0 && event.windowId !in own)
            active.appeared(event.windowId, event.packageName?.toString(), event.eventTime)
        active.observe()
    }

    internal val canCapture get() = (serviceInfo?.capabilities ?: 0) and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT != 0

    // The non-interactive pill outlives the foreground session.
    private var endAlert: View? = null

    internal fun dismissEndAlert() {
        val banner = endAlert ?: return
        endAlert = null
        if (banner.parent != null) getSystemService(WindowManager::class.java)?.removeViewImmediate(banner)
    }

    internal fun keepEndPill(pill: View, durationMs: Long) {
        dismissEndAlert()
        endAlert = pill
        pill.postDelayed({ if (endAlert === pill) dismissEndAlert() }, durationMs)
    }

    // Some editors offer an Android input connection without exposing a view tree.
    // A new input session retires old pictures, even for two fields in the same window.
    class Binding(val window: Int, val app: String) {
        fun matches(id: Int, pkg: String?, type: Int) =
            window == id && app.isNotBlank() && app == pkg &&
                type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT && !SkydiveEditor.sensitive(type)
    }
    private var binding: Binding? = null
    /** How often an app connected a field to the keyboard. */
    internal var inputs = 0
        private set
    /** Whether text would go through such a connection now. */
    internal val connected get() = inputMethod?.currentInputStarted == true

    internal fun clearBinding() { binding = null }

    override fun onCreateInputMethod() = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            // Compose and web pages only restart the connection for another field.
            inputs++
            val active = SkydiveForeground.active ?: return
            val window = windows.firstOrNull { it.isFocused }
            binding = if (window != null && window.isActive && attribute.packageName != null)
                Binding(window.id, attribute.packageName) else null
            active.observe()
        }
        override fun onFinishInput() {
            super.onFinishInput()
            binding = null
            SkydiveForeground.active?.observe()
        }
    }

    data class Target(val id: Int, val app: String, val keyboard: Int?, val editor: AccessibilityNodeInfo?,
                      val input: Binding? = null)
    /** Why the last [target] was null, for the log. */
    var hidden = ""
        private set
    private fun none(why: String): Target? { hidden = why; return null }
    /** Whether the last [target] was null in a way that passes by itself, such as while an app is still opening. */
    internal val opening get() = hidden == NO_FOCUS || hidden == NO_CONTENT

    /** Whether the Enter key would send what is typed. */
    internal val sends get() = inputMethod?.currentInputEditorInfo?.imeOptions?.let {
        it and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 && it and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEND
    } == true

    /**
     * A [node] with what is around it, and its [place] in there. Jetpack Compose says that the box around every Android view in it can't be
     * seen, such as the one around Google's pay button. It also doesn't cut off what stands in there, so a message that is half scrolled away
     * would begin above the title. So a part in such a box ends where the visible part around it does.
     */
    internal class Spot(val node: AccessibilityNodeInfo, val inside: Spot?, val place: Int = 0) {
        val seen = node.isVisibleToUser
        private val boxed: Boolean = inside != null && (inside.boxed || !inside.seen)
        val at = Rect().also(node::getBoundsInScreen)
        /** Whether nothing of it is on the screen, and nothing in it either. */
        val gone = inside != null && (boxed || !seen) && (!at.intersect(inside.at) || at.isEmpty)
    }

    /**
     * Goes through a window from the top of its tree. False when there was more than fits in the limits, and with [strict] also when an app
     * did not hand over a part of it.
     */
    private fun walk(root: AccessibilityNodeInfo?, end: Long, strict: Boolean = false, visit: (Spot) -> Unit): Boolean {
        val open = ArrayDeque(listOfNotNull(root?.let { Spot(it, null) }))
        if (strict && root == null) return false
        var left = NODES
        while (open.isNotEmpty()) {
            if (left-- == 0) return false
            val spot = open.removeFirst()
            if (spot.gone) continue
            if (spot.seen) visit(spot)
            for (i in 0 until spot.node.childCount) {
                val child = spot.node.getChild(i)
                // An app that hangs hands over nothing, after seconds.
                if (SystemClock.uptimeMillis() > end) return false
                if (child != null) open.add(Spot(child, spot, i)) else if (strict) return false
            }
        }
        return SystemClock.uptimeMillis() <= end
    }

    /**
     * Whether something on the screen can be inside a [node] that says it can't be seen. Jetpack Compose says so about the box around every
     * Android view in it, such as Google's pay button.
     */
    private fun holds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
        .intersect(getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds)
    // What the parts of a Jetpack Compose page offer.
    private val COMPOSE = "androidx.compose.ui.semantics.id"


    /** What a chat shows: everything typed in it, and its highest text, such as who it is with. */
    internal data class Chat(val window: Int, val typed: String, val heading: String?,
        /** Every field with its name inside the app and exactly what is in it, so a text that moves from the subject to the message is noticed. */ val fields: List<Pair<String?, String>>) {
        /** How many of them have a text. */
        val filled get() = fields.count { it.second.isNotBlank() }
    }

    /** Reads both at once from one window. Null when any part of it is missing, because that could be another name or more text. */
    private fun chat(id: Int, height: Int, end: Long): Chat? {
        val fields = mutableListOf<Pair<String?, String>>()
        var heading: Pair<Int, String>? = null
        // An emoji can be the whole name, and what stands below it then only says "online".
        var sign: Pair<Int, String>? = null
        val all = walk(windows.firstOrNull { it.id == id }?.root, end, strict = true) { spot ->
            val node = spot.node
            val text = node.text?.toString()?.trim().orEmpty()
            // The address of a browser says where this goes, and nobody wrote it.
            val address = address(node)
            if (node.isEditable && !address) fields.add(node.viewIdResourceName to if (node.isPassword || node.isShowingHintText) "" else node.text?.toString().orEmpty())
            // A back button drawn as a letter or a sign, such as "‹" or "←", is no title.
            else if (LiveTurns.titles(text)) {
                // A pinned message or someone in a group stands below the title.
                val top = spot.at.top
                if (Names.words(text).isEmpty()) { if (top <= height && top < (sign?.first ?: Int.MAX_VALUE)) sign = top to text }
                else if (top <= height && top < (heading?.first ?: Int.MAX_VALUE)) heading = top to text
            }
        }
        // With the emoji in it, the question needs a tap, because nobody hears which of the two is the name.
        val name = listOfNotNull(sign?.takeIf { it.first <= (heading?.first ?: Int.MAX_VALUE) }, heading).joinToString(" ") { it.second }.ifEmpty { null }
        return if (all) Chat(id, fields.map { it.second.trim() }.filter(String::isNotEmpty).joinToString("\n"), name, fields) else null
    }

    /** What stands on the screen just before a touch. [buttons] are what is under its points, and [chat] is there when one of them sends, or the model says so. */
    internal class Glance(val texts: List<Texts>, val buttons: List<Button?>, val chat: Chat?)

    /** Each part within [READ_MS]. An app can answer slowly, so this does not belong on the main thread. */
    internal fun glance(points: List<Pair<Int, Int>>, height: Int, flagged: Boolean = false, later: Boolean = false): Glance {
        val texts = texts()
        // Halo compares the picture next and reads the buttons after that, with [again].
        if (later && texts.any { it.cut }) return Glance(texts, listOf(unread), null)
        // The buttons come last, because they decide, and reading a long page takes seconds.
        val buttons = points.map { (x, y) -> button(x, y) }
        val window = buttons.firstOrNull { it != null && it.known && (flagged || Critical.writes(it.label) || !it.shown && Critical.of(it.label)) }?.window ?: return Glance(texts, buttons, null)
        val chat = chat(window, height, SystemClock.uptimeMillis() + READ_MS)
        return Glance(texts, points.map { (x, y) -> button(x, y) }, chat)
    }

    private val unread = Button("", Rect(), known = false)

    /** [before] with the buttons that are there now. What it said about a chat is too old to send something. */
    internal fun again(before: Glance, points: List<Pair<Int, Int>>) = Glance(before.texts, points.map { (x, y) -> button(x, y) }, null)

    /** All text on the screen with its place, from the top window down. Never logged. */
    internal fun texts(end: Long = SystemClock.uptimeMillis() + READ_MS): List<Texts> {
        return windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }.map { window ->
            val found = mutableListOf<Pair<Rect, String>>()
            val all = walk(window.root, end) { spot ->
                val node = spot.node
                // What is ticked or chosen is part of a row as well. Another tap would undo it.
                @Suppress("DEPRECATION")
                val state = if (node.isCheckable) if (node.isChecked) "\u2611" else "\u2610" else if (node.isSelected) "\u25c9" else null
                (listOfNotNull(node.text, node.contentDescription).filter { !node.isPassword } + listOfNotNull(state)).mapTo(found) { spot.at to it.toString() }
            }
            Texts(window.id, Rect().also(window::getBoundsInScreen), found, cut = !all)
        }
    }

    private class Part(val node: AccessibilityNodeInfo, val inside: Part?) {
        val address = node.extras.getCharSequence(ADDRESS)?.toString()?.takeIf(::web)
        /** Whether there is a password field in it. Then its own text can repeat what stands there. */
        var secret = node.isPassword || SkydiveEditor.sensitive(node.inputType)
        val around get() = generateSequence(this) { it.inside }
        val seen = node.isVisibleToUser
    }

    /**
     * The exact text of the focused window with the addresses of its links, in [readingOrder]: what belongs together in a grid
     * stays together, and a Hebrew row begins on the right. [shot] is that window alone. It leaves out
     * text on one plain colour, because nobody sees that, and says which text only describes something. ponytail: text that is hidden over a
     * picture still comes along. Compare it with the text in the picture when that matters.
     * It can take [READ_MS], so it does not belong on the main thread. Never logged.
     */
    internal fun page(shot: Bitmap): String {
        val end = SystemClock.uptimeMillis() + READ_MS
        val window = windows.firstOrNull { it.isFocused } ?: return ""
        val frame = Rect().also(window::getBoundsInScreen)
        if (frame.isEmpty) return ""
        /** Whether there is more than one colour. */
        fun shows(spot: Rect): Boolean {
            fun across(x: Int) = ((x - frame.left).toLong() * shot.width / frame.width()).toInt().coerceIn(0, shot.width)
            fun down(y: Int) = ((y - frame.top).toLong() * shot.height / frame.height()).toInt().coerceIn(0, shot.height)
            val (left, top) = across(spot.left) to down(spot.top)
            val (width, height) = across(spot.right) - left to down(spot.bottom) - top
            if (width <= 0 || height <= 0) return false
            val pixels = IntArray(width * height).also { shot.getPixels(it, 0, width, left, top, width, height) }
            return listOf(16, 8, 0).any { shift -> pixels.minOf { it shr shift and 255 } + 40 < pixels.maxOf { it shr shift and 255 } }
        }
        val parts = mutableListOf<Part>()
        val open = ArrayDeque(listOfNotNull(window.root?.let { Part(it, null) }))
        while (open.isNotEmpty() && parts.size < NODES && SystemClock.uptimeMillis() < end) {
            val part = open.removeLast()
            if (!part.seen && !holds(part.node)) continue
            parts.add(part)
            if (part.secret) part.around.forEach { it.secret = true }
            else readingOrder((0 until part.node.childCount).mapNotNull(part.node::getChild)) { child ->
                Rect().also(child::getBoundsInScreen).run { intArrayOf(left, top, right, bottom) }
            }.asReversed().mapTo(open) { Part(it, part) }
        }
        val used = mutableSetOf<Part>()
        class Shown(val part: Part, val words: String, val drawn: Boolean, val link: String)
        val lines = parts.filterNot { it.secret || !it.seen || it.node.isShowingHintText }.mapNotNull { part ->
            val spot = Rect().also(part.node::getBoundsInScreen)
            val own = part.node.text?.takeIf(CharSequence::isNotBlank)?.let(::linked)?.trim()
            val text = own ?: part.node.contentDescription?.toString().orEmpty().trim()
            if (text.isEmpty() || !shows(spot)) return@mapNotNull null
            // A link can have its words in another node.
            val link = part.around.firstOrNull { it.address != null }?.takeIf(used::add)?.address?.takeIf { it !in text }
            Shown(part, text, own != null, if (link == null) "" else " <$link>")
        }
        // A row often repeats the words inside it as its name. The same words beside it belong to something else.
        fun Shown.repeats(other: Shown) = this !== other && words == other.words && other.part in part.around
        val all = lines.filter { one -> one.link.isNotEmpty() || lines.none(one::repeats) }
            // A page could also hide a text for the model in letters that nobody sees, in its words or in an address.
            .joinToString("\n") { one -> (if (one.drawn || lines.any { it.drawn && it.repeats(one) }) one.words else "(described as: ${one.words})") + one.link }.replace(ToolCall.tags, "")
        return if (all.length <= LONGEST && open.isEmpty()) all else all.take(LONGEST) + "\n(There is more on this page than Halo could read.)"
    }

    /** [text] with the address of each link behind its words. */
    private fun linked(text: CharSequence): String {
        if (text !is Spanned) return text.toString()
        val out = StringBuilder(text)
        for (span in text.getSpans(0, text.length, URLSpan::class.java).sortedByDescending(text::getSpanEnd)) {
            val address = span.url.orEmpty()
            if (web(address) && address != text.substring(text.getSpanStart(span), text.getSpanEnd(span))) out.insert(text.getSpanEnd(span), " <$address>")
        }
        return out.toString()
    }

    /** The field under this point of the focused window. */
    internal fun field(x: Int, y: Int): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        walk(windows.firstOrNull { it.isFocused }?.root, SystemClock.uptimeMillis() + READ_MS) { if (it.at.contains(x, y) && it.node.isEditable) found = it.node }
        return found
    }

    /** The window that a touch at this point goes to now, whatever is in it. */
    internal fun window(x: Int, y: Int) = Rect().let { at -> windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }
        .firstOrNull { it.getBoundsInScreen(at); at.contains(x, y) }?.id }

    /** The button that a touch at this point would press. */
    internal fun button(x: Int, y: Int, end: Long = SystemClock.uptimeMillis() + READ_MS): Button? {
        val at = Rect()
        val window = windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }
            .firstOrNull { it.getBoundsInScreen(at); at.contains(x, y) } ?: return null
        if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
            // ponytail: keyboards rarely describe their keys, so this takes the corner where Enter is. Read the key when they do.
            if (!sends || x < at.right - at.width() / 5 || y < at.bottom - at.height() * 45 / 100) return null
            return Button("Send", Rect(at.right - at.width() / 5, at.bottom - at.height() * 45 / 100, at.right, at.bottom))
        }
        val pressable = mutableListOf<Spot>()
        var found: Spot? = null
        var size = Long.MAX_VALUE
        var labelled: Spot? = null
        val root = window.root
        val app = root?.packageName?.toString()
        val open = ArrayDeque(listOfNotNull(root?.let { Spot(it, null) }))
        // It can be any button.
        val unknown = Button("", Rect(), window.id, known = false)
        while (open.isNotEmpty()) {
            val spot = open.removeLast()
            val node = spot.node
            if (spot.gone || !spot.at.contains(x, y)) continue
            val area = spot.at.width().toLong() * spot.at.height()
            if (spot.seen && node.isClickable) pressable.add(spot)
            if (spot.seen && node.isClickable && area <= size) { found = spot; size = area }
            if (spot.seen && (!node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank())) labelled = spot
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { open.add(Spot(it, spot, i)) }
                if (SystemClock.uptimeMillis() > end) return unknown
            }
        }
        if (SystemClock.uptimeMillis() > end) return unknown
        // A bar with Pay can lie over a list. Android doesn't say which of the two gets the touch, so the critical one counts, and never Send before Delete.
        val around = generateSequence(found) { it.inside }.toSet()
        val critical = mutableListOf<Button>()
        var beside = false
        for (other in listOfNotNull(found) + pressable.filter { it !in around }) {
            // What someone typed is no name: "Call me when you're home".
            if (other.node.isEditable) continue
            val (texts, shown) = label(other.node, end) ?: return unknown
            // "Reply" sends too when something is written.
            if (!Critical.users(texts, app) && !Critical.writes(texts.joinToString(" "))) continue
            critical.add(Button(texts.joinToString(" "), other.at, window.id, texts = texts, shown = shown, app = app))
            if (other !== found) beside = true
        }
        // Nor Reply before Send. An empty field makes Reply harmless, and Send can still send a picture.
        if (beside) return (critical.firstOrNull { !Critical.writes(it.label) } ?: critical.firstOrNull { Critical.users(it.texts, app) } ?: critical[0]).copy(sole = false)
        // One that is drawn after it gets the touch instead, whatever it is called. A field there only gets the focus.
        // Jetpack Compose hands over what is on top last. Web pages and others that tell no order could have it on top.
        fun covers(other: Spot): Boolean {
            val upper = generateSequence(other) { it.inside }.first { it.inside in around }
            val lower = generateSequence(found) { it.inside }.firstOrNull { it.inside === upper.inside } ?: return true
            if (COMPOSE in upper.inside!!.node.availableExtraData) return upper.place > lower.place
            val (over, under) = upper.node.drawingOrder to lower.node.drawingOrder
            return over == 0 || under == 0 || over >= under
        }
        val sole = pressable.none { it !in around && !it.node.isEditable && covers(it) }
        val button = found ?: labelled ?: return null
        if (button.node.isEditable) return null
        val (texts, shown) = label(button.node, end) ?: return unknown
        return Button(texts.joinToString(" "), button.at, window.id, texts = texts, shown = shown, app = app, sole = sole)
    }

    /** The texts of a button, and whether the user can see or hear them. Null when the app did not say it in time. */
    internal fun label(node: AccessibilityNodeInfo, end: Long): Pair<List<String>, Boolean>? {
        fun own(it: AccessibilityNodeInfo) = it.contentDescription?.toString()?.trim().orEmpty().ifEmpty { it.text?.toString()?.trim().orEmpty() }
        own(node).let { if (it.isNotEmpty()) return listOf(it) to true }
        val words = mutableListOf<String>()
        val open = ArrayDeque(listOf(node))
        var left = 16
        while (open.isNotEmpty() && left-- > 0) {
            val next = open.removeFirst()
            // A box with a field in it isn't called what someone typed there.
            if (!next.isEditable) own(next).let { if (it.isNotEmpty()) words.add(it) }
            for (i in 0 until next.childCount) {
                next.getChild(i)?.let(open::add)
                if (SystemClock.uptimeMillis() > end) return null
            }
        }
        // A picture without words often still has a name in the app, such as "send" or "btnSend".
        return if (words.isNotEmpty()) words to true else listOf(node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            .replace(Regex("([a-z])([A-Z])"), "$1 $2").split('_', ' ').filterNot { it.lowercase() in setOf("btn", "button", "ib", "iv", "icon", "image", "fab", "action") }
            .joinToString(" ")) to false
    }

    fun target(): Target? {
        if (instance !== this || getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked ||
            !getSystemService(PowerManager::class.java)!!.isInteractive) return none("locked")
        val all = windows
        val focused = all.firstOrNull { it.isFocused } ?: return none(NO_FOCUS)
        if (focused.displayId != 0) return none("another display")
        if (binding?.window != focused.id) binding = null
        val root = focused.root
        // A system window must identify itself through its tree, never a stale editor binding.
        if (focused.type != AccessibilityWindowInfo.TYPE_APPLICATION && root == null) return none("system window without content")
        val input = if (root == null) {
            val bound = binding ?: return none(NO_CONTENT)
            val ime = inputMethod ?: return none(NO_CONTENT)
            val info = ime.currentInputEditorInfo ?: return none(NO_CONTENT)
            if (!focused.isActive || !ime.currentInputStarted || ime.currentInputConnection == null ||
                !bound.matches(focused.id, info.packageName, info.inputType)) return none(NO_CONTENT)
            bound
        } else null
        val pkg = root?.packageName?.toString() ?: input?.app ?: return none("no app name")
        // Halo's own app is fine too. Its settings that are only for the user refuse Halo's touches themselves.
        if (!navigationAllowed(focused.type, pkg, root)) return none("system screen")
        val field = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (field != null && (field.isPassword || SkydiveEditor.sensitive(field.inputType))) return none("password field")
        return Target(focused.id, pkg, all.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.id,
            field?.takeIf { it.isEditable }, input)
    }
}

/**
 * What lies side by side stays in the order of the app, such as a grid or a Hebrew row. Anything else goes from top to bottom, because a chat
 * can hand over its newest message first. [spot] is left, top, right and bottom.
 */
internal fun <T> readingOrder(parts: List<T>, spot: (T) -> IntArray): List<T> {
    val all = parts.map { it to spot(it) }
    fun apart(a: IntArray, b: IntArray, from: Int) = a[from + 2] <= b[from] || b[from + 2] <= a[from]
    // An empty spot is beside nothing.
    fun flat(a: IntArray) = a[2] <= a[0] || a[3] <= a[1]
    val beside = all.indices.any { i -> (0 until i).any { k -> val (a, b) = all[i].second to all[k].second; !flat(a) && !flat(b) && apart(a, b, 0) && !apart(a, b, 1) } }
    return if (beside) parts else all.sortedBy { it.second[1] }.map { it.first }
}

// Match specific panel contents because System UI also owns confirmation dialogs.
private val systemPanelIds = listOf(
    "notification_stack_scroller", "qs_panel", "quick_settings_panel",
    "volume_panel_expand_view_contents"
)

private fun AccessibilityNodeInfo.isNavigationPanel(): Boolean {
    if (systemPanelIds.any { findAccessibilityNodeInfosByViewId("com.android.systemui:id/$it").isNotEmpty() })
        return true

    // Compose exposes VolumePanel on a virtual node that Android's ID search can miss.
    // Look only near the root so unrelated dialogs never require a full tree walk.
    val pending = ArrayDeque<AccessibilityNodeInfo>()
    pending.add(this)
    var remaining = 24
    while (pending.isNotEmpty()) {
        val node = pending.removeFirst()
        if (node.viewIdResourceName == "com.android.systemui:id/VolumePanel") return true
        for (i in 0 until minOf(node.childCount, remaining)) {
            remaining--
            node.getChild(i)?.let(pending::addLast)
        }
    }
    return false
}

internal fun navigationAllowed(type: Int, pkg: String, root: AccessibilityNodeInfo?): Boolean {
    if (type != AccessibilityWindowInfo.TYPE_APPLICATION && type != AccessibilityWindowInfo.TYPE_SYSTEM) return false
    return when (pkg) {
        "com.android.systemui" -> root?.isNavigationPanel() == true
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller" -> false
        else -> type == AccessibilityWindowInfo.TYPE_APPLICATION
    }
}
