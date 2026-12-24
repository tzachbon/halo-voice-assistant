#if DEBUG
import Foundation

/// The screens of the reading test. The owner prepares one, picks it by name and then opens it.
enum TestScreen: String, CaseIterable, Identifiable, Sendable {
    case settings, messages, whatsapp, mail, photos, calendar, checkout, cart, hebrew, home, alert, slider
    // Counted apart, because little on them can confirm a reading
    case map, game, camera, video, photo
    var id: String { rawValue }
    var extra: Bool { [.map, .game, .camera, .video, .photo].contains(self) }
    var moves: Bool { [.map, .game, .camera, .video].contains(self) }
    var title: String {
        switch self {
        case .settings: return "Settings"
        case .messages: return "Messages, a chat with the keyboard open"
        case .whatsapp: return "WhatsApp, a chat"
        case .mail: return "Mail, the inbox"
        case .photos: return "Photos, one photo open"
        case .calendar: return "Calendar"
        case .checkout: return "Safari, the checkout page of a shop"
        case .cart: return "A shop or food app with a cart"
        case .hebrew: return "An app in Hebrew"
        case .home: return "Home Screen with a widget"
        case .alert: return "A system question over another app"
        case .slider: return "An app with a slider or a button without a name"
        case .map: return "A map"
        case .game: return "A simple game"
        case .camera: return "Camera"
        case .video: return "A video"
        case .photo: return "A photo with text in it"
        }
    }
}

/// Reads one screen 20 times, the way a real tap would, and counts. Knows nothing of Apple's frameworks, so it is tested without a phone.
@MainActor final class ReadingRun<Picture> {
    struct Eyes {
        let look: () async -> ScreenReading?
        /// The process in front, asked again as before a tap
        let front: () async -> Int32?
        let frame: () -> Picture?
        let gray: (Picture) -> ScreenSame.Gray?
        /// Where text is, and the words around the point
        let text: (Picture, CGPoint?) async -> ScreenText?
        /// Another app is in front, and picture and sound arrive.
        let ready: () -> Bool
        /// The owner still wants this screen.
        let wanted: () -> Bool
        let now: () -> Double
        let sleep: (Double) async -> Void
    }
    struct Result {
        var answers = 0, complete = 0, fits = 0
        /// Ordinary touches that were tried, that went on, that failed because the screen moved, and that were not sure enough
        var touches = 0, went = 0, moved = 0, unsure = 0
        /// How often iOS named another process while the picture stayed the same
        var renamed = 0
        var gaps = [String: Int](), reads = [Int](), totals = [Int]()
        static func middle(_ all: [Int]) -> Int { all.isEmpty ? 0 : all.sorted()[all.count / 2] }
        /// One round of all 20 counts, also when there was no answer.
        var numbers: [String: Any] {
            ["answers": answers, "complete": complete, "fits": fits, "touches": touches, "went": went, "moved": moved, "unsure": unsure, "renamed": renamed,
             "gaps": gaps, "readMS": Self.middle(reads), "tapMS": Self.middle(totals), "slowestMS": totals.max() ?? 0, "rounds": totals.count]
        }
    }
    enum End { case done(Result, picture: Picture?, reading: ScreenReading?), changed, dropped }
    static var rounds: Int { 20 }
    private let eyes: Eyes, screen: CGSize
    /// Called once when a screen that should stand still doesn't
    var restless: (() -> Void)?
    init(_ eyes: Eyes, screen: CGSize) { self.eyes = eyes; self.screen = screen }

    private static var body: CGRect { CGRect(x: 0, y: 14, width: 100, height: 400) }
    static func differs(_ a: ScreenSame.Gray, _ b: ScreenSame.Gray, _ limit: Double) -> Bool { ScreenSame.changed(a, b, body) > limit }

