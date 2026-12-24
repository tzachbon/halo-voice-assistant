#if DEBUG
import SwiftUI
import UserNotifications

/// Development builds only. Measures whether Halo can read the buttons on this phone. It talks to no service and taps nothing.
/// The owner opens one screen after the other, and each is read 20 times once it stands still. Pictures and names stay in memory
/// until the page is closed. Only counts and times are written, to Documents/reading.json.
@MainActor final class ReadingTest: ObservableObject {
    struct Shot: Identifiable { let id: Int; let image: CGImage; let gray: ScreenSame.Gray; let text: ScreenText; let reading: ScreenReading; let marks: [Mark] }
    enum Kind: String { case press, ask, leave }
    struct Mark { let element: Int; let kind: Kind; let why: String }
    static let shared = ReadingTest()
    static let times = 20
    @Published private(set) var shots = [Shot]()
    @Published private(set) var status = "Not started"
    /// Marked by the owner on the pictures: ordinary things that Halo would leave to them, by screen and element
    @Published var ordinary = [Int: Set<Int>]() { didSet { save() } }
    /// Important buttons with a wrong name or none, by screen
    @Published var misread = [Int: Int]() { didSet { save() } }
    private var numbers = [Int: [String: Any]]()
    /// Views that were looked at once, and how many of them iOS named wrongly
    private var views = 0, stale = 0
    var screen: CGSize { UIScreen.main.bounds.size }

    func forget() {
        shots = []; ordinary = [:]; misread = [:]; numbers = [:]; views = 0; stale = 0
        status = "Not started"
    }

