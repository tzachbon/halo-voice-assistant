package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.coroutines.resume
import kotlinx.coroutines.*

/** Reads the focused window into a [ScreenList]. */
internal object ScreenReader {
    private const val TRIES = 3
    // Android takes up to half a second when nothing else runs, and longer on a slow phone.
    private const val ANSWER_MS = 1_000L

    /** [place] knows what of it is on the screen, also in a box that says it isn't, as in Google's Contacts. */
    private class Part(val place: SkydiveWindows.Spot, val inside: Part?) {
        val node = place.node
        /** Also what lies in something that is scrolled away. */
        val gone: Boolean = place.gone || inside?.gone == true
        val seen = place.seen && !gone
        val secret = node.isPassword || SkydiveEditor.sensitive(node.inputType)
        /** Whether there is a password field in it. */
        var holds = false
        val spot = place.at.run { Spot(left, top, right, bottom) }
        val around get() = generateSequence(this) { it.inside }
        /** Whether its text is no typed one. A box with a password field can repeat what stands in it. */
        val plain get() = !holds && around.none { it.node.isEditable }
        /** What shares a button with a password field stays on the phone. */
        val sent get() = plain && around.none { it.holds && it.node.isClickable }
    }

    /**
     * Null when any part is missing. It can take until [end], so it does not belong on the main thread. Without [fresh], Android can answer
     * with what it remembers. A step reads the page several times, and without [note] that is not in the log.
     */
    fun read(ax: SkydiveWindows, end: Long, fresh: Boolean = false, note: Boolean = true): ScreenList? {
        val began = SystemClock.uptimeMillis()
        val list = whole(ax, end, fresh)
        if (note) Diary.note(if (list == null) "no list: incomplete" else "list ${list.count} things, ${list.text.length} characters, ${SystemClock.uptimeMillis() - began} ms")
        return list
    }

