import Foundation

/// What the user agreed to send, or is asked about. `button` is nil when Halo opened the chat itself and the button wasn't known yet.
/// Then it has to be a plain "Send".
struct Draft: Equatable, Sendable { let app: String; let heading: String; let text: String; let button: String? }
/// What a model asked for. `seen` was read together with the picture it saw.
struct TouchRequest { let gesture: Gesture; var flagged = false; var seen: ScreenReading?; var agreed: Draft? }
enum Outcome: Equatable, Sendable { case sent, asked(Draft), left(String), failed(String) }
/// `tried` is the place of the last try that failed because only digits had changed.
/// `rightToLeft`: the phone's language, because iOS mirrors its gestures.
struct Front { let pid: Int32; var app: String?; var tried: CGPoint?; var rightToLeft = false }

/// Halo's check right before every gesture. What Android leaves to the user is left to the user here too.
enum TapGuard {
    static let unread = "Halo could not read the screen"
    static let password = "this is a password field"
    static let changed = "the page changed after the picture"
    static let unfocused = "no field is ready to type in"
    private static let settings = "com.apple.Preferences"
    // ponytail: Safari's names, to be checked on the phone. Other browsers only lose Return in the address field.
    private static let addresses: Set<String> = ["URL", "TabBarItemTitle"]

    /// Nil: go on and press.
    static func judge(_ step: TouchRequest, now: ScreenReading?, front: Front, screen: CGSize) -> Outcome? {
        if step.gesture.navigation { return nil }
        guard let now, now.complete, now.pid == front.pid else { return .left(unread) }
        switch step.gesture {
        case .text, .erase:
            if let stop = secret(now) { return stop }
            return typing(step, now)
        case .enter:
            if let stop = secret(now) { return stop }
            return enter(step, now, front, screen, named: returnKey(now)) ?? typing(step, now)
        case let .tap(x, y), let .hold(x, y, _):
            return touch(step, now, front, screen, CGPoint(x: x * screen.width, y: y * screen.height))
        case let .drag(x, y, a, b, _):
            return drag(step, now, front, screen, CGPoint(x: x * screen.width, y: y * screen.height), CGPoint(x: a * screen.width, y: b * screen.height))
        case .home, .spotlight, .switcher, .open: return nil
        }
    }

    // MARK: Typing

    private static func secret(_ now: ScreenReading) -> Outcome? {
        let focused = now.elements.filter { $0.focused && $0.field }
        // Without a known field, any password field on the page could be the one.
        return (focused.isEmpty ? now.elements : focused).contains(where: \.secure) ? .left(password) : nil
    }
    private static func title(_ field: ScreenElement) -> String { "\(field.type) \(field.id) \(field.label)" }
    static func focus(_ reading: ScreenReading?) -> [String] {
        (reading?.elements ?? []).filter { $0.focused && $0.field }.map(title)
    }
    /// The field that a tap there gets ready to type in, called as `focus` calls it
    static func field(at p: CGPoint, _ now: ScreenReading, _ screen: CGSize) -> [String] {
        now.reachable(at: p, screen: screen).map { now.elements[$0] }.filter { $0.field && $0.frame?.contains(p) ?? false }.map(title)
    }
    private static func typing(_ step: TouchRequest, _ now: ScreenReading) -> Outcome? {
        let field = focus(now)
        if field.isEmpty { return .failed(unfocused) }
        return focus(step.seen) == field ? nil : .failed(changed)
    }
    /// Return sends in a chat, and only starts a search or a new line elsewhere.
    private static func enter(_ step: TouchRequest, _ now: ScreenReading, _ front: Front, _ screen: CGSize, named: String?) -> Outcome? {
        let field = now.elements.first { $0.focused && $0.field }
        if let named, users([named], front.app), !ButtonWords.writes(named) { return .left("“\(named)” is the user's to press") }
        if !(named.map(ButtonWords.of) ?? false), let field {
            if field.search || addresses.contains(field.id) { return nil }
            if field.type == 52, !now.elements.contains(where: { $0.pressable && !$0.key && sendsHere($0, now) }) { return nil }
        }
        // In a form, Return can press the button of the page, such as "Place order".
        if field?.type != 52, let other = now.elements.indices.lazy.compactMap({ i -> String? in
            let e = now.elements[i]
            // The name can be a text on the button. A row of a list is what someone wrote.
            return !e.pressable || e.key ? nil : (e.cell ? [e.label] : names(i, now)).first { users([$0], front.app) && !ButtonWords.writes($0) }
        }).first { return .left("Return could press “\(other)”, and that is the user's") }
        return send(step, now, front, screen, button: named ?? "Send")
    }
    /// The name of the Return key, when it is one that matters. Its picture can say anything.
    private static func returnKey(_ now: ScreenReading) -> String? {
        guard let corner = corner(now) else { return nil }
        return now.elements.first { e in (e.key || e.pressable) && ButtonWords.of(e.label) && e.frame.map { corner.contains(CGPoint(x: $0.midX, y: $0.midY)) } ?? false }?.label
    }
    private static func sendsHere(_ e: ScreenElement, _ now: ScreenReading) -> Bool {
        ButtonWords.writes(e.label) || !e.named && ButtonWords.writes(split(e.id))
    }

