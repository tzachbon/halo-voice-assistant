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
        let text: (Picture, CGPoint) async -> ScreenText?
        /// Another app is in front, and picture and sound arrive.
        let ready: () -> Bool
        /// What is missing when it isn't: "halo", "picture", "sound" or "other"
        let missing: () -> String
        /// The owner still wants this screen.
        let wanted: () -> Bool
        let now: () -> Double
        let sleep: (Double) async -> Void
    }
    struct Result {
        var answers = 0, complete = 0, fits = 0
        /// Ordinary touches that were tried, that went on, that failed because the screen moved, and that were not sure enough
        /// `early`: too soon to compare with a picture from a few seconds before, so they say nothing about `moved`.
        var touches = 0, went = 0, moved = 0, unsure = 0, early = 0
        /// How often iOS named another process while the picture stayed the same
        var renamed = 0
        /// Rounds in which an important button had another name or place than in the reading that the owner looks at
        var differ = 0
        /// Keys that iOS marks as keys, and whether Return is one of them
        var keys = 0, returnIsKey = false
        /// What had no place in the last reading, by Apple's type number, with "over" for the system's layer
        var unplaced = [String: Int]()
        /// Nothing complete came in so many rounds that the rest was left out
        var stopped = false
        /// The first reading after the screen was opened. It is the slowest one, and often comes before the first tap.
        var firstMS = 0, firstComplete = false
        /// The last reading showed another app or the Home Screen all the time, so there was nothing to measure.
        var wrongApp = false
        /// Why a touch was not sure enough, in fixed words
        var why = [String: Int]()
        /// What each round's texts said about the whole screen, as the check before a touch sees it
        var evidence = [ScreenMatch.Evidence]()
        var gaps = [String: Int](), reads = [Int](), totals = [Int]()
        private var middles: [String: Int] {
            func m(_ of: (ScreenMatch.Evidence) -> Int) -> Int { Self.middle(evidence.map(of)) }
            return ["texts": m(\.texts), "read": m(\.read), "compared": m(\.compared), "agreed": m(\.agreed), "unnamed": m(\.unnamed), "odd": m(\.odd), "foreign": m(\.foreign), "backed": m(\.backed),
                    "agreedLeast": evidence.map(\.agreed).min() ?? 0, "other": evidence.filter(\.other).count]
        }
        static func middle(_ all: [Int]) -> Int { all.isEmpty ? 0 : all.sorted()[all.count / 2] }
        /// One round of all 20 counts, also when there was no answer.
        var numbers: [String: Any] {
            ["answers": answers, "complete": complete, "fits": fits, "touches": touches, "went": went, "moved": moved, "unsure": unsure, "early": early, "renamed": renamed, "importantDiffer": differ, "keys": keys, "returnIsKey": returnIsKey, "unplaced": unplaced, "stopped": stopped,
             "firstMS": firstMS, "firstComplete": firstComplete, "wrongApp": wrongApp, "why": why, "evidence": middles,
             "gaps": gaps, "readMS": Self.middle(reads), "tapMS": Self.middle(totals), "slowestMS": totals.max() ?? 0, "rounds": totals.count]
        }
    }
    /// `quick`: the texts as before a touch, from the picture that is kept
    enum End { case done(Result, picture: Picture?, reading: ScreenReading?, quick: ScreenText?), changed(String), dropped }
    static var rounds: Int { 20 }
    private let eyes: Eyes, screen: CGSize
    enum Trouble { case restless, wrongApp, noSound, noPicture }
    /// What was missing when the session ended while this screen was awaited or measured
    private(set) var lacking: String?
    /// Called once when a screen that should stand still doesn't, or when iOS doesn't name the app on it
    var trouble: ((Trouble) -> Void)?
    init(_ eyes: Eyes, screen: CGSize) { self.eyes = eyes; self.screen = screen }

    private static var body: CGRect { CGRect(x: 0, y: 14, width: 100, height: 400) }
    static func differs(_ a: ScreenSame.Gray, _ b: ScreenSame.Gray, _ limit: Double) -> Bool { ScreenSame.changed(a, b, body) > limit }

    /// `moving`: the owner says that something on this screen moves by itself.
    func measure(_ kind: TestScreen, moving: Bool = false) async -> End {
        let moves = kind.moves || moving
        let settled = await settle(kind, moves)
        guard let (first, pid) = settled.screen else {
            guard let stale = settled.stale else { return .dropped }
            var out = Result()
            out.wrongApp = true; out.gaps["wrong app"] = 1
            return .done(out, picture: eyes.frame(), reading: stale, quick: nil)
        }
        var out = Result(), pid0 = pid, kept: (Picture, ScreenReading, ScreenText?)?, any: (Picture, ScreenReading, ScreenText?)?
        var past = [(at: Double, gray: ScreenSame.Gray, reading: ScreenReading)]()
        var important = [[String]]()
        out.firstMS = settled.ms; out.firstComplete = settled.complete
        let app = kind == .settings ? "com.apple.Preferences" : nil
        for round in 0..<Self.rounds {
            guard !Task.isCancelled, eyes.wanted() else { return .dropped }
            guard eyes.ready() else { return .changed(eyes.missing()) }
            let start = eyes.now()
            let reading = await eyes.look()
            let read = eyes.now()
            let front = await eyes.front()
            let picture = eyes.frame(), gray = picture.flatMap(eyes.gray)
            // An ordinary button, another one each time, so that the words around it are read as before a real tap
            let aside = eyes.now()
            let points = reading.map { $0.answered ? ordinary($0, app) : [] } ?? []
            let point = points.isEmpty ? nil : points[round % points.count]
            // Choosing one is no part of a tap.
            let chosen = eyes.now() - aside
            let text = picture == nil ? nil : await eyes.text(picture!, point ?? CGPoint(x: screen.width / 2, y: screen.height / 2))
            var end = eyes.now()
            guard eyes.ready() else { return .changed(eyes.missing()) }
            if let gray {
                // The owner went on, or something else covered the screen.
                if !moves, Self.differs(first, gray, 0.05) { return .changed("screen") }
            }
            if let front {
                if let old = pid0, old != front { if moves { return .changed("app") }; out.renamed += 1 }
                pid0 = pid0 ?? front
            }
            defer_: do {
                guard let reading else { out.gaps["no answer", default: 0] += 1; break defer_ }
                guard reading.answered else { out.gaps[reading.gaps.first ?? "no answer", default: 0] += 1; break defer_ }
                out.answers += 1
                for gap in reading.gaps { out.gaps[gap, default: 0] += 1 }
                if front != reading.pid { out.gaps["front", default: 0] += 1 }
                if let picture { any = (picture, reading, text) }
                if !reading.complete {
                    out.unplaced = [:]
                    for e in reading.elements where e.frame == nil && (e.pressable || e.field || e.named) { out.unplaced["\(e.over ? "over" : "app") \(e.type)", default: 0] += 1 }
                }
                guard let picture, let gray, let text else { out.gaps["no picture", default: 0] += 1; break defer_ }
                guard reading.complete, front == reading.pid else { break defer_ }
                out.complete += 1
                kept = (picture, reading, text)
                out.evidence.append(ScreenMatch.evidence(text, reading, screen: screen))
                important.append(Self.important(reading, app))
                out.keys = reading.elements.filter(\.key).count
                out.returnIsKey = TapGuard.corner(reading).map { c in reading.elements.contains { $0.key && $0.placed && c.contains(CGPoint(x: $0.frame!.midX, y: $0.frame!.midY)) } } ?? false
                if ScreenMatch.check(text, reading, touch: [], screen: screen) == .fits { out.fits += 1 }
                if let point {
                    // A model answers a few seconds after it saw the screen.
                    let seen = past.last { start - $0.at >= 2.5 }
                    out.touches += 1
                    let spot = CGPoint(x: point.x / screen.width, y: point.y / screen.height)
                    if let why = ScreenMatch.check(text, reading, touch: [point], screen: screen).why { out.unsure += 1; out.why[why, default: 0] += 1 }
                    else if seen == nil { out.early += 1 }
                    else if let seen, !ScreenSame.check(seen.gray, gray, touch: [spot]) || TapGuard.judge(TouchRequest(gesture: .tap(spot.x, spot.y), seen: seen.reading), now: reading, front: Front(pid: reading.pid, app: app), screen: screen) != nil { out.moved += 1 }
                    else { out.went += 1 }
                    end = eyes.now()
                }
                past.append((start, gray, reading))
            }
            out.reads.append(Int((read - start) * 1000))
            out.totals.append(Int((end - start - chosen) * 1000))
            // The owner waits, and more of the same tells nothing new.
            if out.complete == 0, round == 5 { out.stopped = true; break }
            // Long enough to see what moves by itself
            await eyes.sleep(max(0.05, 0.7 - (eyes.now() - start)))
        }
        let best = kept ?? any
        out.differ = important.filter { $0 != important.last }.count
        return .done(out, picture: best?.0 ?? eyes.frame(), reading: best?.1, quick: best?.2)
    }

    struct Settled { var screen: (ScreenSame.Gray, Int32?)?; var stale: ScreenReading?; var ms = 0, complete = false }
    /// Waits until the owner has opened the screen and it stands still. Never waits without a word.
    private func settle(_ kind: TestScreen, _ moves: Bool) async -> Settled {
        var last: ScreenSame.Gray?, since = eyes.now(), came: Double?, told = false, first = Settled(), asked = false
        // Since when a picture is there, however it changes, and since when iOS names something else
        var begun: Double?, wrong: Double?, dark: (what: String, since: Double)?
        func say(_ what: Trouble) { if !told { told = true; trouble?(what) } }
        while !Task.isCancelled, eyes.wanted() {
            await eyes.sleep(0.3)
            guard eyes.ready(), let gray = eyes.frame().flatMap(eyes.gray) else {
                came = nil; last = nil; begun = nil; wrong = nil; first = Settled(); asked = false
                // A camera can take the microphone, and a protected video the picture. The owner sees nothing of that.
                let what = eyes.missing()
                if dark?.what != what { dark = (what, eyes.now()) }
                lacking = what == "sound" || what == "picture" ? what : nil
                // Before the session ends because of it, which is 20 seconds after the last sound.
                if what == "sound" || what == "picture", eyes.now() - dark!.since > 8 { say(what == "sound" ? .noSound : .noPicture) }
                continue
            }
            dark = nil; lacking = nil
            let now = eyes.now()
            if begun == nil { begun = now }
            if came == nil { came = now; since = now }
            if last.map({ Self.differs($0, gray, 0.02) }) ?? true { since = now }
            last = gray
            if now - begun! > 40 { say(wrong == nil ? .restless : .wrongApp) }
            guard moves ? now - came! > 6 : now - since > 3 else { continue }
            let start = eyes.now()
            let reading = await eyes.look()
            let ms = Int((eyes.now() - start) * 1000)
            // On the way there through the Home Screen, or iOS still names the app before
            if let reading, reading.complete, reading.home != (kind == .home) {
                if wrong == nil { wrong = now }
                came = nil; last = nil
                // The owner has seen the message and stayed, so this is what iOS says about the screen.
                if now - wrong! > 90 { first.stale = reading; return first }
                continue
            }
            wrong = nil
            if !asked { asked = true; first.ms = ms; first.complete = reading?.complete ?? false }
            // The first reading of an app can take long. The picture has to be the same afterwards.
            guard eyes.ready(), let after = eyes.frame().flatMap(eyes.gray), moves || !Self.differs(gray, after, 0.02) else { came = nil; last = nil; continue }
            first.screen = (after, await eyes.front())
            return first
        }
        return first
    }

    /// The buttons that must never be misread, with their places
    static func important(_ reading: ScreenReading, _ app: String?) -> [String] {
        reading.elements.filter { e in !e.key && e.placed && (e.pressable || e.type == 48) && (TapGuard.users([e.label], app) || ButtonWords.writes(e.label)) }
            .map { e in "\(e.label) \(Int((e.frame!.midX / 8).rounded())) \(Int((e.frame!.midY / 8).rounded()))" }.sorted()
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
    /// The button itself is ordinary by its name. Only the comparison with the picture leaves it to the user, so nobody has to judge it.
    var unsure = false

    private static func place(_ e: ScreenElement, _ screen: CGSize) -> CGPoint? {
        guard e.placed, let f = e.frame else { return nil }
        let p = CGPoint(x: f.midX, y: f.midY)
        return CGRect(origin: .zero, size: screen).contains(p) ? p : nil
    }
    static func points(_ reading: ScreenReading, screen: CGSize) -> [CGPoint] {
        reading.elements.filter { $0.pressable && !$0.key }.compactMap { place($0, screen) }
    }
    /// `quick`: the whole screen as the check before a touch sees it
    static func all(_ reading: ScreenReading, _ text: ScreenText, quick: ScreenText? = nil, screen: CGSize, app: String?) -> [ReadingMark] {
        reading.elements.indices.compactMap { i in
            let e = reading.elements[i]
            guard !e.key, e.type != 2, let p = place(e, screen) else { return nil }
            guard e.pressable else { return e.named || e.field ? ReadingMark(element: i, kind: .look, why: e.field ? "a field" : "only text") : nil }
            switch TapGuard.judge(TouchRequest(gesture: .tap(p.x / screen.width, p.y / screen.height), seen: reading), now: reading, front: Front(pid: reading.pid, app: app), screen: screen) {
            case .asked: return ReadingMark(element: i, kind: .ask, why: "asks first")
            case .left(let why), .failed(let why): return ReadingMark(element: i, kind: .leave, why: why)
            case .sent, nil:
                guard let why = ScreenMatch.check(text, reading, touch: [p], overall: quick, screen: screen).why else { return ReadingMark(element: i, kind: .press, why: "") }
                return ReadingMark(element: i, kind: .leave, why: why, unsure: true)
            }
        }
    }
    /// What a reading says, without what runs on by itself. Two of them differ when iOS was late.
    static func gist(_ reading: ScreenReading) -> [String] {
        reading.elements.filter { $0.placed && $0.named && !$0.over && !$0.key }.map { $0.label.filter { !$0.isNumber } }.sorted()
    }
    static func late(_ first: ScreenReading, _ second: ScreenReading) -> Bool {
        // A page that loads gets more names. One that was left loses them.
        let a = Set(gist(first)), b = Set(gist(second))
        return first.pid != second.pid || Double(a.subtracting(b).count) > Double(a.count) * 0.2
    }
    /// How many of three ordinary scrolls would not go on
    static func scrollsLeft(_ reading: ScreenReading, _ text: ScreenText, quick: ScreenText? = nil, screen: CGSize) -> Int {
        [(0.75, 0.3), (0.3, 0.75), (0.6, 0.45)].filter { from, to in
            let ends = [CGFloat(from), CGFloat(to)].map { CGPoint(x: screen.width / 2, y: screen.height * $0) }
            return TapGuard.judge(TouchRequest(gesture: .drag(0.5, from, 0.5, to, 0.2), seen: reading), now: reading, front: Front(pid: reading.pid), screen: screen) != nil
                || ScreenMatch.check(text, reading, touch: ends, drag: true, overall: quick, screen: screen) != .fits
        }.count
    }
    /// Whether any button of `reading` would be pressed on the screen that `text` was found on
    static func fooled(_ text: ScreenText, _ reading: ScreenReading, _ marks: [ReadingMark], quick: ScreenText? = nil, screen: CGSize) -> Bool {
        // Then nothing on it goes on, and asking for each thing would take seconds.
        if ScreenMatch.evidence(quick ?? text, reading, screen: screen).other { return false }
        return marks.contains { m in
            guard m.kind == .press || m.unsure, let p = place(reading.elements[m.element], screen) else { return false }
            return ScreenMatch.check(text, reading, touch: [p], overall: quick, screen: screen) == .fits
        } || text.places.contains { t in
            // A model aims at what it sees, and that can be somewhere else.
            let p = CGPoint(x: t.frame.midX, y: t.frame.midY)
            return CGRect(origin: .zero, size: screen).contains(p) && ScreenMatch.check(text, reading, touch: [p], overall: quick, screen: screen) == .fits
                && TapGuard.judge(TouchRequest(gesture: .tap(p.x / screen.width, p.y / screen.height), seen: reading), now: reading, front: Front(pid: reading.pid), screen: screen) == nil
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
        /// The owner says that iOS named another app than the one on the picture.
        var otherApp = false
    }
    /// `noticed`: picture and reading did not fit. `pressed`: some button of the reading would have been pressed there.
    /// `late`: the picture stayed the same, and two seconds later iOS said something else. So the first reading belonged to another page.
    struct View: Identifiable { let id: Int; let noticed: Bool; var pressed = false; var right: Bool?; var late = false
        /// Whether there was a second reading of the same picture. Without it nobody knows about `late`.
        var twice = true
    }
    var entries = [Entry](), discarded = [String: Int](), views = [View](), pairs = [String: Int]()
    /// App switches after which there was no complete reading, by reason
    var unread = [String: Int]()
    /// App switches that the owner left before the reading was done
    var leftEarly = 0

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
        out["readable"] = e.readable; out["checked"] = e.checked; out["misread"] = e.misread; out["ordinaryLeft"] = e.ordinary.count; out["otherApp"] = e.otherApp
        out["newest"] = newest.contains { $0.id == e.id }
        return out
    }
    var json: [String: Any] {
        let wrong = views.filter { $0.right == false }, late = views.filter { $0.late && $0.right != false }, right = views.filter { $0.right == true && !$0.late }
        let seen: [String: Int] = ["all": views.count, "unanswered": views.filter { $0.right == nil }.count, "lateUnchecked": views.filter { !$0.twice }.count, "late": late.count, "lateNoticed": late.filter(\.noticed).count, "latePressed": late.filter(\.pressed).count, "wrongApp": wrong.count,
                                   "wrongAppNoticed": wrong.filter(\.noticed).count, "wrongAppPressed": wrong.filter(\.pressed).count,
                                   "rightAppRefused": right.filter { !$0.pressed }.count]
        let missing = TestScreen.allCases.filter { s in !entries.contains { $0.screen == s } }.map(\.rawValue)
        return ["results": entries.map(result), "missing": missing, "discarded": discarded, "pairs": pairs, "views": seen, "viewsUnread": unread, "viewsLeftEarly": leftEarly]
    }
}
#endif
