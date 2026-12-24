package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Rect
import android.os.PowerManager
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.accessibility.*
import android.view.inputmethod.EditorInfo
import inc.`fun`.joyride.MainActivity
import inc.`fun`.joyride.StartWidget

class SkydiveWindows : AccessibilityService() {
    companion object {
        var instance: SkydiveWindows? = null
            private set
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

    // Set when screenshots keep failing. The next session asks to share the screen instead.
    @Volatile internal var captureBroken = false
    internal val canCapture get() = canCapture(serviceInfo?.capabilities ?: 0, captureBroken)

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

    internal fun clearBinding() { binding = null }

    override fun onCreateInputMethod() = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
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

    /** One field to type in. [id] tells it from the others, also when it is empty. */
    internal data class Field(val id: String, val text: String)

    /** The fields on the screen, such as who gets a mail, its subject and its text. */
    internal fun fields(): List<Field> {
        val open = ArrayDeque(listOfNotNull(windows.firstOrNull { it.isFocused }?.root))
        val found = mutableListOf<Field>()
        var left = 500
        while (open.isNotEmpty() && left-- > 0) {
            val node = open.removeFirst()
            if (!node.isVisibleToUser) continue
            if (node.isEditable && !node.isPassword && !SkydiveEditor.sensitive(node.inputType))
                found.add(Field("${node.viewIdResourceName} ${node.hintText}", if (node.isShowingHintText) "" else node.text?.toString().orEmpty()))
            for (i in 0 until node.childCount) node.getChild(i)?.let(open::add)
        }
        return found
    }

    /** Everything typed there, as the user reads it. */
    internal fun typed(all: List<Field> = fields()) = all.map { it.text.trim() }.filter(String::isNotEmpty).joinToString("\n")

    /** All text on the screen with its place, from the top window down. Never logged. */
    internal fun texts(): List<Texts> = windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }.map { window ->
        val open = ArrayDeque(listOfNotNull(window.root))
        val found = mutableListOf<Pair<Rect, String>>()
        var left = 800
        while (open.isNotEmpty() && left-- > 0) {
            val node = open.removeFirst()
            if (!node.isVisibleToUser) continue
            if (!node.isPassword) listOfNotNull(node.text, node.contentDescription).mapTo(found) { Rect().also(node::getBoundsInScreen) to it.toString() }
            // What is ticked or chosen belongs to the page as well, such as the card to pay with.
            @Suppress("DEPRECATION")
            val state = if (node.isCheckable) if (node.isChecked) "\u2611" else "\u2610" else if (node.isSelected) "\u25c9" else null
            state?.let { found.add(Rect().also(node::getBoundsInScreen) to it) }
            for (i in 0 until node.childCount) node.getChild(i)?.let(open::add)
        }
        Texts(Rect().also(window::getBoundsInScreen), window.type == AccessibilityWindowInfo.TYPE_APPLICATION, found)
    }

    /** Whether [name] is the highest text in the focused window, as in a chat. A pinned message or someone in a group stands below that. */
    internal fun headed(name: String, height: Int): Boolean {
        val open = ArrayDeque(listOfNotNull(windows.firstOrNull { it.isFocused }?.root))
        val found = mutableListOf<Pair<Rect, String>>()
        var left = 500
        while (open.isNotEmpty() && left-- > 0) {
            val node = open.removeFirst()
            val at = Rect().also(node::getBoundsInScreen)
            if (!node.isVisibleToUser || at.top > height) continue
            if (!node.isEditable) node.text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let { found.add(at to it) }
            for (i in 0 until node.childCount) node.getChild(i)?.let(open::add)
        }
        return found.minByOrNull { it.first.top }?.second == name
    }

    /** The button that a touch at this point would press. */
    internal fun button(x: Int, y: Int): Button? {
        val at = Rect()
        val window = windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }
            .firstOrNull { it.getBoundsInScreen(at); at.contains(x, y) } ?: return null
        if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
            // ponytail: keyboards rarely describe their keys, so this takes the corner where Enter is. Read the key when they do.
            if (!sends || x < at.right - at.width() / 5 || y < at.bottom - at.height() * 45 / 100) return null
            return Button("Send", Rect(at.right - at.width() / 5, at.bottom - at.height() * 45 / 100, at.right, at.bottom))
        }
        var found: AccessibilityNodeInfo? = null
        var size = Long.MAX_VALUE
        var labelled: AccessibilityNodeInfo? = null
        val open = ArrayDeque(listOfNotNull(window.root))
        var left = 500
        while (open.isNotEmpty() && left-- > 0) {
            val node = open.removeLast()
            node.getBoundsInScreen(at)
            if (!at.contains(x, y) || !node.isVisibleToUser) continue
            val area = at.width().toLong() * at.height()
            if (node.isClickable && area <= size) { found = node; size = area }
            if (!node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank()) labelled = node
            for (i in 0 until node.childCount) node.getChild(i)?.let(open::add)
        }
        val button = found ?: labelled ?: return null
        if (button.isEditable) return null
        button.getBoundsInScreen(at)
        return Button(label(button), at)
    }

    private fun label(node: AccessibilityNodeInfo): String {
        fun own(it: AccessibilityNodeInfo) = it.contentDescription?.toString()?.trim().orEmpty().ifEmpty { it.text?.toString()?.trim().orEmpty() }
        own(node).let { if (it.isNotEmpty()) return it }
        val words = mutableListOf<String>()
        val open = ArrayDeque(listOf(node))
        var left = 16
        while (open.isNotEmpty() && left-- > 0) {
            val next = open.removeFirst()
            own(next).let { if (it.isNotEmpty()) words.add(it) }
            for (i in 0 until next.childCount) next.getChild(i)?.let(open::add)
        }
        // A picture without words often still has a name in the app, such as "send" or "btnSend".
        return words.joinToString(" ").ifEmpty { node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            .replace(Regex("([a-z])([A-Z])"), "$1 $2").split('_', ' ').filterNot { it.lowercase() in setOf("btn", "button", "ib", "iv", "icon", "image", "fab", "action") }
            .joinToString(" ") }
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