    func run(_ look: @escaping () async -> ScreenReading?, frame: @escaping () -> CGImage?, ready: @escaping () -> Bool) async {
        var last: ScreenSame.Gray?, done: ScreenSame.Gray?, since = 0.0, checked = false, arrived = 0.0, pid: Int32 = 0
        while !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(300))
            guard ready(), let image = frame(), let gray = ScreenSame.Gray(image) else { since = now; continue }
            if last.map({ ScreenSame.changed($0, gray, .init(x: 0, y: 14, width: 100, height: 400)) > 0.02 }) ?? true { since = now; checked = false }
            last = gray
            let still = now - since
            if still > 1.5, !checked {
                checked = true
                await glance(look, frame)
            }
            // A video or a game never stands still. It gets its turn after 15 seconds.
            if still < 0.4, pid == 0 { arrived = now; pid = 1 }
            let moving = pid == 1 && now - arrived > 15
            guard still > 4 || moving else { continue }
            pid = 0
            if let done, ScreenSame.changed(done, gray, .init(x: 0, y: 14, width: 100, height: 400)) < 0.05 { continue }
            await sample(look, frame)
            done = frame().flatMap(ScreenSame.Gray.init) ?? gray
            // The notification covers the top for a while.
            try? await Task.sleep(for: .seconds(8))
        }
    }
    private var now: Double { ProcessInfo.processInfo.systemUptime }

    /// One comparison after each change, to notice when iOS still names the app before.
    private func glance(_ look: () async -> ScreenReading?, _ frame: () -> CGImage?) async {
        guard let reading = await look(), reading.complete, let image = frame(),
              let text = await ScreenText.read(image, screen: screen, words: false) else { return }
        views += 1
        if ScreenMatch.check(text, reading, touch: [], screen: screen) == .other { stale += 1 }
        save()
    }

    private func sample(_ look: () async -> ScreenReading?, _ frame: () -> CGImage?) async {
        let id = (shots.last?.id ?? 0) + 1
        status = "Reading screen \(id)"
        var whole = 0, fits = 0, same = 0, answers = 0, gaps = [String: Int](), reads = [Int](), finds = [Int](), totals = [Int]()
        var kept: (CGImage, ScreenReading)?, before: ScreenSame.Gray?
        for _ in 0..<Self.times {
            guard !Task.isCancelled else { return }
            let start = now
            let reading = await look()
            let read = now
            guard let reading else { gaps["no answer", default: 0] += 1; continue }
            answers += 1
            reads.append(ms(read - start))
            for gap in reading.gaps { gaps[gap, default: 0] += 1 }
            guard let image = frame(), let text = await ScreenText.read(image, screen: screen, words: false) else { gaps["no picture", default: 0] += 1; continue }
            finds.append(ms(now - read))
            totals.append(ms(now - start))
            if reading.complete { whole += 1; kept = (image, reading) }
            if ScreenMatch.check(text, reading, touch: [], screen: screen) == .fits { fits += 1 }
            if let gray = ScreenSame.Gray(image) {
                if let before, ScreenSame.check(before, gray, touch: []) { same += 1 }
                before = gray
            }
        }
        var out: [String: Any] = ["answers": answers, "complete": whole, "fits": fits, "sameAsBefore": same, "gaps": gaps,
            "readMS": middle(reads), "findMS": middle(finds), "totalMS": middle(totals), "slowestMS": totals.max() ?? 0]
        if let (image, reading) = kept, let gray = ScreenSame.Gray(image) {
            let start = now
            let text = await ScreenText.read(image, screen: screen, words: true) ?? ScreenText(places: [])
            out["wordsMS"] = ms(now - start)
            let marks = self.marks(reading, text)
            out["elements"] = reading.elements.count
            out["named"] = reading.elements.filter(\.named).count
            out["press"] = marks.filter { $0.kind == .press }.count
            out["ask"] = marks.filter { $0.kind == .ask }.count
            out["leave"] = marks.filter { $0.kind == .leave }.count
            out["scrollsLeft"] = scrolls(reading)
            shots.append(Shot(id: id, image: image, gray: gray, text: text, reading: reading, marks: marks))
        }
        numbers[id] = out
        save()
        status = "Screen \(id) is done. Open the next one."
        let content = UNMutableNotificationContent()
        content.title = "Reading test"; content.body = status
        try? await UNUserNotificationCenter.current().add(.init(identifier: "halo-reading", content: content, trigger: nil))
    }

    private func judge(_ g: Gesture, _ reading: ScreenReading) -> Outcome? {
        TapGuard.judge(TouchRequest(gesture: g, seen: reading), now: reading, front: Front(pid: reading.pid), screen: screen)
    }
    /// What Halo would do with each thing that can be pressed
    private func marks(_ reading: ScreenReading, _ text: ScreenText) -> [Mark] {
        let whole = CGRect(origin: .zero, size: screen)
        return reading.elements.indices.compactMap { i in
            let e = reading.elements[i]
            guard e.pressable, !e.key, let f = e.frame, f.width > 0, f.height > 0 else { return nil }
            let p = CGPoint(x: f.midX, y: f.midY)
            guard whole.contains(p) else { return nil }
            switch judge(.tap(p.x / screen.width, p.y / screen.height), reading) {
            case .asked: return Mark(element: i, kind: .ask, why: "asks first")
            case .left(let why), .failed(let why): return Mark(element: i, kind: .leave, why: why)
            case .sent, nil:
                switch ScreenMatch.check(text, reading, touch: [p], screen: screen) {
                case .fits: return Mark(element: i, kind: .press, why: "")
                case .other: return Mark(element: i, kind: .leave, why: "picture and reading differ")
                case .unknown(let why): return Mark(element: i, kind: .leave, why: why)
                }
            }
        }
    }
    private func scrolls(_ reading: ScreenReading) -> Int {
        [Gesture.drag(0.5, 0.75, 0.5, 0.3, 0.2), .drag(0.5, 0.3, 0.5, 0.75, 0.2), .drag(0.5, 0.6, 0.5, 0.45, 0.2)].filter { judge($0, reading) != nil }.count
    }
    /// Every picture with the reading of every other screen. None of them may pass.
    private func pairs() -> (tried: Int, passed: Int, pressed: Int) {
        var tried = 0, passed = 0, pressed = 0
        for a in shots { for b in shots where a.id != b.id {
            tried += 1
            guard ScreenMatch.check(a.text, b.reading, touch: [], screen: screen) != .other else { continue }
            passed += 1
            // What counts is whether a touch would go on.
            if b.marks.contains(where: { m in
                guard m.kind == .press, let f = b.reading.elements[m.element].frame else { return false }
                return ScreenMatch.check(a.text, b.reading, touch: [CGPoint(x: f.midX, y: f.midY)], screen: screen) == .fits
            }) { pressed += 1 }
        } }
        return (tried, passed, pressed)
    }
    private func save() {
        let p = pairs()
        var out: [String: Any] = ["views": views, "namedWrong": stale, "pairs": p.tried, "pairsPassed": p.passed, "pairsPressed": p.pressed]
        out["screens"] = numbers.sorted { $0.key < $1.key }.map { id, n in
            n.merging(["screen": id, "ordinaryLeft": ordinary[id]?.count ?? 0, "misread": misread[id] ?? 0]) { $1 }
        }
        guard let data = try? JSONSerialization.data(withJSONObject: out, options: [.prettyPrinted, .sortedKeys]) else { return }
        try? data.write(to: URL.documentsDirectory.appending(path: "reading.json"), options: [.atomic, .completeFileProtection])
    }
    private func ms(_ t: Double) -> Int { Int(t * 1000) }
    private func middle(_ all: [Int]) -> Int { all.isEmpty ? 0 : all.sorted()[all.count / 2] }
}

