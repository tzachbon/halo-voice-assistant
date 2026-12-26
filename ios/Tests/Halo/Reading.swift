import Foundation

/// The measurement itself, against a made-up phone with its own clock
private let screen = CGSize(width: 400, height: 800)
private struct Scene { var pid: Int32 = 10, shade: UInt8 = 200, home = false, complete = true, answers = true, slow = 0.3, front: Int32?, why = "timeout", pay = "Pay now", lost: String?, words = true }
@MainActor private final class Phone {
    var time = 0.0, wanted = true, scenes: [(from: Double, scene: Scene?)]
    let until: Double
    init(_ scenes: [(Double, Scene?)], until: Double = 700) { self.until = until; self.scenes = scenes.map { (from: $0.0, scene: $0.1) } }
    /// Nil while Halo itself is in front
    var shown: Scene? { scenes.last { $0.from <= time }?.scene }
    static func reading(_ s: Scene) -> ScreenReading {
        var rows = (0..<6).map { ScreenElement("Row \($0)", type: 48, frame: CGRect(x: 20, y: 100 + $0 * 80, width: 200, height: 30), parent: 0) }
        rows.append(ScreenElement("Open", type: s.home ? 44 : 9, frame: CGRect(x: 20, y: 700, width: 60, height: 50), parent: 0))
        rows.append(ScreenElement(s.pay, type: 9, frame: CGRect(x: 200, y: 700, width: 150, height: 50), parent: 0))
        if !s.complete { rows.append(ScreenElement("Lost", type: 9, parent: 0)) }
        return ScreenReading(pid: s.pid, home: s.home, complete: s.complete, gaps: s.complete ? [] : ["timeout"], elements: [ScreenElement("Shop X", type: 2, frame: CGRect(origin: .zero, size: screen))] + rows)
    }
    var eyes: ReadingRun<Scene>.Eyes {
        .init(look: { let s = self.shown; self.time += s?.slow ?? 0.1; return s.map { $0.answers ? Self.reading($0) : .failed($0.why) } },
              front: { self.time += 0.05; return self.shown.map { $0.front ?? $0.pid } },
              frame: { self.shown },
              gray: { s in ScreenSame.Gray(width: 100, height: 200, pixels: [UInt8](repeating: s.shade, count: 20_000)) },
              text: { s, _ in self.time += 0.2; return ScreenText(places: Self.reading(s).elements.dropFirst().filter(\.placed).map { ($0.frame!, s.words ? $0.label : nil) }) },
              ready: { self.shown.map { $0.lost == nil } ?? false }, missing: { self.shown.map { $0.lost ?? "other" } ?? "halo" }, wanted: { self.wanted && self.time < self.until }, now: { self.time }, sleep: { self.time += $0 })
    }
    func measure(_ kind: TestScreen = .mail) async -> ReadingRun<Scene>.End { await ReadingRun(eyes, screen: screen).measure(kind) }
}