    // MARK: Touches

    private static func touch(_ step: TouchRequest, _ now: ScreenReading, _ front: Front, _ screen: CGSize, _ p: CGPoint) -> Outcome? {
        let reach = now.reachable(at: p, screen: screen)
        if reach.contains(where: { now.elements[$0].secure && now.elements[$0].frame?.contains(p) ?? false }) { return .left(password) }
        // Widgets have no place, so one can be wherever no icon is. iOS can also list one as a large icon, with things in it that have no place.
        if now.home, !reach.contains(where: { i in
            let e = now.elements[i]
            return e.pressable && e.frame.map { $0.contains(p) && $0.width * $0.height < screen.width * screen.height * 0.05 } ?? false
                && !now.elements.indices.contains { !now.elements[$0].placed && now.parents(of: $0).contains(i) }
        }) {
            return .left("a widget could be there, and Halo can't read those")
        }
        // An important button that is nowhere could be here, unless another button is. One without a size is hidden.
        if !now.home, !reach.contains(where: { now.elements[$0].pressable && now.elements[$0].named && now.elements[$0].frame?.contains(p) ?? false }),
           let lost = now.elements.first(where: { $0.pressable && $0.frame == nil && (users([$0.label], front.app) || ButtonWords.writes($0.label)) }) {
            return .left("“\(lost.label)” is on this page, and iOS doesn't say where")
        }
        let corner = corner(now)?.contains(p) ?? false
        let other = reach.filter { now.elements[$0].pressable && !now.elements[$0].key && now.elements[$0].frame?.contains(p) ?? false }
        // Return is a key in some keyboards and a plain button in others.
        if let keys = keyboard(now), keys.contains(p), other.isEmpty || corner && !other.contains(where: { users(names($0, now), front.app) }) {
            // Between two keys the finger can mean either of them.
            let near = reach.filter { now.elements[$0].key && now.elements[$0].frame?.insetBy(dx: -6, dy: -6).contains(p) ?? false }.map { now.elements[$0].label }.filter { !erasing.contains($0.lowercased()) }
            let named = near.first(where: ButtonWords.of)
            if let named, !ButtonWords.writes(named) { return .left("“\(named)” is the user's to press") }
            if corner || named != nil {
                if let stop = secret(now) { return stop }
                if let stop = enter(step, now, front, screen, named: named) { return stop }
            }
            return typing(step, now)
        }
        let button = under(p, now, reach, app: front.app)
        // Letting go sends what was recorded, without a question.
        if case .hold = step.gesture, !now.home, let button, now.elements[button.index].pressable, !now.elements[button.index].cell, button.texts.contains(where: records) { return .left("holding this can record and send a voice message") }
        var critical = false
        // Without anything written, "Reply" only opens a field.
        let opens = button.map { $0.texts.count == 1 && Set(ButtonWords.words($0.texts[0])).isSubset(of: ["reply", "all", "to", "השב", "השבה", "לכולם"]) && !ButtonWords.words($0.texts[0]).isEmpty } ?? false
            && filled(now).isEmpty && !now.elements.contains { $0.focused && $0.field }
        if let button, !opens {
            let first = button.texts.first ?? ""
            let sends = button.texts.count == 1 && ButtonWords.writes(first)
            critical = users(button.texts, front.app)
            // The model saw that it does something, and it has no name. With one filled field it can only be Send.
            let arrow = step.flagged && button.texts.isEmpty && filled(now).count == 1
            if sends || arrow {
                if let stop = send(step, now, front, screen, button: first) { return stop }
                critical = true
            } else if critical { return .left("“\(first)” is the user's to press") }
        }
        if step.flagged && !critical && !opens { return .left("this button is the user's to press") }
        return same(step, now, front, screen, p, strict: critical || step.flagged || step.agreed != nil)
    }

