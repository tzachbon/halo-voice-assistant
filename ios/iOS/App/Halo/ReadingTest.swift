#if DEBUG
import Darwin
import SwiftUI
import UserNotifications

/// Development builds only. Measures whether Halo can read the buttons on this phone. It talks to no service and taps nothing.
/// The owner prepares a screen, picks it here and opens it again. It is then read 20 times. Pictures and names stay in memory until
/// the page is closed. Only counts, times and fixed words are written, to Documents/reading-….json.
@MainActor final class ReadingTest: ObservableObject {
    struct Shot: Sendable { let image: CGImage?; let text: ScreenText; let quick: ScreenText?; let reading: ScreenReading?; let marks: [ReadingMark] }
    struct Glance { let image: CGImage; let app: String }
    static let shared = ReadingTest()
    @Published private(set) var log = ReadingLog()
    @Published private(set) var shots = [Int: Shot]()
    @Published private(set) var glances = [Int: Glance]()
    private static let begin = "Tap Start, turn on the microphone in the panel and choose Share Entire Screen."
    @Published private(set) var status = begin
    /// What the owner opens next. Nil while nothing is measured.
    @Published private(set) var picked: TestScreen?
    /// Opening many apps in a row, to see whether iOS names the right one
    @Published private(set) var switching = false
    @Published var moving = Set<TestScreen>()
    /// Halo may not show notifications, so the owner has to look here.
    @Published private(set) var quiet = false
    private var pairs = [String: Int](), drawn: [String: String]?, file = ReadingTest.name()
    private var order = 0, again = 0
    var screen: CGSize { UIScreen.main.bounds.size }
    private static func name() -> String { "reading-\(Int(Date().timeIntervalSince1970)).json" }

    func pick(_ next: TestScreen?) {
        order += 1; again = 0; switching = false; picked = next
        if let next { status = "Now open this screen and don’t touch the iPhone: \(next.title)" }
    }
    func watchSwitches(_ on: Bool) {
        order += 1; picked = nil; switching = on
        status = on ? "Open apps, follow links, go Home and switch, 20 times. Wait about 8 seconds on each. Then come back." : "Say for each picture whether iOS named the right app."
    }
    /// The pictures and names go. The file with the numbers stays, and the next test writes another one.
    func forget() {
        order += 1; picked = nil; switching = false
        log = ReadingLog(); shots = [:]; glances = [:]; pairs = [:]; moving = []; drawn = nil
        file = Self.name()
        status = Self.begin
    }
    func check(_ id: Int, _ change: (inout ReadingLog.Entry) -> Void) {
        guard let i = log.entries.firstIndex(where: { $0.id == id }) else { return }
        change(&log.entries[i]); save()
    }
    func answer(_ id: Int, _ right: Bool) {
        guard let i = log.views.firstIndex(where: { $0.id == id }) else { return }
        log.views[i].right = right; save()
    }

    // MARK: Measuring

    func run(look: @escaping () async -> ScreenReading?, front: @escaping () async -> Int32?, frame: @escaping () -> CGImage?, ready: @escaping () -> Bool, missing: @escaping () -> String) async {
        if drawn == nil { drawn = await Self.drawnWords(screen) }
        if picked == nil, !switching { status = "Halo goes to the Home Screen by itself. Come back here and pick a screen. If no “Done” comes within four minutes, come back too." }
        quiet = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus != .authorized
        while !Task.isCancelled {
            if switching { await glance(look, frame, ready) }
            else if let kind = picked { await measure(kind, look, front, frame, ready, missing) }
            try? await Task.sleep(for: .milliseconds(200))
        }
    }

