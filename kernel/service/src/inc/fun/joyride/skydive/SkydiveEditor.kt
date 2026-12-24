package inc.`fun`.joyride.skydive

import android.os.Bundle
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo

/** Commit one edit to the focused editor. Never use the clipboard or retry an uncertain edit. */
internal object SkydiveEditor {
    fun sensitive(type: Int) = when (type and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)) {
        0x81, 0x91, 0xe1, 0x12 -> true // password, visible password, web password, numeric password
        else -> false
    }

    fun apply(ax: SkydiveWindows, target: SkydiveWindows.Target, text: String): Boolean {
        if (text.isEmpty() || text.length > 8192) return false
        // dispatch() just rechecked the window and binding against the picture.
        // A keyboard-only editor can accept text.
        // There is no node to verify a selection or infer the destination of a tap.
        if (target.input != null) {
            val connection = ax.inputMethod?.currentInputConnection ?: return false
            connection.commitText(text, 1, null)
            return true
        }
        val node = ax.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (!node.refresh() || node.windowId != target.id || !node.isEnabled || !node.isFocused ||
            !node.isEditable || node.isPassword || sensitive(node.inputType)) return false
        val ime = ax.inputMethod
        val info = ime?.currentInputEditorInfo
        if (info != null && (info.packageName != node.packageName?.toString() || sensitive(info.inputType))) return false
        val connection = if (info != null && ime.currentInputStarted) ime.currentInputConnection else null
        val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val start = minOf(node.textSelectionStart, node.textSelectionEnd)
        val end = maxOf(node.textSelectionStart, node.textSelectionEnd)
        if (connection != null) {
            connection.commitText(text, 1, null)
            return true
        }
        // Editors without an IME can still implement ACTION_SET_TEXT. Never
        // replace unknown or truncated content when selection isn't available.
        if (start < 0 || end > existing.length || (node.text == null && end != 0)) return false
        val result = existing.replaceRange(start, end, text)
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, result)
        })
        if (ok && end < existing.length) node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start + text.length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, start + text.length)
        })
        return ok
    }
}