@main enum ReadingChecks {
    @MainActor static func main() async {
        func done(_ what: String, _ end: ReadingRun<Scene>.End) -> ReadingRun<Scene>.Result {
            guard case let .done(r, _, _, _) = end else { fatalError("\(what): \(end)") }
            return r
        }
        func changed(_ what: String, _ expected: String, _ end: ReadingRun<Scene>.End) { guard case .changed(let why) = end, why == expected else { fatalError("\(what): \(end)") } }
        let there = Scene()

        // Halo, then the Home Screen for longer than it takes to stand still, then the page
        let way = Phone([(0, nil), (2, Scene(pid: 1, shade: 90, home: true)), (12, there)])
        let good = done("a good screen", await way.measure())
        precondition(good.complete == 20 && good.fits == 20 && good.answers == 20 && good.totals.count == 20, "\(good)")
        precondition(good.touches == 20 && good.went + good.early == 20 && good.early <= 4 && good.firstComplete && (295...305).contains(good.firstMS) && good.moved == 0, "\(good)")
        // Reading, front app, text: what a tap costs
        precondition(ReadingRun<Scene>.Result.middle(good.totals) == 550 && ReadingRun<Scene>.Result.middle(good.reads) == 300, "\(good.totals)")

        // What can't be read stays in the result, with its times
        let dead = done("no answer", await Phone([(0, Scene(answers: false, slow: 3))]).measure())
        precondition(dead.complete == 0 && dead.answers == 0 && dead.gaps == ["timeout": 6] && dead.stopped && dead.totals.min()! >= 3000, "\(dead)")
        // In less time than the page tells the owner to wait
        let unread = Phone([(0, Scene(answers: false, slow: 3))])
        _ = await unread.measure()
        precondition(unread.time < 40 && !good.stopped, "\(unread.time)")
        let cut = done("cut", await Phone([(0, Scene(complete: false))]).measure())
        precondition(cut.complete == 0 && cut.answers == 6 && cut.gaps["timeout"] == 6 && cut.unplaced == ["app 9": 1])
        // One slow answer shows up as the slowest
        let once = done("slow once", await Phone([(0, there), (6, Scene(slow: 4)), (10, there)]).measure())
        precondition(once.totals.max()! >= 4000 && ReadingRun<Scene>.Result.middle(once.totals) == 550, "\(once.totals)")

        // Nothing from two screens ends up in one result
        changed("the owner went on", "screen", await Phone([(0, there), (9, Scene(pid: 11, shade: 100))]).measure())
        changed("another page of the same app", "screen", await Phone([(0, there), (9, Scene(shade: 100))]).measure())
        changed("back to Halo", "halo", await Phone([(0, there), (9, nil)]).measure())
        changed("away from a video", "app", await Phone([(0, there), (12, Scene(pid: 11))]).measure(.video))
        // A shop with moving pictures, once the owner said so
        _ = done("a page that moves", await ReadingRun(Phone((0..<200).map { (Double($0) * 2, Scene(shade: $0 % 2 == 0 ? 60 : 200)) }).eyes, screen: screen).measure(.checkout, moving: true))
        // Never still for long enough: nothing is measured, and the owner hears about it
        let busy = Phone((0..<400).map { (Double($0) * 2, Scene(shade: $0 % 2 == 0 ? 60 : 200)) }), run = ReadingRun(busy.eyes, screen: screen)
        var told = 0
        run.trouble = { if case .restless = $0 { told += 1 } }
        guard case .dropped = await run.measure(.mail), told == 1 else { fatalError("a restless screen") }
        // A video never stands still and is measured all the same
        let video = done("a video", await Phone((0..<200).map { (Double($0) * 2, Scene(shade: $0 % 2 == 0 ? 60 : 200)) }).measure(.video))
        precondition(video.complete == 20 && video.moved > 5, "\(video)")
        // iOS names another app while the picture stays: that is no change of the screen, and no complete reading
        let renamed = done("renamed", await Phone([(0, there), (8, Scene(front: 77)), (10, there)]).measure())
        precondition(renamed.renamed > 0 && renamed.complete < 20 && renamed.gaps["front"]! > 0, "\(renamed)")
        // The Home Screen only when it is wanted
        _ = done("home", await Phone([(0, Scene(pid: 1, home: true))]).measure(.home))
        // iOS names the Home Screen all the time: the owner hears about it, and it becomes a result
        let named = Phone([(0, Scene(pid: 1, home: true))]), stale = ReadingRun(named.eyes, screen: screen)
        var heard = 0
        stale.trouble = { if case .wrongApp = $0 { heard += 1 } }
        let wrong = done("home as mail", await stale.measure(.mail))
        precondition(wrong.wrongApp && wrong.complete == 0 && heard == 1 && named.time < 120, "\(wrong) \(named.time)")
        // The first reading of an app is slower than all others, and is kept
        let late = done("a slow start", await Phone([(0, Scene(slow: 2.9)), (4, there)]).measure())
        precondition(late.firstMS >= 2890 && late.firstComplete && late.totals.max()! == 550, "\(late)")
        let refused = done("refused at first", await Phone([(0, Scene(answers: false, why: "ax-handshake")), (3.8, there)]).measure())
        precondition(!refused.firstComplete && refused.complete == 20)
        // A pay button that had another name in some rounds
        let other = done("another name", await Phone([(0, there), (8, Scene(pay: "Buy")), (11, there)]).measure())
        precondition(other.differ > 0 && good.differ == 0, "\(other)")

        // Nothing can be read in the picture: the file says why nothing went on, and how much there was
        let mute = done("no words", await Phone([(0, Scene(words: false))]).measure()), numbers = mute.numbers
        precondition(mute.went == 0 && mute.unsure == 20 && mute.why.values.reduce(0, +) == 20 && (numbers["evidence"] as! [String: Int])["read"] == 0, "\(mute)")
        precondition((good.numbers["evidence"] as! [String: Int])["agreed"]! >= 6 && good.why.isEmpty)
        // A camera that takes the microphone: the owner hears about it, and only about that
        let silent = Phone([(0, nil), (2, Scene(lost: "sound"))]), camera = ReadingRun(silent.eyes, screen: screen)
        var said = [String]()
        camera.trouble = { said.append("\($0)") }
        _ = await camera.measure(.camera)
        precondition(said == ["noSound"], "\(said)")
        // The session ends 20 s after the last sound, so the message has to come before that
        let short = Phone([(0, nil), (2, Scene(lost: "sound"))], until: 20), brief = ReadingRun(short.eyes, screen: screen)
        var heardOf = 0
        brief.trouble = { if case .noSound = $0 { heardOf += 1 } }
        guard case .dropped = await brief.measure(.camera), heardOf == 1, brief.lacking == "sound" else { fatalError("no word about the sound") }
        changed("the sound goes away", "sound", await Phone([(0, there), (9, Scene(lost: "sound"))]).measure())
        let waiting = Phone([(0, nil)]), idle = ReadingRun(waiting.eyes, screen: screen)
        idle.trouble = { _ in fatalError("Halo in front is no trouble") }
        _ = await idle.measure(.mail)
        // The same page twice, and the page before it
        let one = Phone.reading(there), next = ScreenReading(pid: 10, complete: true, elements: one.elements.map { e in var e = e; if e.type == 48 { e.label = "Another " + e.label }; return e })
        precondition(!ReadingMark.late(one, one) && ReadingMark.late(one, next) && ReadingMark.late(one, Phone.reading(Scene(pid: 11))))
        // The right page, that only got more to say, or changed one word
        let grown = ScreenReading(pid: 10, complete: true, elements: one.elements + (0..<12).map { ScreenElement("More \(["a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l"][$0])", type: 48, frame: CGRect(x: 20, y: 900 + $0 * 40, width: 200, height: 30), parent: 0) })
        let few = { (word: String) in ScreenReading(pid: 10, complete: true, elements: ["Wi-Fi", "Bluetooth", "General", "Sounds", word].enumerated().map { ScreenElement($0.element, type: 9, frame: CGRect(x: 0, y: 100 + $0.offset * 60, width: 400, height: 60)) }) }
        precondition(!ReadingMark.late(one, grown) && !ReadingMark.late(few("Connecting"), few("Connected")))

        // Marks, scrolls and pairs
        let r = Phone.reading(there), text = ScreenText(places: r.elements.dropFirst().map { ($0.frame!, $0.label) })
        let marks = ReadingMark.all(r, text, screen: screen, app: nil)
        precondition(marks.filter { $0.kind == .press }.count == 1 && marks.filter { $0.kind == .leave }.count == 1 && marks.filter { $0.kind == .look }.count == 6)
        precondition(ReadingMark.scrollsLeft(r, text, screen: screen) == 0 && ReadingMark.scrollsLeft(r, ScreenText(places: [(CGRect(x: 100, y: 230, width: 200, height: 20), "Slide to pay")]), screen: screen) == 2)
        precondition(ReadingMark.fooled(text, r, marks, screen: screen))
        // What only the picture leaves to the user needs no judgement by the owner
        let blind = ReadingMark.all(r, text, quick: ScreenText(places: []), screen: screen, app: nil)
        precondition(blind.filter { $0.kind == .leave && !$0.unsure }.count == 1 && marks.allSatisfy { !$0.unsure })
        precondition(!ReadingMark.fooled(ScreenText(places: [(CGRect(x: 100, y: 660, width: 50, height: 20), nil)]), r, marks, screen: screen))

        // Another app with words where the reading has no button
        let away = ScreenText(places: (0..<6).map { (CGRect(x: 20, y: 100 + $0 * 80, width: 200, height: 30), "Article part \($0)") } + [(CGRect(x: 250, y: 400, width: 90, height: 20), "Share location")])
        precondition(!ReadingMark.fooled(away, r, marks, screen: screen))

        // Another app on a full screen must not take seconds
        let many = (0..<60).map { i in ScreenElement("Person \(i) wrote, a message about lunch, Yesterday", type: 75, frame: CGRect(x: 0, y: 60 + i * 12, width: 400, height: 12)) }
        let full = ScreenReading(pid: 10, complete: true, elements: many), crowd = ScreenText(places: (0..<60).map { (CGRect(x: 20, y: 61 + $0 * 12, width: 200, height: 10), "Another article paragraph \($0)") })
        let clock = Date()
        precondition(!ReadingMark.fooled(crowd, full, many.indices.map { ReadingMark(element: $0, kind: .press, why: "") }, screen: screen))
        precondition(Date().timeIntervalSince(clock) < 2, "\(Date().timeIntervalSince(clock)) s")

        // The file
        var log = ReadingLog()
        log.add(.mail, good.numbers, readable: true); log.add(.cart, dead.numbers, readable: false); let last = log.add(.hebrew, good.numbers, readable: true)
        precondition(last == 3 && log.newest.map(\.screen) == [.mail, .cart, .hebrew])
        log.add(.cart, good.numbers, readable: true)
        log.entries[0].checked = true; log.entries[0].otherApp = true; log.leftEarly = 2; log.entries[0].misread = 1; log.entries[0].ordinary = [4, 5]
        log.views = [.init(id: 1, noticed: true, right: false, twice: false), .init(id: 2, noticed: false, pressed: true, right: false), .init(id: 3, noticed: true, right: true), .init(id: 4, noticed: false, right: nil), .init(id: 5, noticed: false, pressed: true, right: true, late: true)]
        let file = String(data: try! JSONSerialization.data(withJSONObject: log.json, options: [.sortedKeys]), encoding: .utf8)!
        let results = log.json["results"] as! [[String: Any]], views = log.json["views"] as! [String: Int]
        precondition(results.count == 4 && results[1]["complete"] as? Int == 0 && results[1]["newest"] as? Bool == false && results[3]["newest"] as? Bool == true)
        precondition(results[0]["ordinaryLeft"] as? Int == 2 && results[0]["misread"] as? Int == 1 && results[0]["otherApp"] as? Bool == true && log.json["viewsLeftEarly"] as? Int == 2 && results[2]["checked"] as? Bool == false)
        precondition(views == ["all": 5, "unanswered": 1, "lateUnchecked": 1, "late": 1, "lateNoticed": 0, "latePressed": 1, "wrongApp": 2, "wrongAppNoticed": 1, "wrongAppPressed": 1, "rightAppRefused": 1], "\(views)")
        precondition((log.json["missing"] as! [String]).count == TestScreen.allCases.count - 3)
        for name in ["Row", "Pay now", "Open", "Shop X", "Lost"] { precondition(!file.contains(name), "a name from the screen is in the file: \(name)") }
        print("The reading test counts what it should")
    }
}