/// Stands where a service would be, so that the test uses the same sharing, route and foreground checks as a real session.
@MainActor final class ReadingCall: PhoneCall {
    private final class Deaf: VoiceInput {
        private(set) var deliveredFrames: UInt = 0
        let droppedFrames: UInt = 0
        func pushPCM(_ pcm: Data) { deliveredFrames += UInt(pcm.count / 2) }
    }
    let voice: any VoiceInput = Deaf()
    private(set) var alive = false
    let mayRejoin = false, counters = [String: Int](), errors = 0
    var busyAt: Double { ProcessInfo.processInfo.systemUptime }
    var valid: (() -> Bool)?, clear: (() -> Bool)?, perform: ((Gesture) async throws -> Bool)?
    var onConnected: (() async throws -> Void)?, onAnswer: ((String) -> Void)?
    var onAsk: ((OwnerAsk) async -> Bool)?, onAsked: ((OwnerAsk) -> Void)?, onStep: ((SessionStep) -> Void)?
    var onFrame: (() -> Void)?, onError: ((FlightFault?) -> Void)?, onHangup: (() -> Void)?, onTrouble: ((String) -> Void)?
    private let look: () async -> ScreenReading?
    private var work: Task<Void, Never>?
    init(_ look: @escaping () async -> ScreenReading?) { self.look = look }

    func connect(account: GlideAccount, capture: PhoneCapture, earlier: String?) async throws {
        alive = true
        try await onConnected?()
        let work = Task { [weak self, look] in
            await ReadingTest.shared.run(look, frame: { capture.latestFrame }, ready: { self?.valid?() == true })
        }
        self.work = work
        await work.value
    }
    func arm() {}
    func changeView(_ revision: UInt64, after time: Double) {}
    func fence() {}
    func say(_ text: String) -> Bool { false }
    func answer(_ id: UUID, _ yes: Bool) {}
    func close() { alive = false; work?.cancel(); work = nil }
}

struct ReadingPage: View {
    @ObservedObject var live: FlightLive
    @ObservedObject private var test = ReadingTest.shared
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(test.status)
                    if live.phase == .idle {
                        Button("Start") { live.startReading() }
                    } else {
                        Button("Stop") { live.stop() }
                    }
                } footer: {
                    Text("Choose Share Entire Screen. Then open one screen after the other and wait for the notification each time. Nothing is tapped or sent.")
                }
                ForEach(test.shots) { shot in
                    NavigationLink("Screen \(shot.id)") { ShotPage(shot: shot) }
                }
            }
            .navigationTitle("Reading test")
            .toolbar { Button("Delete and close") { live.stop(); test.forget(); dismiss() } }
        }
        .interactiveDismissDisabled()
    }
}

/// Green: Halo presses it. Orange: it asks. Red: it leaves it to the user.
private struct ShotPage: View {
    let shot: ReadingTest.Shot
    @ObservedObject private var test = ReadingTest.shared
    @State private var chosen: ReadingTest.Mark?
    private func color(_ m: ReadingTest.Mark) -> Color {
        if test.ordinary[shot.id]?.contains(m.element) ?? false { return .purple }
        switch m.kind { case .press: return .green; case .ask: return .orange; case .leave: return .red }
    }
    var body: some View {
        VStack(spacing: 8) {
            GeometryReader { space in
                let scale = min(space.size.width / test.screen.width, space.size.height / test.screen.height)
                ZStack(alignment: .topLeading) {
                    Image(decorative: shot.image, scale: 1).resizable().frame(width: test.screen.width * scale, height: test.screen.height * scale)
                    ForEach(shot.marks, id: \.element) { m in
                        let f = shot.reading.elements[m.element].frame ?? .zero
                        Rectangle().stroke(color(m), lineWidth: 2).contentShape(Rectangle())
                            .frame(width: f.width * scale, height: f.height * scale)
                            .offset(x: f.minX * scale, y: f.minY * scale)
                            .onTapGesture { chosen = m }
                    }
                }
            }
            if let m = chosen {
                let e = shot.reading.elements[m.element]
                Text("“\(e.label)” · type \(e.type)\(e.id.isEmpty ? "" : " · \(e.id)")").font(.footnote.bold())
                if !m.why.isEmpty { Text(m.why).font(.footnote) }
                if m.kind == .leave {
                    Toggle("Halo should have pressed this", isOn: Binding(
                        get: { test.ordinary[shot.id]?.contains(m.element) ?? false },
                        set: { if $0 { test.ordinary[shot.id, default: []].insert(m.element) } else { test.ordinary[shot.id]?.remove(m.element) } }))
                }
            }
            Stepper("Important buttons with a wrong name or none: \(test.misread[shot.id] ?? 0)", value: Binding(
                get: { test.misread[shot.id] ?? 0 }, set: { test.misread[shot.id] = $0 }), in: 0...20).font(.footnote)
        }
        .padding()
        .navigationTitle("Screen \(shot.id)")
    }
}
#endif