    private static func records(_ text: String) -> Bool {
        let words = ButtonWords.words(text)
        return words.contains { ["voice", "audio", "record", "recording", "mic", "microphone", "קולית", "קולי", "הקלטה", "הקלט", "להקליט", "מיקרופון"].contains($0) } || words.joined(separator: " ").contains("to talk")
    }
    /// Keys that only take back a letter
    private static let erasing: Set<String> = ["delete", "מחק", "מחיקה", "למחוק"]
    private struct Button { let texts: [String]; let index: Int }
    /// Without a name the app could be Settings.
    static func users(_ texts: [String], _ app: String?) -> Bool {
        ButtonWords.of(texts) || (app == settings || app == nil) && ButtonWords.grants(texts.first ?? "")
    }
    /// The button that a touch at `p` means. A critical one counts also when another lies over it.
    private static func under(_ p: CGPoint, _ now: ScreenReading, _ reach: [Int], app: String?, margin: CGFloat = 10) -> Button? {
        func area(_ i: Int) -> CGFloat { now.elements[i].frame.map { $0.width * $0.height } ?? .infinity }
        let hit = reach.filter { now.elements[$0].pressable && !now.elements[$0].key && now.elements[$0].frame?.insetBy(dx: -margin, dy: -margin).contains(p) ?? false }.sorted { area($0) < area($1) }
        // A whole page can have a name too. That says nothing about one place on it.
        let there = reach.filter { now.elements[$0].named && !now.elements[$0].field && !now.elements[$0].key && now.elements[$0].type != 2 && now.elements[$0].frame?.contains(p) ?? false }.sorted { area($0) < area($1) }
        // The margin only finds more. What is right under the finger comes first.
        guard let first = hit.first(where: { now.elements[$0].frame!.contains(p) }) ?? hit.first else {
            // Every text there counts, so the price in "Pay now" doesn't hide what the view does.
            let texts = there.map { Button(texts: [now.elements[$0].label], index: $0) }
            return texts.first { users($0.texts, app) } ?? texts.first
        }
        let around = now.parents(of: first)
        let all = hit.filter { !around.contains($0) }.map { Button(texts: called($0, now, reach), index: $0) }
        // Of two in one place, Send is the one that a yes could press.
        let critical = all.filter { users($0.texts, app) }
        if let button = critical.first(where: { !ButtonWords.writes($0.texts.first ?? "") }) ?? critical.first { return button }
        // "Pay now" right under the finger counts, whatever the button around it is called. In a row of a list it is what someone wrote.
        if !now.elements[first].cell, let text = there.first(where: { !now.elements[$0].pressable && area($0) <= area(first) }), users([now.elements[text].label], app) {
            return Button(texts: [now.elements[text].label], index: text)
        }
        return all.first { $0.index == first }
    }
    /// The names of a button. When it has none of its own, the texts that lie on it count too.
    private static func called(_ i: Int, _ now: ScreenReading, _ reach: [Int]) -> [String] {
        let e = now.elements[i], own = names(i, now)
        guard !e.named, now.texts(in: i).isEmpty, let f = e.frame else { return own }
        let on = reach.filter { j in
            let t = now.elements[j]
            return t.named && !t.pressable && !t.field && t.frame.map { f.contains(CGPoint(x: $0.midX, y: $0.midY)) && $0.width * $0.height <= f.width * f.height } ?? false
        }.map { now.elements[$0].label }
        return on.isEmpty ? own : on + own
    }
    /// The texts that tell what a button does. Empty when nothing does.
    static func names(_ i: Int, _ now: ScreenReading) -> [String] {
        let e = now.elements[i]
        if e.cell {
            let inside = now.texts(in: i)
            if !inside.isEmpty { return inside }
            // A row with nothing but one button is that button.
            let buttons = now.elements.indices.filter { now.elements[$0].pressable && now.elements[$0].named && now.parents(of: $0).contains(i) }
            if !e.named, buttons.count == 1 { return [now.elements[buttons[0]].label] }
            // A row can be one text: "Dad, please buy milk, 09:14".
            return pieces(e.label)
        }
        if e.named { return [e.label] }
        let inside = now.texts(in: i)
        if !inside.isEmpty { return inside }
        return [split(e.id)].filter { !$0.isEmpty }
    }
    static func pieces(_ label: String) -> [String] {
        label.split(whereSeparator: { ",?".contains($0) }).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }
    /// "btnSend" is "btn Send". What only says that it is a button is dropped.
    static func split(_ id: String) -> String {
        var out = "", last: Character?
        for c in id {
            if c.isUppercase, last?.isLowercase ?? false { out.append(" ") }
            out.append(c.isLetter || c.isNumber ? c : " ")
            last = c
        }
        return out.split(separator: " ").filter { !["btn", "button", "icon", "image", "img", "ic"].contains($0.lowercased()) }.joined(separator: " ")
    }
    /// Where Return is: on the right, below the key that deletes. Keyboards differ in height, so a share of it would miss.
    static func corner(_ now: ScreenReading) -> CGRect? {
        guard let keys = keyboard(now) else { return nil }
        let top = now.elements.first { $0.key && erasing.contains($0.label.lowercased()) && $0.placed }?.frame?.maxY ?? keys.minY + keys.height * 0.7
        // On a keypad for numbers, the key that deletes is the last one.
        return top > keys.maxY - 20 ? nil : CGRect(x: keys.minX + keys.width * 0.72, y: top, width: keys.width * 0.28, height: keys.maxY - top)
    }
    static func keyboard(_ now: ScreenReading) -> CGRect? {
        let keys = now.elements.filter(\.key).compactMap(\.frame).filter { $0.width > 0 && $0.height > 0 }
        return keys.count < 8 ? nil : keys.dropFirst().reduce(keys[0]) { $0.union($1) }
    }