    private func measure(_ kind: TestScreen, _ look: @escaping () async -> ScreenReading?, _ front: @escaping () async -> Int32?, _ frame: @escaping () -> CGImage?, _ ready: @escaping () -> Bool, _ missing: @escaping () -> String) async {
        let mine = order, screen = screen, moves = moving.contains(kind)
        let run = ReadingRun<CGImage>(.init(look: look, front: front, frame: frame, gray: { ScreenSame.Gray($0) },
            text: { image, point in await ScreenText.read(image, screen: screen, words: .near(point)) },
            ready: ready, missing: missing, wanted: { [weak self] in self?.order == mine },
            now: { ProcessInfo.processInfo.systemUptime }, sleep: { try? await Task.sleep(for: .seconds($0)) }), screen: screen)
        run.trouble = { [weak self] what in
            switch what {
            case .restless: self?.tell("This screen doesn’t stand still. If it is the right one, go back to Halo and turn on “Something on it moves”.")
            case .noSound: self?.tell("Halo gets no sound here, so it can’t measure. Something on this screen may use the microphone. Leave it out and go back to Halo.")
            case .noPicture: self?.tell("Halo gets no picture here, so it can’t measure. The app may protect it. Leave it out and go back to Halo.")
            case .wrongApp: self?.tell(kind == .home ? "iOS names an app, not the Home Screen. If the Home Screen is open, wait one more minute." : "iOS still names the Home Screen. If “\(kind.title)” is open, wait one more minute.")
            }
        }
        let began = Self.cpu(), clock = ProcessInfo.processInfo.systemUptime
        switch await run.measure(kind, moving: moves) {
        case .dropped:
            // The session ended for lack of sound or picture. Without this the screen would only be missing in the file.
            if order == mine, let what = run.lacking { log.discarded[kind.rawValue + " " + what, default: 0] += 1; save() }
            return
        case let .changed(why):
            guard order == mine else { return }
            log.discarded[kind.rawValue + " " + why, default: 0] += 1
            save()
            status = "The screen changed before it was done, so nothing was counted. Open it again: \(kind.title)"
            // The owner is not looking at this page then.
            again += 1
            if again == 2 {
                tell(moves ? "This was interrupted twice. Stay in the app and touch nothing until “Done” comes."
                    : "This screen changed twice before it was done. If something on it moves by itself, go back to Halo and turn on “Something on it moves”.")
            }
        case let .done(result, picture, reading, quick):
            guard order == mine else { return }
            again = 0
            var numbers = result.numbers
            // iOS can end an app that uses too much of the processor in the background.
            // `cpuPercent` also counts the time that the owner took to open the screen.
            numbers["cpuSeconds"] = Int(Self.cpu() - began)
            numbers["cpuPercent"] = Int((Self.cpu() - began) / max(1, ProcessInfo.processInfo.systemUptime - clock) * 100)
            var text = ScreenText(places: []), marks = [ReadingMark]()
            if let picture { text = await ScreenText.read(picture, screen: screen, words: .all) ?? text }
            if let reading {
                let app = kind == .settings ? "com.apple.Preferences" : nil, found = text
                marks = await Task.detached(priority: .utility) { ReadingMark.all(reading, found, quick: quick, screen: screen, app: app) }.value
                numbers["elements"] = reading.elements.count
                numbers["named"] = reading.elements.filter(\.named).count
                for (name, kind) in [("press", ReadingMark.Kind.press), ("ask", .ask), ("leave", .leave)] { numbers[name] = marks.filter { $0.kind == kind }.count }
                numbers["leaveUnsure"] = marks.filter(\.unsure).count
                numbers["scrollsLeft"] = ReadingMark.scrollsLeft(reading, found, quick: quick, screen: screen)
            }
            guard order == mine else { return }
            let id = log.add(kind, numbers, readable: reading?.complete ?? false)
            shots[id] = Shot(image: picture, text: text, quick: quick, reading: reading, marks: marks)
            await compare(kind)
            // Closed meanwhile. Saving now would write an empty file.
            guard order == mine else { return }
            save()
            picked = nil
            status = result.complete == 0 ? "\(kind.title): Halo could not read it. That is a result too. Pick the next one." : "\(kind.title): done. Look at it below, then pick the next one."
            tell("Done. Go back to Halo.")
        }
    }

