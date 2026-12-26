import Foundation

/// The whole check before a touch, against a made-up phone. `press` is a gesture that reached the phone.
private let screen = CGSize(width: 400, height: 800)
private func el(_ label: String, _ type: Int, _ x: Double, _ y: Double, _ w: Double, _ h: Double, _ change: (inout ScreenElement) -> Void = { _ in }) -> ScreenElement {
    var e = ScreenElement(label, type: type, frame: CGRect(x: x, y: y, width: w, height: h), parent: 0)
    change(&e); return e
}
/// What is really on the screen, and what iOS says about it
private struct Scene {
    var pid: Int32 = 10, name = "Shop", shade: UInt8 = 200, complete = true
    var things: [ScreenElement]
    /// iOS still talks about this one.
    var said: [Scene] = []
    /// Whether the picture is dark around the button at the bottom
    var lit = false
    func reading() -> ScreenReading {
        if let old = said.first { return old.reading() }
        return ScreenReading(pid: pid, complete: complete, elements: [ScreenElement(name, type: 2, frame: CGRect(origin: .zero, size: screen))] + things)
    }
    var text: ScreenText { ScreenText(places: things.filter { $0.placed && ($0.named || $0.value != nil) }.map { ($0.frame!, $0.named ? $0.label : $0.value) }) }
}
private let rows = ["Shoes", "Jackets", "Trousers", "Scarves", "Gloves"].enumerated().map { el($0.element, 48, 20, 100 + Double($0.offset) * 60, 200, 30) }
private func shop(_ button: String = "Open", shade: UInt8 = 200) -> Scene { Scene(shade: shade, things: rows + [el(button, 9, 100, 600, 200, 50)]) }
private func chat(_ text: String = "I'm late", to: String = "Daniel", pid: Int32 = 20) -> Scene {
    Scene(pid: pid, name: "Messages", shade: 180, things: [
        el(to, 48, 150, 60, 100, 30) { $0.traits = 1 << 16 }, el("Hello there", 48, 20, 200, 200, 30), el("Good morning", 48, 20, 260, 200, 30), el("Yesterday evening", 48, 20, 320, 200, 30),
        el("Message", 52, 20, 500, 300, 44) { $0.value = text; $0.focused = true }, el("Send", 9, 340, 500, 50, 44)])
}
@MainActor private final class Phone {
    var now: Scene, view: UInt64 = 1, looks = 0
    /// What iOS names in front, when that is not the app of the reading
    var front: Int32?
    /// What happens to the phone during a part of the check
    var onLook: ((Phone) -> Void)?, onText: ((Phone) -> Void)?, onSleep: ((Phone) -> Void)?
    lazy var check = TouchCheck<Scene>(.init(
        look: { [self] in looks += 1; let r = now.reading(); onLook?(self); return r },
        front: { [self] in front ?? now.said.first?.pid ?? now.pid }, app: { $0 == 30 ? "com.apple.Preferences" : "shop" },
        frame: { [self] in now }, gray: { s in ScreenSame.Gray(width: 100, height: 200, pixels: (0..<20_000).map { s.lit && 145..<168 ~= $0 / 100 && 20..<80 ~= $0 % 100 ? 60 : s.shade }) },
        text: { [self] s, _ in onText?(self); return s.text }, view: { [self] in view }, sleep: { [self] _ in onSleep?(self) }), screen: screen)
    init(_ scene: Scene, seen: Bool = true) { now = scene; if seen { check.saw(scene) } }
    func tap(_ x: Double = 200, _ y: Double = 625, flagged: Bool = false, agreed: Draft? = nil) async -> Outcome? {
        // The reading that belongs to the picture is taken before the model answers.
        await Task.yield(); await Task.yield()
        return await check.judge(.tap(x / 400, y / 800), flagged: flagged, agreed: agreed)
    }
}

