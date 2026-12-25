import Foundation

/// Halo's check in front of every touch and every key. It reads the screen, compares the reading with the picture, and asks `TapGuard`.
/// Knows nothing of Apple's frameworks, so it is tested without a phone.
@MainActor final class TouchCheck<Picture> {
    struct Eyes {
        let look: () async -> ScreenReading?
        /// The process in front, asked again after the slow reading
        let front: () async -> Int32?
        /// The identifier of the app that a process belongs to
        let app: (Int32) async -> String?
        let frame: () -> Picture?
        let gray: (Picture) -> ScreenSame.Gray?
        let text: (Picture, CGPoint) async -> ScreenText?
        /// Changes with every switch of the app that somebody noticed
        let view: () -> UInt64
        let sleep: (Double) async -> Void
    }
    static var other: String { "iOS names another app than the one in the picture" }
    static var covered: String { "the screen changed after the picture" }
    private let eyes: Eyes, screen: CGSize, rightToLeft: Bool
    init(_ eyes: Eyes, screen: CGSize, rightToLeft: Bool = false) { self.eyes = eyes; self.screen = screen; self.rightToLeft = rightToLeft }

    /// The model's own picture, and what iOS said about it at that time
    private var seen: (gray: ScreenSame.Gray?, reading: Task<ScreenReading?, Never>)?
    /// The field that Halo itself tapped or typed in since that picture. The keyboard has changed the page since then.
    private var field = [String]()
    private var tried: CGPoint?
    private var apps = [Int32: String]()
    /// The page of the last question. The yes is about this one.
    private var asked: (gray: ScreenSame.Gray, reading: ScreenReading)?
    /// Whether the last touch only took back a letter, and in which view
    private var erased: UInt64?

    /// A model gets this picture now.
    func saw(_ picture: Picture) {
        let look = eyes.look
        field = []
        seen = (eyes.gray(picture), Task { await look() })
    }

    /// Nil: go on, and at once. Nothing is awaited after the last look.
    func judge(_ gesture: Gesture, flagged: Bool = false, agreed: Draft? = nil) async -> Outcome? {
        if gesture.navigation { return nil }
        // Sixty letters would take a minute, if each of them were checked. The first one was.
        if gesture == .erase, let erased, erased == eyes.view() { return nil }
        erased = nil
        var stop: Outcome?
        // A page that is still opening is read again before anyone hears about it.
        for round in 0..<3 {
            if round > 0 { await eyes.sleep(0.35) }
            stop = await once(gesture, flagged, agreed)
            guard !Task.isCancelled, stop == .left(TapGuard.unread) || stop == .left(Self.other) || stop == .failed(TapGuard.unfocused) else { break }
        }
        if stop == nil, gesture == .erase { erased = eyes.view() }
        return stop
    }

    private func once(_ gesture: Gesture, _ flagged: Bool, _ agreed: Draft?) async -> Outcome? {
        // ponytail: ChatGPT's live model has no picture of its own here, so for it only the newest screen counts. Goes away with Halo's own call (T5).
        let before = agreed == nil ? await seen?.reading.value : asked?.reading, picturedBefore = agreed == nil ? seen?.gray : asked?.gray, fresh = agreed == nil && seen == nil
        guard let now = await eyes.look(), now.complete else { return .left(TapGuard.unread) }
        // iOS can switch apps behind a slow reading.
        guard let front = await eyes.front(), front == now.pid else { return .left(TapGuard.unread) }
        let view = eyes.view()
        if apps[front] == nil { apps[front] = await eyes.app(front) }
        guard let picture = eyes.frame(), let gray = eyes.gray(picture) else { return .failed("there is no picture of the screen") }

        // 1. Do picture and reading show the same screen?
        let focus = TapGuard.focus(now)
        var points = [CGPoint](), drag = false, back = false
        switch gesture {
        case let .tap(x, y), let .hold(x, y, _): points = [CGPoint(x: x * screen.width, y: y * screen.height)]
        case let .drag(x, y, a, b, _):
            drag = true
            points = [CGPoint(x: x * screen.width, y: y * screen.height), CGPoint(x: a * screen.width, y: b * screen.height)]
            back = TapGuard.back(points[0], points[1], screen, rightToLeft)
        default:
            guard let place = now.elements.first(where: { $0.focused && $0.field })?.frame else { return .failed(TapGuard.unfocused) }
            points = [CGPoint(x: place.midX, y: place.midY)]
        }
        // The way back from the edge presses nothing on the page.
        if !back {
            guard let text = await eyes.text(picture, points[0]) else { return .left(TapGuard.unread) }
            switch ScreenMatch.check(text, now, touch: points, drag: drag, screen: screen) {
            case .fits: break
            case .other: return .left(Self.other)
            case .unknown(let why): return .left(why)
            }
        }

        // 2. What would it press? From here on nothing waits.
        let own = gesture.types && !focus.isEmpty && field == focus
        let known = fresh || own ? now : before
        let step = TouchRequest(gesture: gesture, flagged: flagged, seen: known, agreed: agreed)
        let stop = TapGuard.judge(step, now: now, front: Front(pid: front, app: apps[front], tried: tried, rightToLeft: rightToLeft), screen: screen)
        if case .asked = stop {
            asked = (gray, now)
        }
        if stop == .failed(TapGuard.changed) { tried = points[0] }
        if let stop { return stop }

        // 3. Is it still the screen that the model saw?
        guard eyes.view() == view, let last = eyes.frame().flatMap(eyes.gray) else { return .failed(Self.covered) }
        if !drag {
            let spots = points.map { CGPoint(x: $0.x / screen.width, y: $0.y / screen.height) }
            let again = flagged || agreed != nil ? nil : tried.map { CGPoint(x: $0.x / screen.width, y: $0.y / screen.height) }
            guard [own ? nil : picturedBefore, gray].compactMap({ $0 }).allSatisfy({ ScreenSame.check($0, last, touch: spots, retry: again) }) else {
                tried = points[0]
                return .failed(Self.covered)
            }
        }
        tried = nil
        if gesture.types { field = focus } else if !drag { field = TapGuard.field(at: points[0], now, screen) }
        return nil
    }

    /// The whole text, because the user answers for all of it.
    func question(_ draft: Draft) -> String {
        let place = draft.heading.split(separator: "\n").joined(separator: ", "), app = asked?.reading.elements.first { $0.type == 2 && $0.named }?.label
        return "Send this\(app.map { " in " + $0 } ?? ""): “\(draft.text)”. " + (place.isEmpty ? "Halo can’t see who gets it." : "At the top of the page: \(place).")
    }
}