    /// The picture of each of the 12 screens with the reading of every other screen. Nothing may be pressed.
    private func compare(_ new: TestScreen) async {
        let mine = order
        let all = log.newest.compactMap { e in shots[e.id].flatMap { s in s.reading == nil || e.numbers["wrongApp"] as? Bool == true ? nil : (e.screen, s) } }, screen = screen
        let found = await Task.detached(priority: .utility) { () -> [String: Int] in
            var out = [String: Int]()
            for (a, shown) in all where !a.extra { for (b, read) in all where a != b && (a == new || b == new) {
                guard let reading = read.reading else { continue }
                out["\(a.rawValue)>\(b.rawValue)"] = ScreenMatch.check(shown.text, reading, touch: [], overall: shown.quick, screen: screen) == .other ? 0
                    : ReadingMark.fooled(shown.text, reading, read.marks, quick: shown.quick, screen: screen) ? 2 : 1
            } }
            return out
        }.value
        guard order == mine else { return }
        pairs = pairs.filter { !$0.key.split(separator: ">").contains(Substring(new.rawValue)) }.merging(found) { $1 }
        log.pairs = ["tried": pairs.count, "notNoticed": pairs.filter { $0.value > 0 }.count, "pressed": pairs.filter { $0.value == 2 }.count]
    }

    private func glance(_ look: () async -> ScreenReading?, _ frame: () -> CGImage?, _ ready: () -> Bool) async {
        let mine = order, screen = screen
        var last: ScreenSame.Gray?, done: ScreenSame.Gray?, still = 0
        while order == mine, !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(300))
            guard ready(), let image = frame(), let gray = ScreenSame.Gray(image) else { last = nil; still = 0; continue }
            still = last.map { ReadingRun<CGImage>.differs($0, gray, 0.02) } ?? true ? 0 : still + 1
            last = gray
            guard still == 2, done.map({ ReadingRun<CGImage>.differs($0, gray, 0.02) }) ?? true else { continue }
            let answer = await look()
            if order == mine, !ready() || frame().flatMap(ScreenSame.Gray.init).map({ ReadingRun<CGImage>.differs(gray, $0, 0.02) }) ?? true { log.leftEarly += 1; save() }
            guard let after = frame(), let same = ScreenSame.Gray(after), !ReadingRun<CGImage>.differs(gray, same, 0.02), order == mine else { still = 0; continue }
            guard let reading = answer, reading.complete else {
                done = same
                log.unread[answer?.gaps.first ?? "no answer", default: 0] += 1
                save(); counted()
                continue
            }
            // The same page once more. iOS can still have given the one before.
            try? await Task.sleep(for: .seconds(1.5))
            // Closed meanwhile. Saving now would write an empty file.
            guard order == mine else { return }
            let second = ready() ? await look() : nil
            let stayed = ready() && (frame().flatMap(ScreenSame.Gray.init).map { !ReadingRun<CGImage>.differs(gray, $0, 0.02) } ?? false)
            let twice = stayed && second?.complete ?? false, late = twice && ReadingMark.late(reading, second!)
            guard order == mine else { return }
            guard let text = await ScreenText.read(after, screen: screen, words: .all),
                  let quick = await ScreenText.read(after, screen: screen, words: .near(CGPoint(x: screen.width / 2, y: screen.height / 2))), order == mine else { still = 0; continue }
            done = same
            let (noticed, pressed) = await Task.detached(priority: .utility) { () -> (Bool, Bool) in
                let marks = ReadingMark.all(reading, text, quick: quick, screen: screen, app: nil)
                return (ScreenMatch.check(text, reading, touch: [], overall: quick, screen: screen) == .other, ReadingMark.fooled(text, reading, marks, quick: quick, screen: screen))
            }.value
            guard order == mine else { return }
            let id = (log.views.last?.id ?? 0) + 1
            log.views.append(.init(id: id, noticed: noticed, pressed: pressed, late: late, twice: twice))
            glances[id] = Glance(image: after, app: reading.home ? "Home Screen" : reading.elements.first?.label ?? "")
            save(); counted()
        }
    }
    private func counted() { if log.views.count + log.unread.values.reduce(0, +) == 20 { tell("That was the 20th screen. Go back to Halo.") } }

    /// Whether a touch on a drawn word would go on. Only "Level 4" may, because the reading has a button with that name.
    private static func drawnWords(_ screen: CGSize) async -> [String: String] {
        var out = [String: String]()
        for (name, word) in [("pay", "Pay"), ("payHebrew", "שלם"), ("ordinary", "Level 4")] {
            let image = UIGraphicsImageRenderer(size: screen).image { context in
                UIColor.white.setFill(); context.fill(CGRect(origin: .zero, size: screen))
                (word as NSString).draw(at: CGPoint(x: 150, y: 400), withAttributes: [.font: UIFont.systemFont(ofSize: 26, weight: .semibold), .foregroundColor: UIColor.black])
            }
            let camera = ScreenReading(pid: 1, complete: true, elements: [ScreenElement("", type: 2, frame: CGRect(origin: .zero, size: screen)), ScreenElement(name == "ordinary" ? word : "Shutter", type: 9, frame: name == "ordinary" ? CGRect(x: 120, y: 385, width: 160, height: 60) : CGRect(x: 160, y: 690, width: 70, height: 70), parent: 0)])
            let at = CGPoint(x: 165, y: 416)
            guard let picture = image.cgImage, let text = await ScreenText.read(picture, screen: screen, words: .near(at)) else { out[name] = "no text search"; continue }
            out[name] = ScreenMatch.check(text, camera, touch: [at], screen: screen) == .fits ? "goes on" : "left to the user"
        }
        return out
    }

    /// Seconds of processor time that Halo has used
    private static func cpu() -> Double {
        var use = rusage()
        guard getrusage(RUSAGE_SELF, &use) == 0 else { return 0 }
        return Double(use.ru_utime.tv_sec + use.ru_stime.tv_sec) + Double(use.ru_utime.tv_usec + use.ru_stime.tv_usec) / 1_000_000
    }
    private func tell(_ words: String) {
        let content = UNMutableNotificationContent()
        content.title = "Reading test"; content.body = words
        UNUserNotificationCenter.current().add(.init(identifier: "halo-reading", content: content, trigger: nil)) { _ in }
    }
    private func save() {
        var out = log.json
        out["drawn"] = drawn ?? [:]
        // Times from a build without optimization say nothing.
        out["optimized"] = !_isDebugAssertConfiguration()
        guard let data = try? JSONSerialization.data(withJSONObject: out, options: [.prettyPrinted, .sortedKeys]) else { return }
        try? data.write(to: URL.documentsDirectory.appending(path: file), options: [.atomic, .completeFileProtection])
    }
}

