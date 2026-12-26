"""Only for this branch, never merged: why a reading was incomplete, how long it took and how many nodes it had. Run in the android folder. No screen text."""
K='kernel/service/src/inc/fun/joyride/skydive/'
def edit(f,*pairs):
    s=open(K+f).read()
    for a,b in pairs:
        assert s.count(a)==1,(f,s.count(a),a[:90]); s=s.replace(a,b)
    open(K+f,'w').write(s)
edit('ScreenReader.kt',
('    fun read(ax: SkydiveWindows, end: Long, fresh: Boolean = false, note: Boolean = true): ScreenList? {\n        val began = SystemClock.uptimeMillis()\n        val list = whole(ax, end, fresh)\n',
'''    private class Probe(val began: Long) { var why = "whole"; var nodes = 0; val at = StringBuilder(); fun step(name: String) { at.append(" $name=${SystemClock.uptimeMillis() - began}") } }
    private val probe = ThreadLocal<Probe>()
    private fun miss(why: String): Nothing? { probe.get()?.why = why; return null }
    fun read(ax: SkydiveWindows, end: Long, fresh: Boolean = false, note: Boolean = true): ScreenList? {
        val began = SystemClock.uptimeMillis()
        val p = Probe(began).also(probe::set)
        val list = whole(ax, end, fresh)
        Diary.note("probe list ${if (fresh) "last" else if (note) "model" else "look"} ${p.why}: ${SystemClock.uptimeMillis() - began} ms of ${end - began}, ${p.nodes} nodes,${p.at}")
'''),
('        if (fresh && !ax.clearCache()) return null\n        val windows = ax.windows\n        val window = windows.firstOrNull { it.isFocused } ?: return null\n        val parts = parts(window.root ?: return null, end) ?: return null\n',
'''        if (fresh && !ax.clearCache()) return miss("cache not cleared")
        probe.get()?.step("cleared")
        val windows = ax.windows
        val window = windows.firstOrNull { it.isFocused } ?: return miss("no focused window of ${windows.size}")
        probe.get()?.step("windows")
        val parts = parts(window.root ?: return miss("no root"), end) ?: return null
        probe.get()?.step("walked")
'''),
('val names = names(ax, part.node, role, shown, end) ?: return null','val names = names(ax, part.node, role, shown, end) ?: return miss("time over in names")'),
('        return list.takeIf { SystemClock.uptimeMillis() <= end }\n    }\n\n    /** Every part','        probe.get()?.step("made")\n        return list.takeIf { SystemClock.uptimeMillis() <= end } ?: miss("time over at the end")\n    }\n\n    /** Every part'),
('            if (parts.size == SkydiveWindows.NODES) return null\n            val part = open.removeFirst().also(parts::add)','            if (parts.size == SkydiveWindows.NODES) return miss("too many nodes")\n            val part = open.removeFirst().also(parts::add)\n            probe.get()?.nodes = parts.size'),
('                if (child == null || SystemClock.uptimeMillis() > end) return null\n','''                if (SystemClock.uptimeMillis() > end) return miss("time over in the walk, child ${if (child == null) "null" else "there"}, ${open.size} open")
                if (child == null) return miss("null child $i of ${part.node.childCount}, ${open.size} open")
'''),
('        return parts.takeIf { SystemClock.uptimeMillis() <= end }','        return parts.takeIf { SystemClock.uptimeMillis() <= end } ?: miss("time over after the walk")'))
edit('Steps.kt',
('if (list == null) { no(UNREAD); continue }','if (list == null) { Diary.note("probe unread: list of the look $looks"); no(UNREAD); continue }'),
('            if (now == null) return no(UNREAD)\n','            if (now == null) { Diary.note("probe unread: list of the last check"); return no(UNREAD) }\n'),
('glance.buttons.any { it?.known == false })) return no(UNREAD)','glance.buttons.any { it?.known == false })) { Diary.note("probe unread: glance, ${glance.texts.count { it.cut }} of ${glance.texts.size} windows cut, ${glance.buttons.count { it?.known == false }} buttons unknown"); return no(UNREAD) }'))
edit('SkydiveWindows.kt',
('''        return windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }.map { window ->
            val found = mutableListOf<Pair<Rect, String>>()
''','''        val began = SystemClock.uptimeMillis()
        var count = 0
        return windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }.map { window ->
            val found = mutableListOf<Pair<Rect, String>>()
'''),
('            Texts(window.id, Rect().also(window::getBoundsInScreen), found, cut = !all)\n        }\n','''            count += found.size
            if (!all) Diary.note("probe texts cut: window type ${window.type}, focused ${window.isFocused}, ${found.size} texts, ${SystemClock.uptimeMillis() - end} ms past the end")
            Texts(window.id, Rect().also(window::getBoundsInScreen), found, cut = !all)
        }.also { all -> Diary.note("probe texts ${all.size} windows, $count texts, ${SystemClock.uptimeMillis() - began} ms of ${end - began}") }
'''))

# At each last check, both ways read the same page one after the other, each after its own clearCache and with its own full limit. The order changes
# from pair to pair, and the check goes by the second reading. Failed readings are logged like the others.
edit('ScreenReader.kt',
('    private val probe = ThreadLocal<Probe>()\n','    private val probe = ThreadLocal<Probe>()\n    private val many = ThreadLocal<Boolean>()\n    private var pairs = 0\n'),
('fresh: Boolean = false, note: Boolean = true): ScreenList? {\n        val began','fresh: Boolean = false, note: Boolean = true): ScreenList? {\n        if (!fresh) return one(ax, end, false, note)\n        val pair = ++pairs\n        val limit = end - SystemClock.uptimeMillis()\n        var list: ScreenList? = null\n        for ((i, way) in listOf(pair % 2 == 0, pair % 2 == 1).withIndex()) {\n            many.set(way)\n            Diary.note("probe pair $pair ${if (i == 0) "first" else "second"} ${if (way) "many" else "present"}")\n            list = one(ax, SystemClock.uptimeMillis() + limit, true, note)\n        }\n        many.set(false)\n        return list\n    }\n    private fun one(ax: SkydiveWindows, end: Long, fresh: Boolean, note: Boolean): ScreenList? {\n        val began'),
('window.root ?: return miss("no root")','(if (many.get() == true) window.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID or AccessibilityNodeInfo.FLAG_PREFETCH_UNINTERRUPTIBLE) else window.root).also { probe.get()?.step("root") } ?: return miss("no root")'))