    private fun whole(ax: SkydiveWindows, end: Long, fresh: Boolean): ScreenList? {
        if (fresh && !ax.clearCache()) return null
        val windows = ax.windows
        val window = windows.firstOrNull { it.isFocused } ?: return null
        val parts = parts(window.root ?: return null, end) ?: return null
        val shown = parts.filter { it.seen && !it.secret }
        // In the settings of Android, the row is pressed and the switch in it only shows the state.
        val shows = shown.filter { it.node.isCheckable && !it.node.isClickable }.groupBy { part -> part.around.drop(1).firstOrNull { it.node.isClickable } }
        val items = shown.filter { !it.holds && it.spot.right > it.spot.left && it.spot.bottom > it.spot.top }.mapNotNull { part ->
            val role = role(part.node) ?: return@mapNotNull null
            val names = names(ax, part.node, role, shown, end) ?: return null
            Item(role, names.joinToString(" "), state(part.node, shows[part]?.singleOrNull()?.node ?: part.node, role, part.spot), part.node.isEnabled, part.spot, part.node, part.around.drop(1).map { it.node }.toList(), names.first(), SkydiveWindows.address(part.node),
                if (role != ScreenList.FIELD || part.node.isShowingHintText) "" else part.node.text?.toString().orEmpty())
        }
        val words = shown.filter { it.plain }.flatMap { part ->
            listOfNotNull(part.node.text, part.node.contentDescription).filter(CharSequence::isNotBlank).map { Word(part.spot, it.toString(), part.sent) }
        }
        val above = windows.filter { it.layer > window.layer && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            .map { Rect().also(it::getBoundsInScreen).run { Spot(left, top, right, bottom) } }
        val screen = ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (width, height) = captureSize(screen.width(), screen.height())
        // One with too little in it to scroll says so only by its kind.
        val boxes = shown.filter { it.node.collectionInfo != null || it.node.className?.endsWith("ScrollView") == true }.map { it.spot to it.node as Any }
        val list = ScreenList(window.id, items, words, above, boxes) { it.x * width / screen.width() to it.y * height / screen.height() }
        return list.takeIf { SystemClock.uptimeMillis() <= end }
    }

    /** Every part from the top of the tree. Null when one is missing. Unlike [SkydiveWindows.walk], it also looks at what is scrolled away in a button. */
    private fun parts(root: AccessibilityNodeInfo, end: Long): List<Part>? {
        val open = ArrayDeque(listOf(Part(SkydiveWindows.Spot(root, null), null)))
        val parts = mutableListOf<Part>()
        while (open.isNotEmpty()) {
            if (parts.size == SkydiveWindows.NODES) return null
            val part = open.removeFirst().also(parts::add)
            if (part.secret) { part.around.forEach { it.holds = true }; continue }
            // The name of a button also comes from there, so a password there matters too.
            if (part.gone && part.around.none { it.seen && it.node.isClickable }) continue
            for (i in 0 until part.node.childCount) {
                val child = part.node.getChild(i)
                if (child == null || SystemClock.uptimeMillis() > end) return null
                open.add(Part(SkydiveWindows.Spot(child, part.place, i), part))
            }
        }
        return parts.takeIf { SystemClock.uptimeMillis() <= end }
    }

    /** Null for something that nobody can use. */
    private fun role(node: AccessibilityNodeInfo): String? {
        val kind = node.className?.toString().orEmpty().substringAfterLast('.')
        return when {
            node.isEditable -> ScreenList.FIELD
            AccessibilityAction.ACTION_SET_PROGRESS in node.actionList -> "slider"
            !node.isClickable -> if (node.isScrollable) ScreenList.LIST else null
            node.isCheckable -> if ("Switch" in kind || "Toggle" in kind) "switch" else "checkbox"
            "Tab" in kind -> "tab"
            node.isScrollable -> ScreenList.LIST
            node.collectionItemInfo != null -> "item"
            else -> "button"
        }
    }

    /** Null when the app did not say it in time. */
    private fun names(ax: SkydiveWindows, node: AccessibilityNodeInfo, role: String, shown: List<Part>, end: Long): List<String>? {
        val own = node.contentDescription?.toString().orEmpty()
        return when (role) {
            // What stands in a field or a list changes all the time.
            ScreenList.LIST -> listOf(own)
            ScreenList.FIELD -> listOf(own.ifBlank { node.hintText?.toString().orEmpty() }.ifBlank {
                node.labeledBy?.let { label -> shown.firstOrNull { it.node == label && it.sent } }?.node?.text?.toString().orEmpty()
            })
            // The words that decide whether the button is the user's.
            else -> ax.label(node, end)?.first
        }
    }

    /** [shows] is the part that has the tick. */
    private fun state(node: AccessibilityNodeInfo, shows: AccessibilityNodeInfo, role: String, spot: Spot): String {
        val can = node.actionList
        val sideways = AccessibilityAction.ACTION_SCROLL_LEFT in can || AccessibilityAction.ACTION_SCROLL_RIGHT in can ||
            spot.right - spot.left > spot.bottom - spot.top
        fun scrolls(way: AccessibilityAction, other: AccessibilityAction) = role == ScreenList.LIST && (way in can || !sideways && other in can)
        @Suppress("DEPRECATION")
        return listOfNotNull(
            if (!shows.isCheckable) null
            // Another tap on that changes nothing.
            else if ("RadioButton" in shows.className?.toString().orEmpty()) "chosen".takeIf { shows.isChecked }
            else if (shows.isChecked) "on" else "off",
            "selected".takeIf { node.isSelected },
            "focused".takeIf { role == ScreenList.FIELD && node.isFocused },
            "scrolls down".takeIf { scrolls(AccessibilityAction.ACTION_SCROLL_DOWN, AccessibilityAction.ACTION_SCROLL_FORWARD) },
            "scrolls up".takeIf { scrolls(AccessibilityAction.ACTION_SCROLL_UP, AccessibilityAction.ACTION_SCROLL_BACKWARD) },
            "disabled".takeIf { !node.isEnabled }).joinToString(", ")
    }

    /**
     * Whether the app allows screenshots of this window, because only then its names may be sent. Android has to hand over the window's own
     * picture, and one that a company blocks comes out in one colour.
     */
    suspend fun sendable(ax: SkydiveWindows, window: Int): Boolean {
        val began = SystemClock.uptimeMillis()
        val yes = if (Build.VERSION.SDK_INT < 34) false else withContext(Dispatchers.Default) {
            // Sometimes Android never answers, and the next request works.
            repeat(TRIES) {
                val (shot, error) = withTimeoutOrNull(ANSWER_MS) { shoot(ax, window) } ?: return@repeat
                if (error != AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) return@withContext shot?.let(::colourful) == true
                delay(350)
            }
            null
        }
        Diary.note(when (yes) { true -> "list allowed"; false -> "no list: protected"; null -> "no list: no answer" } + ", ${SystemClock.uptimeMillis() - began} ms")
        return yes == true
    }

    @android.annotation.TargetApi(34)
    private suspend fun shoot(ax: SkydiveWindows, window: Int): Pair<Bitmap?, Int> = suspendCancellableCoroutine { done ->
        ax.takeScreenshotOfWindow(window, Dispatchers.Default.asExecutor(), object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                // Without a picture that can be read there is no list, and an error here would end Halo.
                val shot = runCatching { result.hardwareBuffer.use { Bitmap.wrapHardwareBuffer(it, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) } }.getOrNull()
                if (done.isActive) done.resume(shot to 0)
            }
            override fun onFailure(code: Int) { if (done.isActive) done.resume(null to code) }
        })
    }

    /** Whether there are two colours in it. The see-through edge of a dialog is none. */
    private fun colourful(shot: Bitmap): Boolean {
        val line = IntArray(shot.width)
        var first: Int? = null
        for (y in 0 until shot.height) {
            shot.getPixels(line, 0, shot.width, 0, y, shot.width, 1)
            for (pixel in line) if (Color.alpha(pixel) == 255 && pixel != (first ?: pixel.also { first = it })) return true
        }
        return false
    }
}