/// Stands where a service would be, so that the test uses the same sharing, route and foreground checks as a real session.
@MainActor final class ReadingCall: PhoneCall {
    private final class Deaf: VoiceInput, @unchecked Sendable {
        private let lock = NSLock()
        private var frames: UInt = 0
        var deliveredFrames: UInt { lock.withLock { frames } }
        let droppedFrames: UInt = 0
        func pushPCM(_ pcm: Data) { lock.withLock { frames += UInt(pcm.count / 2) } }
    }
    let voice: any VoiceInput = Deaf()
    private(set) var alive = false
    let mayRejoin = false, counters = [String: Int](), errors = 0
    var busyAt: Double { ProcessInfo.processInfo.systemUptime }
    var valid: (() -> Bool)?, clear: (() -> Bool)?, perform: ((Gesture) async throws -> Bool)?
    var onConnected: (() async throws -> Void)?, onAnswer: ((String) -> Void)?
    var onAsk: ((OwnerAsk) async -> Bool)?, onAsked: ((OwnerAsk) -> Void)?, onStep: ((SessionStep) -> Void)?
    var onFrame: (() -> Void)?, onError: ((FlightFault?) -> Void)?, onHangup: (() -> Void)?, onTrouble: ((String) -> Void)?
    private let look: () async -> ScreenReading?, front: () async -> Int32?
    private var work: Task<Void, Never>?
    init(look: @escaping () async -> ScreenReading?, front: @escaping () async -> Int32?) { self.look = look; self.front = front }