    /// `moving`: the owner says that something on this screen moves by itself.
    func measure(_ kind: TestScreen, moving: Bool = false) async -> End {
        let moves = kind.moves || moving
        guard let (first, pid) = await settle(kind, moves) else { return .dropped }
        var out = Result(), pid0 = pid, kept: (Picture, ScreenReading)?, any: (Picture, ScreenReading)?
        var past = [(at: Double, gray: ScreenSame.Gray, reading: ScreenReading)]()
        let app = kind == .settings ? "com.apple.Preferences" : nil
        for round in 0..<Self.rounds {
            guard !Task.isCancelled, eyes.wanted() else { return .dropped }
            guard eyes.ready() else { return .changed }
            let start = eyes.now()
            let reading = await eyes.look()
            let read = eyes.now()
            let front = await eyes.front()
            let picture = eyes.frame(), gray = picture.flatMap(eyes.gray)
            // An ordinary button, another one each time, so that the words around it are read as before a real tap
            let aside = eyes.now()
            let points = reading.map { ordinary($0, app) } ?? []
            let point = points.isEmpty ? nil : points[round % points.count]
            // Choosing one is no part of a tap.
            let chosen = eyes.now() - aside
            let text = picture == nil ? nil : await eyes.text(picture!, point)
            var end = eyes.now()
            guard eyes.ready() else { return .changed }
            if let gray {
                // The owner went on, or something else covered the screen.
                if !moves, Self.differs(first, gray, 0.05) { return .changed }
            }
            if let front {
                if let old = pid0, old != front { if moves { return .changed }; out.renamed += 1 }
                pid0 = pid0 ?? front
            }
            defer_: do {
                guard let reading else { out.gaps["no answer", default: 0] += 1; break defer_ }
                out.answers += 1
                for gap in reading.gaps { out.gaps[gap, default: 0] += 1 }
                if front != reading.pid { out.gaps["front", default: 0] += 1 }
                if let picture { any = (picture, reading) }
                guard let picture, let gray, let text else { out.gaps["no picture", default: 0] += 1; break defer_ }
                guard reading.complete, front == reading.pid else { break defer_ }
                out.complete += 1
                kept = (picture, reading)
                if ScreenMatch.check(text, reading, touch: [], screen: screen) == .fits { out.fits += 1 }
                if let point {
                    // A model answers a few seconds after it saw the screen.
                    let seen = past.last { start - $0.at >= 2.5 }
                    out.touches += 1
                    let spot = CGPoint(x: point.x / screen.width, y: point.y / screen.height)
                    if ScreenMatch.check(text, reading, touch: [point], screen: screen) != .fits { out.unsure += 1 }
                    else if let seen, !ScreenSame.check(seen.gray, gray, touch: [spot]) || TapGuard.judge(TouchRequest(gesture: .tap(spot.x, spot.y), seen: seen.reading), now: reading, front: Front(pid: reading.pid, app: app), screen: screen) != nil { out.moved += 1 }
                    else { out.went += 1 }
                    end = eyes.now()
                }
                past.append((start, gray, reading))
            }
            out.reads.append(Int((read - start) * 1000))
            out.totals.append(Int((end - start - chosen) * 1000))
            // Long enough to see what moves by itself
            await eyes.sleep(max(0.05, 0.7 - (eyes.now() - start)))
        }
        let best = kept ?? any
        return .done(out, picture: best?.0 ?? eyes.frame(), reading: best?.1)
    }

    /// Waits until the owner has opened the screen and it stands still.
    private func settle(_ kind: TestScreen, _ moves: Bool) async -> (ScreenSame.Gray, Int32?)? {
        var last: ScreenSame.Gray?, since = eyes.now(), came: Double?, told = false
        while !Task.isCancelled, eyes.wanted() {
            await eyes.sleep(0.3)
            guard eyes.ready(), let gray = eyes.frame().flatMap(eyes.gray) else { came = nil; last = nil; continue }
            let now = eyes.now()
            if came == nil { came = now; since = now }
            if last.map({ Self.differs($0, gray, 0.02) }) ?? true { since = now }
            last = gray
            if !moves, !told, now - came! > 40 { told = true; restless?() }
            guard moves ? now - came! > 6 : now - since > 3 else { continue }
            let reading = await eyes.look()
            // On the way there through the Home Screen, or not there yet
            if let reading, reading.complete, reading.home != (kind == .home) { came = nil; last = nil; continue }
            // The first reading of an app can take long. The picture has to be the same afterwards.
            guard eyes.ready(), let after = eyes.frame().flatMap(eyes.gray), moves || !Self.differs(gray, after, 0.02) else { came = nil; last = nil; continue }
            return (after, await eyes.front())
        }
        return nil
    }

    private func ordinary(_ reading: ScreenReading, _ app: String?) -> [CGPoint] {
        let all = ReadingMark.points(reading, screen: screen)
        // A long page has hundreds. A few from everywhere are enough.
        return stride(from: 0, to: all.count, by: max(1, all.count / 12)).map { all[$0] }.filter { p in
            TapGuard.judge(TouchRequest(gesture: .tap(p.x / screen.width, p.y / screen.height), seen: reading), now: reading, front: Front(pid: reading.pid, app: app), screen: screen) == nil
        }
    }
}

/// What Halo would do with one thing on a screen
struct ReadingMark: Sendable {
    /// `look` is no button: a text or a field that the owner can inspect
    enum Kind: Sendable { case press, ask, leave, look }
    let element: Int, kind: Kind, why: String