    // MARK: Sending

    private static func filled(_ now: ScreenReading) -> [String] {
        now.elements.compactMap(\.value).filter { $0.contains { !$0.isWhitespace } }
    }
    /// Who or what the page is about: the names in the bar at the top.
    static func heading(_ now: ScreenReading) -> String {
        let bars = now.elements.indices.filter { now.elements[$0].type == 21 }
        let inside = bars.flatMap { bar in now.elements.indices.filter { now.parents(of: $0).contains(bar) && now.elements[$0].named }.map { now.elements[$0].label } }
        let titles = now.elements.filter { $0.traits & 1 << 16 != 0 && $0.named }.map(\.label)
        return (inside.isEmpty ? titles : inside).joined(separator: "\n")
    }
    /// Nil once the user agreed to exactly this.
    private static func send(_ step: TouchRequest, _ now: ScreenReading, _ front: Front, _ screen: CGSize, button: String) -> Outcome? {
        let texts = filled(now)
        guard texts.count == 1 else { return .left(texts.isEmpty ? "Halo can't see what this would send" : "more than one field is filled in") }
        if now.elements.contains(where: { $0.named && ButtonWords.money($0.label) }) || ButtonWords.money(texts[0]) { return .left("there is an amount of money on this page") }
        if ButtonWords.numbered(texts[0]) { return .left("only a number is written there, and that could be an amount") }
        let draft = Draft(app: front.app ?? "\(front.pid)", heading: heading(now), text: texts[0], button: button)
        guard let yes = step.agreed else { return .asked(draft) }
        let fits = yes.app == draft.app && yes.heading == draft.heading && yes.text == draft.text && (yes.button == nil ? ButtonWords.sends(button) : yes.button == button)
        if fits { return nil }
        // Only the top of the page is different. It can be another person, or "online" that went away, so the user is asked again.
        // ponytail: knows no words for a status. Leave those out of the heading if the second question annoys.
        return yes.app == draft.app && yes.text == draft.text && yes.heading != draft.heading ? .asked(draft) : .left("this is not what the user agreed to")
    }