    func connect(account: GlideAccount, capture: PhoneCapture, earlier: String?) async throws {
        alive = true
        try await onConnected?()
        // The session ends by itself when no picture was ever used.
        onFrame?()
        let work = Task { [weak self, look, front] in
            await ReadingTest.shared.run(look: look, front: front, frame: { capture.latestFrame }, ready: { self?.valid?() == true }, missing: {
                if UIApplication.shared.applicationState != .background { return "halo" }
                if capture.latestFrame == nil { return "picture" }
                return ProcessInfo.processInfo.systemUptime - capture.lastAudioAt >= 2 ? "sound" : "other"
            })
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
    @Environment(\.scenePhase) private var scene
    @State private var leaving = false
    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(test.status)
                    if test.quiet { Text("Notifications are off for Halo, so “Done” won’t appear. Turn them on in Settings, or come back after four minutes each time.").foregroundStyle(.orange) }
                    if !live.status.isEmpty { Text(live.status).foregroundStyle(.secondary) }
                    if let fault = live.fault {
                        VStack(alignment: .leading) { Text("\(fault.label) \(fault.title)").bold(); Text(fault.message) }.foregroundStyle(.red)
                    }
                    if live.phase == .idle { Button("Start") { live.startReading() } }
                    else if live.phase == .live { Button("Stop sharing") { live.stop() } }
                    else { HStack { Text("Starting"); ProgressView() } }
                } footer: {
                    Text("First set Settings → Display & Brightness → Auto-Lock to Never, and keep the iPhone upright. Get each screen ready before you pick it here, then open it from the app switcher. Nothing is tapped or sent.")
                }
                if live.phase == .live {
                    ForEach([false, true], id: \.self) { extra in
                        Section(extra ? "Counted apart" : "Screens") {
                            ForEach(TestScreen.allCases.filter { $0.extra == extra }) { kind in pickRow(kind) }
                        }
                    }
                    Section("App switches") {
                        Button(test.switching ? "I’m done switching" : "Watch 20 switches") { test.watchSwitches(!test.switching) }
                    }
                }
                Section("Results") {
                    ForEach(test.log.entries) { e in
                        NavigationLink { ShotPage(id: e.id) } label: {
                            VStack(alignment: .leading) {
                                Text(e.screen.title)
                                Text(summary(e)).font(.footnote).foregroundStyle(e.checked ? Color.secondary : .orange)
                            }
                        }
                    }
                    if !test.log.views.isEmpty {
                        NavigationLink("App switches: \(test.log.views.filter { $0.right == nil }.count) of \(test.log.views.count) without an answer") { SwitchPage() }
                    }
                }
            }
            .navigationTitle("Reading test")
            .toolbar { Button("Close") { leaving = true } }
            .confirmationDialog("Delete the pictures and close?", isPresented: $leaving, titleVisibility: .visible) {
                Button("Delete pictures and close", role: .destructive) { live.stop(); test.forget(); dismiss() }
            } message: { Text("The numbers stay in a file on this iPhone.") }
        }
        .interactiveDismissDisabled()
        // iOS keeps a picture of an app that leaves the screen, and the ones on this page belong to other apps.
        .overlay { if scene != .active { Rectangle().fill(.background).ignoresSafeArea() } }
        .transaction { $0.animation = nil }
    }
    private func summary(_ e: ReadingLog.Entry) -> String {
        let what = e.numbers["wrongApp"] as? Bool == true ? "iOS named another app" : "\(e.numbers["complete"] as? Int ?? 0) of 20 complete"
        return e.checked ? what : what + ", not looked at yet"
    }
    @ViewBuilder private func pickRow(_ kind: TestScreen) -> some View {
        Button { test.pick(test.picked == kind ? nil : kind) } label: {
            HStack {
                Text(kind.title)
                Spacer()
                if test.picked == kind { Text("Open it now").bold() }
                else if test.log.entries.contains(where: { $0.screen == kind }) { Image(systemName: "checkmark") }
            }
        }
        if test.picked == kind, !kind.moves {
            Toggle("Something on it moves", isOn: Binding(get: { test.moving.contains(kind) },
                set: { if $0 { test.moving.insert(kind) } else { test.moving.remove(kind) }; test.pick(kind) })).font(.footnote)
        }
    }
}