    private static func place(_ e: ScreenElement, _ screen: CGSize) -> CGPoint? {
        guard e.placed, let f = e.frame else { return nil }
        let p = CGPoint(x: f.midX, y: f.midY)
        return CGRect(origin: .zero, size: screen).contains(p) ? p : nil
    }
    static func points(_ reading: ScreenReading, screen: CGSize) -> [CGPoint] {
        reading.elements.filter { $0.pressable && !$0.key }.compactMap { place($0, screen) }
    }
    static func all(_ reading: ScreenReading, _ text: ScreenText, screen: CGSize, app: String?) -> [ReadingMark] {
        reading.elements.indices.compactMap { i in
            let e = reading.elements[i]
            guard !e.key, e.type != 2, let p = place(e, screen) else { return nil }
            guard e.pressable else { return e.named || e.field ? ReadingMark(element: i, kind: .look, why: e.field ? "a field" : "only text") : nil }
            switch TapGuard.judge(TouchRequest(gesture: .tap(p.x / screen.width, p.y / screen.height), seen: reading), now: reading, front: Front(pid: reading.pid, app: app), screen: screen) {
            case .asked: return ReadingMark(element: i, kind: .ask, why: "asks first")
            case .left(let why), .failed(let why): return ReadingMark(element: i, kind: .leave, why: why)
            case .sent, nil:
                switch ScreenMatch.check(text, reading, touch: [p], screen: screen) {
                case .fits: return ReadingMark(element: i, kind: .press, why: "")
                case .other: return ReadingMark(element: i, kind: .leave, why: "picture and reading differ")
                case .unknown(let why): return ReadingMark(element: i, kind: .leave, why: why)
                }
            }
        }
    }
    /// How many of three ordinary scrolls would not go on
    static func scrollsLeft(_ reading: ScreenReading, _ text: ScreenText, screen: CGSize) -> Int {
        [(0.75, 0.3), (0.3, 0.75), (0.6, 0.45)].filter { from, to in
            let ends = [from, to].map { CGPoint(x: screen.width / 2, y: screen.height * $0) }
            return TapGuard.judge(TouchRequest(gesture: .drag(0.5, from, 0.5, to, 0.2), seen: reading), now: reading, front: Front(pid: reading.pid), screen: screen) != nil
                || ScreenMatch.check(text, reading, touch: ends, screen: screen) != .fits
        }.count
    }
    /// Whether any button of `reading` would be pressed on the screen that `text` was found on
    static func fooled(_ text: ScreenText, _ reading: ScreenReading, _ marks: [ReadingMark], screen: CGSize) -> Bool {
        marks.contains { m in
            guard m.kind == .press, let p = place(reading.elements[m.element], screen) else { return false }
            return ScreenMatch.check(text, reading, touch: [p], screen: screen) == .fits
        }
    }
}

/// Everything that goes into the file: counts, times and fixed words. Never a name or a text from a screen.
struct ReadingLog {
    struct Entry: Identifiable {
        let id: Int, screen: TestScreen
        var numbers: [String: Any]
        var readable: Bool
        /// Set by the owner. Until `checked`, nobody has looked, and zero says nothing.
        var checked = false, misread = 0, ordinary = Set<Int>()
    }
    struct View: Identifiable { let id: Int; let noticed: Bool; var right: Bool? }
    var entries = [Entry](), discarded = [String: Int](), views = [View](), pairs = [String: Int]()

    @discardableResult mutating func add(_ screen: TestScreen, _ numbers: [String: Any], readable: Bool) -> Int {
        let id = (entries.last?.id ?? 0) + 1
        entries.append(Entry(id: id, screen: screen, numbers: numbers, readable: readable))
        return id
    }
    /// The newest result of each screen
    var newest: [Entry] { TestScreen.allCases.compactMap { s in entries.last { $0.screen == s } } }

    private func result(_ e: Entry) -> [String: Any] {
        var out = e.numbers
        out["id"] = e.id; out["screen"] = e.screen.rawValue; out["extra"] = e.screen.extra
        out["readable"] = e.readable; out["checked"] = e.checked; out["misread"] = e.misread; out["ordinaryLeft"] = e.ordinary.count
        out["newest"] = newest.contains { $0.id == e.id }
        return out
    }
    var json: [String: Any] {
        let wrong = views.filter { $0.right == false }, right = views.filter { $0.right == true }
        let seen: [String: Int] = ["all": views.count, "unanswered": views.count - wrong.count - right.count, "wrongApp": wrong.count,
                                   "wrongAppNoticed": wrong.filter(\.noticed).count, "rightAppRefused": right.filter(\.noticed).count]
        let missing = TestScreen.allCases.filter { s in !entries.contains { $0.screen == s } }.map(\.rawValue)
        return ["results": entries.map(result), "missing": missing, "discarded": discarded, "pairs": pairs, "views": seen]
    }
}
#endif