    // MARK: Drags

    private static func drag(_ step: TouchRequest, _ now: ScreenReading, _ front: Front, _ screen: CGSize, _ from: CGPoint, _ to: CGPoint) -> Outcome? {
        if now.row(at: from, screen: screen).contains(where: ButtonWords.slides) { return .left("this slide is the user's") }
        // iOS presses the key on which the finger is lifted.
        if keyboard(now)?.contains(from) ?? false { return .left("a drag on the keyboard can press a key") }
        // A short one can be taken for a tap.
        if hypot(to.x - from.x, to.y - from.y) < 10 { return touch(step, now, front, screen, from) }
        let reach = now.reachable(at: from, screen: screen)
        for i in reach where now.elements[i].pressable && !now.elements[i].key {
            guard let f = now.elements[i].frame?.insetBy(dx: -24, dy: -24), f.contains(from), f.contains(to) else { continue }
            if users(called(i, now, reach), front.app) { return .left("this drag begins and ends on a button that is the user's") }
        }
        let across = to.x - from.x
        if !back(from, to, screen, front.rightToLeft), abs(across) > abs(to.y - from.y), abs(across) > screen.width / 2,
           reach.contains(where: { now.elements[$0].cell && now.elements[$0].frame.map { $0.contains(from) && $0.width >= screen.width * 0.8 } ?? false }) {
            return .left("a swipe across a row can delete it")
        }
        return step.flagged ? .left("this drag is the user's") : nil
    }

    /// The way back to the page before, from the edge of the screen. On a phone in Hebrew some apps are mirrored and some are not, and the
    /// wrong way deletes a row. So there it counts as any other drag, and in a list the model has to use the button.
    static func back(_ from: CGPoint, _ to: CGPoint, _ screen: CGSize, _ rightToLeft: Bool) -> Bool {
        !rightToLeft && abs(to.x - from.x) > abs(to.y - from.y) && from.x < 20 && to.x > from.x
    }

    // MARK: Changes since the picture

    private static let time = try! NSRegularExpression(pattern: #"\b\d{1,2}(?::\d{2}){1,2}\b"#)
    private static let digits = try! NSRegularExpression(pattern: #"\d+"#)
    private static func without(_ r: NSRegularExpression, _ s: String) -> String { r.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: "#") }
    /// The same text, except for a clock that ran on by a minute or a few seconds.
    static func alike(_ a: String, _ b: String) -> Bool {
        if a == b { return true }
        func clocks(_ s: String) -> [[Int]] { time.matches(in: s, range: NSRange(s.startIndex..., in: s)).map { s[Range($0.range, in: s)!].split(separator: ":").map { Int($0)! } } }
        let x = clocks(a), y = clocks(b)
        guard without(time, a) == without(time, b), x.count == y.count else { return false }
        return zip(x, y).allSatisfy { p, q in
            p.count == q.count && (0...(p.count == 3 ? 20 : 1)).contains(q.reduce(0) { $0 * 60 + $1 } - p.reduce(0) { $0 * 60 + $1 })
        }
    }
    private static func same(_ step: TouchRequest, _ now: ScreenReading, _ front: Front, _ screen: CGSize, _ p: CGPoint, strict: Bool) -> Outcome? {
        guard let seen = step.seen, seen.pid == now.pid else { return .failed(changed) }
        func there(_ r: ScreenReading) -> [String] {
            let button = under(p, r, r.reachable(at: p, screen: screen), app: front.app)
            return [(button?.texts ?? []).joined(separator: "\n"), button.map { String(r.elements[$0.index].type) } ?? ""] + r.row(at: p, screen: screen)
        }
        let old = there(seen), new = there(now)
        if old.count == new.count, zip(old, new).allSatisfy(alike) { return nil }
        // Beside a download the row never stays the same, so there the second try goes on.
        if !strict, let tried = front.tried, hypot(tried.x - p.x, tried.y - p.y) < 10, old.map({ without(digits, $0) }) == new.map({ without(digits, $0) }) { return nil }
        return .failed(changed)
    }
}