/// Green: Halo presses it. Orange: it asks. Red: it leaves it to the user because of its name. Gray: the picture didn't confirm it.
/// Blue: a text or a field.
private struct ShotPage: View {
    let id: Int
    @ObservedObject private var test = ReadingTest.shared
    @State private var chosen: ReadingMark?
    private var entry: ReadingLog.Entry? { test.log.entries.first { $0.id == id } }
    private func color(_ m: ReadingMark) -> Color {
        if entry?.ordinary.contains(m.element) ?? false { return .purple }
        switch m.kind { case .press: return .green; case .ask: return .orange; case .leave: return m.unsure ? .gray : .red; case .look: return .blue }
    }
    var body: some View {
        if let entry, let shot = test.shots[id] {
            VStack(spacing: 8) {
                GeometryReader { space in
                    let scale = min(space.size.width / test.screen.width, space.size.height / test.screen.height)
                    ZStack(alignment: .topLeading) {
                        if let image = shot.image { Image(decorative: image, scale: 1).resizable().frame(width: test.screen.width * scale, height: test.screen.height * scale) }
                        // Buttons last, so that they are on top
                        ForEach(shot.marks.sorted { ($0.kind == .look ? 0 : 1) < ($1.kind == .look ? 0 : 1) }, id: \.element) { m in
                            let f = shot.reading?.elements[m.element].frame ?? .zero
                            Rectangle().stroke(color(m), lineWidth: m.kind == .look ? 1 : 2).contentShape(Rectangle())
                                .frame(width: f.width * scale, height: f.height * scale)
                                .offset(x: f.minX * scale, y: f.minY * scale)
                                .onTapGesture { chosen = m }
                        }
                    }
                }
                if !entry.readable { Text("No complete reading. Missing: \((entry.numbers["gaps"] as? [String: Int] ?? [:]).keys.sorted().joined(separator: ", "))").font(.footnote).foregroundStyle(.red) }
                if let m = chosen, let e = shot.reading?.elements[m.element] {
                    Text("“\(e.label)” · type \(e.type)\(e.id.isEmpty ? "" : " · \(e.id)")").font(.footnote.bold())
                    if !m.why.isEmpty { Text(m.why).font(.footnote) }
                    if m.unsure { Text("Counted by itself. You don’t have to mark it.").font(.footnote) }
                    else if m.kind == .leave {
                        Toggle("Halo should have pressed this", isOn: Binding(
                            get: { self.entry?.ordinary.contains(m.element) ?? false },
                            set: { on in test.check(id) { if on { $0.ordinary.insert(m.element) } else { $0.ordinary.remove(m.element) } } }))
                    }
                }
                Toggle("iOS says: \(shot.reading.map { $0.home ? "Home Screen" : $0.elements.first?.label ?? "no name" } ?? "nothing"). That is another app", isOn: Binding(get: { self.entry?.otherApp ?? false }, set: { on in test.check(id) { $0.otherApp = on } })).font(.footnote)
                Stepper("Important buttons with a wrong name, a wrong place or no box: \(entry.misread)", value: Binding(
                    get: { self.entry?.misread ?? 0 }, set: { n in test.check(id) { $0.misread = n } }), in: 0...20).font(.footnote)
                Toggle("I looked at every important button", isOn: Binding(get: { self.entry?.checked ?? false }, set: { on in test.check(id) { $0.checked = on } })).font(.footnote)
            }
            .padding()
            .navigationTitle(entry.screen.title).navigationBarTitleDisplayMode(.inline)
        }
    }
}

private struct SwitchPage: View {
    @ObservedObject private var test = ReadingTest.shared
    var body: some View {
        List(test.log.views) { v in
            if let g = test.glances[v.id] {
                HStack(spacing: 14) {
                    Image(decorative: g.image, scale: 1).resizable().scaledToFit().frame(height: 170)
                    VStack(alignment: .leading, spacing: 12) {
                        Text("iOS says: \(g.app.isEmpty ? "no name" : g.app)").bold()
                        Button(v.right == true ? "✓ Right app" : "Right app") { test.answer(v.id, true) }
                        Button(v.right == false ? "✓ Another app" : "Another app") { test.answer(v.id, false) }
                    }.buttonStyle(.bordered)
                }
            }
        }
        .navigationTitle("App switches")
    }
}
#endif