@main @MainActor enum TouchChecks {
    static func main() async {
        var ran = 0
        func pressed(_ what: String, _ o: Outcome?) { ran += 1; precondition(o == nil, "\(what): \(o!)") }
        func left(_ what: String, _ o: Outcome?) { ran += 1; if case .left = o { return }; fatalError("\(what): \(String(describing: o))") }
        func failed(_ what: String, _ o: Outcome?) { ran += 1; if case .failed = o { return }; fatalError("\(what): \(String(describing: o))") }

        func stopped(_ what: String, _ o: Outcome?) { ran += 1; precondition(o != nil, what) }
        pressed("an ordinary button", await Phone(shop()).tap())
        pressed("without a picture of the model's own", await Phone(shop(), seen: false).tap())
        left("Pay", await Phone(shop("Pay now")).tap())
        left("Pay, without a picture", await Phone(shop("Pay now"), seen: false).tap())
        left("a button that the model calls important", await Phone(shop()).tap(flagged: true))
        for g: Gesture in [.home, .open("Clock"), .spotlight, .switcher] { let p = Phone(shop("Pay now")); pressed("\(g)", await p.check.judge(g)); precondition(p.looks <= 1) }

        // A reading that is cut, for good and for a moment
        var cut = shop(); cut.complete = false
        left("cut", await Phone(cut).tap())
        var phone = Phone(shop()); phone.now = cut
        phone.onSleep = { $0.now = shop() }
        pressed("cut for a moment", await phone.tap())

        // iOS still names the shop, while the picture shows something else with Pay at the same place
        var stale = Scene(pid: 11, name: "Bank", things: ["Balance", "Transfers", "Savings", "Statements", "Cards"].enumerated().map { el($0.element, 48, 20, 100 + Double($0.offset) * 60, 200, 30) } + [el("Pay now", 9, 100, 600, 200, 50)])
        stale.said = [shop()]
        for seen in [true, false] { left("a stale name", await Phone(stale, seen: seen).tap()) }
        // The app changes behind a slow reading
        phone = Phone(shop())
        phone.onLook = { p in if p.looks > 1 { p.now = chat(); p.now.shade = 90 } }
        ran += 1
        if await phone.tap() == nil { fatalError("another app behind the reading was touched") }
        // iOS names another process than the one it just read, and nothing else tells.
        phone = Phone(shop()); phone.front = 99
        left("a reading of another process", await phone.tap())
        // The screen changes in the last moment, with and without anyone noticing the app
        for seen in [true, false] {
            phone = Phone(shop(), seen: seen); phone.onText = { $0.now = shop("Pay now", shade: 90) }
            stopped("another page at the last moment", await phone.tap())
            phone = Phone(shop(), seen: seen); phone.onText = { $0.view += 1 }
            failed("another app at the last moment", await phone.tap())
        }
        // A button without words turns into Pay while iOS still answers, or before Halo looks at the picture.
        for seen in [true, false] {
            let icon = { (shade: UInt8) in Scene(shade: shade, things: rows + [el("", 9, 100, 600, 200, 50)]) }
            phone = Phone(icon(200), seen: seen); await Task.yield(); await Task.yield(); await Task.yield()
            phone.onLook = { $0.now = icon(90) }
            stopped("another picture behind the reading", await phone.tap())
        }
        // Halo opened an app, and iOS still talked about the one before when the model got its picture.
        var opening = shop(); opening.said = [chat()]
        phone = Phone(opening); await Task.yield(); await Task.yield(); await Task.yield(); phone.now = shop()
        pressed("the first tap in an app", await phone.tap())
        phone = Phone(opening); await Task.yield(); await Task.yield(); await Task.yield(); phone.now = shop(); phone.view += 1
        stopped("the first tap after a switch that somebody noticed", await phone.tap())
        // Something moves right under the finger, and nowhere else.
        let film = { (lit: Bool) in Scene(things: rows + [el("Pause", 9, 100, 600, 200, 50)], lit: lit) }
        for seen in [true, false] {
            phone = Phone(film(false), seen: seen)
            var on = false
            phone.onText = { on.toggle(); $0.now = film(on) }
            failed("a video", await phone.tap())
            pressed("a video, second try", await phone.tap())
        }
        // The key is still lit from the first press when ChatGPT presses it again.
        phone = Phone(film(false), seen: false)
        pressed("a key", await phone.tap())
        phone.now = film(true); phone.onLook = { if $0.looks > 1 { $0.now = film(false) } }
        pressed("the same key again", await phone.tap())
        // The number beside a "+" that Halo pressed
        let count = { (n: Int) in Scene(things: rows + [el("\(n)", 48, 40, 610, 40, 30), el("+", 9, 100, 600, 200, 50)]) }
        phone = Phone(count(1))
        for n in 2..<6 { pressed("plus", await phone.tap()); phone.now = count(n) }
        // The button has another name than in the model's picture
        phone = Phone(shop("Next")); await Task.yield(); await Task.yield(); await Task.yield(); phone.now = shop("Skip")
        failed("another name", await phone.tap())

        // Send: asked first, and pressed only after a yes to exactly this
        for seen in [true, false] {
            phone = Phone(chat(), seen: seen)
            guard case let .asked(draft) = await phone.tap(365, 522) else { fatalError("Send was not asked about") }
            precondition(draft.text == "I'm late" && draft.heading == "Daniel")
            let question = phone.check.question(draft)
            precondition(question.contains("I'm late") && question.contains("Daniel") && question.contains("Messages") && question.range(of: "Daniel")!.lowerBound < question.range(of: "late")!.lowerBound, question)
            pressed("Send after a yes", await phone.tap(365, 522, agreed: draft))
            // The question doesn't change what counts for the next tap.
            phone.now = shop(); phone.view += 1; if seen { phone.check.saw(phone.now) }
            pressed("a tap after the question", await phone.tap())
            for (what, page) in [("another text", chat("Give me your card")), ("another person", chat(to: "Robert")), ("another app", chat(pid: 21))] {
                let other = Phone(chat(), seen: seen)
                guard case let .asked(draft) = await other.tap(365, 522) else { fatalError() }
                other.now = page
                if await other.tap(365, 522, agreed: draft) == nil { fatalError("Send was pressed for \(what)") }
                ran += 1
            }
            // The top of the page changed: asked again, about what is there now
            let online = Phone(chat(to: "Daniel online"), seen: seen)
            guard case let .asked(first) = await online.tap(365, 522) else { fatalError() }
            online.now = chat(to: "Daniel")
            guard case let .asked(second) = await online.tap(365, 522, agreed: first) else { fatalError("another heading was not asked about") }
            pressed("Send after the second yes", await online.tap(365, 522, agreed: second))
            // Return after Halo typed: the page of the question still counts.
            let typed = Phone(chat(), seen: seen)
            pressed("typing in a chat", await typed.check.judge(.text("hi")))
            guard case let .asked(sending) = await typed.check.judge(.enter) else { fatalError() }
            typed.now.shade = 90
            failed("Return on another page after a yes", await typed.check.judge(.enter, agreed: sending))
            // Between the question and the yes the page changed, and the model has seen a newer picture.
            let moved = Phone(chat(), seen: seen)
            guard case let .asked(old) = await moved.tap(365, 522) else { fatalError() }
            moved.now.shade = 90; moved.check.saw(moved.now)
            failed("an answer about the page before", await moved.tap(365, 522, agreed: old))
        }

        // Typing: the field was tapped first, so the keyboard doesn't count as another page.
        func form(_ focused: Bool, shade: UInt8) -> Scene { Scene(shade: shade, things: rows + [el("Search", 45, 20, 500, 300, 44) { $0.focused = focused; $0.value = "" }]) }
        phone = Phone(form(false, shade: 200))
        pressed("the field", await phone.tap(150, 522))
        phone.now = form(true, shade: 120)
        pressed("typing after it", await phone.check.judge(.text("milk")))
        pressed("Return in a search field", await phone.check.judge(.enter))
        let before = phone.looks
        for _ in 0..<30 { pressed("taking letters back", await phone.check.judge(.erase)) }
        precondition(phone.looks == before + 1, "\(phone.looks - before)")
        phone.view += 1
        _ = await phone.check.judge(.erase)
        precondition(phone.looks == before + 2, "another app gets a look of its own")
        // The address is a button first, and then a field with another name.
        phone = Phone(Scene(things: rows + [el("example.com", 9, 100, 600, 200, 50)]))
        pressed("the address", await phone.tap())
        phone.now = Scene(shade: 120, things: rows + [el("Address", 49, 20, 40, 300, 44) { $0.focused = true; $0.value = ""; $0.id = "URL" }])
        pressed("typing an address", await phone.check.judge(.text("news")))
        // A new picture ends the row of deleted letters.
        phone = Phone(form(true, shade: 200))
        pressed("the first letter", await phone.check.judge(.erase))
        phone.now = shop(); phone.check.saw(phone.now)
        failed("a letter on a page without a field", await phone.check.judge(.erase))
        // What Halo typed can look like the name of a button.
        for words in ["book a hotel in Rome", "buy running shoes size 42", "call the dentist tomorrow"] {
            var search = form(true, shade: 200); search.things[5].value = words; search.things[5].label = ""
            phone = Phone(search)
            pressed("Return after \(words)", await phone.check.judge(.enter))
        }
        failed("typing without a field", await Phone(shop()).check.judge(.text("milk")))
        var secret = form(true, shade: 200); secret.things[5].secure = true
        left("a password", await Phone(secret).check.judge(.text("milk")))
        guard case .asked = await Phone(chat()).check.judge(.enter) else { fatalError("Return in a chat was not asked about") }

        pressed("scrolling", await Phone(shop("Buy now")).check.judge(.drag(0.5, 0.72, 0.5, 0.28, 0.16)))
        pressed("back", await Phone(shop("Pay now")).check.judge(.drag(0.004, 0.5, 0.72, 0.5, 0.2)))

        for yes in ["Yes", "yeah, do it", "send it", "Yes, send it please", "That's right", "כן, תשלח", "אני מאשרת", "OK"] { precondition(YesNo.answer(yes) == true, yes) }
        for no in ["No", "don't send it", "no thanks", "cancel", "לא", "אל תשלח", "wait"] { precondition(YesNo.answer(no) == false, no) }
        for other in ["yes but say seven", "correct it", "no, say seven", "send", "what's the time", "yes and call Dan", "", "yes no maybe"] where other != "send" { precondition(YesNo.answer(other) == nil, other) }
        print("Passed \(ran) whole touches, and the words for yes and no")
    }
}
