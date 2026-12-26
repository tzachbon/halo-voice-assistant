import Foundation

private let screen = CGSize(width: 400, height: 800)
private var wrong = 0, ran = 0
private func check(_ what: String, _ said: Outcome?, _ fits: (Outcome?) -> Bool) {
    ran += 1
    if !fits(said) { wrong += 1; print("✗ \(what): \(said.map { "\($0)" } ?? "pressed")") }
}
private func pressed(_ o: Outcome?) -> Bool { o == nil }
private func left(_ o: Outcome?) -> Bool { if case .left = o { return true }; return false }
private func failed(_ o: Outcome?) -> Bool { if case .failed = o { return true }; return false }
private func asked(_ o: Outcome?) -> Bool { if case .asked = o { return true }; return false }

private func el(_ label: String, _ type: Int, _ x: Double, _ y: Double, _ w: Double, _ h: Double, parent: Int? = 0, _ change: (inout ScreenElement) -> Void = { _ in }) -> ScreenElement {
    var e = ScreenElement(label, type: type, frame: CGRect(x: x, y: y, width: w, height: h), parent: parent)
    change(&e); return e
}
private let root = ScreenElement("App", type: 2, frame: CGRect(origin: .zero, size: screen))
private func page(_ things: [ScreenElement], pid: Int32 = 10, home: Bool = false, complete: Bool = true) -> ScreenReading {
    ScreenReading(pid: pid, home: home, complete: complete, elements: [root] + things)
}
private func keys(send: String = "return") -> [ScreenElement] {
    "qwertyuiop".enumerated().map { el(String($0.element), 20, Double($0.offset) * 40, 560, 38, 44) } + [el("space", 20, 100, 740, 180, 44), el(send, 20, 300, 740, 95, 44)]
}
private func at(_ x: Double, _ y: Double) -> Gesture { .tap(x / 400, y / 800) }
private func pull(_ x: Double, _ y: Double, _ a: Double, _ b: Double) -> Gesture { .drag(x / 400, y / 800, a / 400, b / 800, 0.3) }
private func judge(_ g: Gesture, _ now: ScreenReading?, seen: ScreenReading? = nil, flagged: Bool = false, agreed: Draft? = nil, app: String? = "shop", tried: CGPoint? = nil, pid: Int32 = 10) -> Outcome? {
    TapGuard.judge(TouchRequest(gesture: g, flagged: flagged, seen: seen ?? now, agreed: agreed), now: now, front: Front(pid: pid, app: app, tried: tried), screen: screen)
}
private func chat(_ text: String = "I'm late", to: String = "Dad", button: String = "Send", field: Int = 52, more: [ScreenElement] = []) -> ScreenReading {
    page([el("", 21, 0, 50, 400, 50), el(to, 48, 150, 60, 100, 30, parent: 1), el(button, 9, 340, 500, 50, 44),
          el("Message", field, 20, 500, 300, 44) { $0.value = text; $0.focused = true }] + more)
}

@main enum GuardChecks {
    static func main() throws {
        let button = { (name: String) in page([el(name, 9, 20, 700, 360, 50)]) }
        // 1. Without a whole reading nothing is pressed.
        for (what, now) in [("no reading", nil), ("cut", page([el("Open", 9, 20, 700, 360, 50)], complete: false)), ("another process", page([el("Open", 9, 20, 700, 360, 50)], pid: 11))] as [(String, ScreenReading?)] {
            for g: Gesture in [at(200, 720), .text("hi"), .enter, pull(200, 600, 200, 200)] { check("\(what) \(g)", judge(g, now), left) }
            for g: Gesture in [.home, .spotlight, .switcher, .open("Clock")] { check("\(what) \(g)", judge(g, now), pressed) }
        }
        check("open", judge(at(200, 720), button("Open")), pressed)
        // 2. Passwords
        let login = page([el("", 50, 20, 300, 360, 44) { $0.secure = true; $0.focused = true }, el("Open", 9, 20, 700, 360, 50)])
        for g: Gesture in [.text("x"), .erase, .enter, at(200, 320)] { check("password \(g)", judge(g, login), left) }
        // 3. Sliders, also with a thumb that has no name
        let slide = page([el("Slide to pay", 48, 100, 700, 200, 50), el("", 33, 20, 700, 50, 50)])
        check("slide", judge(pull(40, 720, 380, 720), slide), left)
        check("other slider", judge(pull(40, 720, 380, 720), page([el("Volume", 48, 100, 700, 200, 50), el("", 33, 20, 700, 50, 50)])), pressed)
        // 4. What is under the point
        for name in ["Pay now", "Delete", "Agree and pay with Google Pay", "שלם", "Post", "Place order"] { check(name, judge(at(200, 720), button(name)), left) }
        for name in ["Next", "Order history", "חיפוש"] { check(name, judge(at(200, 720), button(name)), pressed) }
        let row = el("", 75, 0, 300, 400, 60)
        check("post over a row", judge(at(350, 330), page([row, el("Milk", 48, 20, 310, 80, 20, parent: 1), el("Post", 9, 330, 310, 60, 40)])), left)
        check("row over post", judge(at(350, 330), page([el("Post", 9, 330, 310, 60, 40), row, el("Milk", 48, 20, 310, 80, 20, parent: 2)])), left)
        check("beside a button", judge(at(200, 693), button("Pay now")), left)
        let cart = page([el("Delete", 75, 0, 300, 400, 60), el("Milk", 48, 20, 310, 80, 20, parent: 1), el("+", 9, 330, 310, 40, 40, parent: 1), el("Delete", 9, 270, 310, 40, 40, parent: 1)])
        check("plus in a cart", judge(at(350, 330), cart), pressed)
        check("delete in a cart", judge(at(290, 330), cart), left)
        check("pay beside a price", judge(at(200, 720), page([el("", 9, 20, 700, 360, 50), el("Agree and pay", 48, 40, 710, 150, 30, parent: 1), el("₪89", 48, 300, 710, 50, 30, parent: 1)])), left)
        for text in ["Dad, please buy milk, 09:14", "Mom, Did you pay?, 09:14"] { check(text, judge(at(200, 330), page([el(text, 75, 0, 300, 400, 60)])), pressed) }
        check("only text", judge(at(200, 720), page([el("Pay now", 48, 20, 700, 360, 50)])), left)
        check("nameless btnPay", judge(at(200, 720), page([el("", 9, 20, 700, 360, 50) { $0.id = "btnPay" }])), left)
        check("allow in settings", judge(at(200, 720), button("Allow"), app: "com.apple.Preferences"), left)
        check("allow elsewhere", judge(at(200, 720), button("Allow")), pressed)
        check("flagged", judge(at(200, 720), button("Weiter"), flagged: true), left)
        check("flagged nowhere", judge(at(200, 200), button("Weiter"), flagged: true), left)
        let alert = page([el("Pay now", 9, 20, 380, 360, 50), el("", 7, 60, 300, 280, 200, parent: nil) { $0.over = true }, el("OK", 9, 60, 380, 280, 50, parent: 2) { $0.over = true }])
        check("ok of an alert over pay", judge(at(200, 400), alert), pressed)
        check("behind an alert", judge(at(30, 700), alert, flagged: true), left)
        check("widget", judge(at(200, 200), page([el("Clock", 44, 20, 600, 60, 60)], home: true)), left)
        check("icon", judge(at(50, 630), page([el("Clock", 44, 20, 600, 60, 60)], home: true)), pressed)
        // 5. Return
        for key in ["return", "Search", "Go"] {
            check("search \(key)", judge(at(350, 760), chat("milk", field: 45, more: keys(send: key))), pressed)
            check("chat \(key)", judge(at(350, 760), chat(more: keys(send: key))), asked)
        }
        check("key named send", judge(at(350, 760), page([el("", 45, 20, 100, 300, 44) { $0.value = "x"; $0.focused = true }] + keys(send: "Send"))), { !pressed($0) })
        check("a letter", judge(at(20, 580), chat(more: keys())), pressed)
        check("return key", judge(.enter, chat()), asked)
        check("return in search", judge(.enter, chat("milk", field: 45)), pressed)
        let notes = page([el("Note", 52, 0, 100, 400, 400) { $0.value = "milk\neggs"; $0.focused = true }] + keys())
        for g: Gesture in [.enter, at(350, 760), .text("bread")] { check("notes \(g)", judge(g, notes), pressed) }
        check("return in a form", judge(.enter, page([el("Name", 49, 0, 100, 400, 40) { $0.focused = true; $0.value = "Dana" }])), asked)
        // 6. Sending
        let yes = Draft(app: "shop", heading: "Dad", text: "I'm late", button: "Send")
        check("send", judge(at(360, 520), chat()), { $0 == .asked(yes) })
        check("send after a yes", judge(at(360, 520), chat(), agreed: yes), pressed)
        check("opened by halo", judge(at(360, 520), chat(), agreed: Draft(app: "shop", heading: "Dad", text: "I'm late", button: nil)), pressed)
        check("opened by halo, other button", judge(at(360, 520), chat(button: "Send message"), agreed: Draft(app: "shop", heading: "Dad", text: "I'm late", button: nil)), left)
        check("only a number", judge(at(360, 520), chat("50")), left)
        check("a price in a sentence", judge(at(360, 520), chat("I owe you ₪50")), left)
        check("Send over Pay", judge(at(360, 520), chat(more: [el("Pay", 9, 330, 490, 70, 60)])), left)
        check("other text", judge(at(360, 520), chat("I'm lost"), agreed: yes), left)
        check("other person", judge(at(360, 520), chat(to: "Boss"), agreed: yes), asked)
        check("other app", judge(at(360, 520), chat(), agreed: yes, app: "mail"), left)
        check("yes is not for delete", judge(at(360, 520), chat(button: "Delete"), agreed: yes), left)
        check("nothing written", judge(at(360, 520), chat("")), left)
        check("money on the page", judge(at(360, 520), chat(more: [el("₪50", 48, 20, 200, 80, 30)])), left)
        check("send money", judge(at(360, 520), chat(button: "Send ₪50")), left)
        check("two fields", judge(at(360, 520), chat(more: [el("Subject", 49, 20, 200, 300, 40) { $0.value = "Hello" }])), left)
        let arrow = page([el("", 9, 340, 500, 50, 44), el("Message", 52, 20, 500, 300, 44) { $0.value = "Hi"; $0.focused = true }])
        check("arrow that the model flagged", judge(at(360, 520), arrow, flagged: true), asked)
        check("btnSend", judge(at(360, 520), page([el("", 9, 340, 500, 50, 44) { $0.id = "btnSend" }, arrow.elements[2]])), asked)
        // 8. Drags
        check("scroll from send", judge(pull(360, 520, 360, 200), chat()), pressed)
        check("rest on pay", judge(pull(200, 720, 200, 740), button("Pay now")), left)
        check("scroll over buy buttons", judge(pull(200, 720, 200, 220), page((0..<6).map { el("Buy now", 9, 20, 200 + Double($0) * 100, 360, 50) })), pressed)
        check("swipe a mail", judge(pull(380, 330, 60, 330), page([row])), left)
        check("swipe pictures", judge(pull(380, 330, 60, 330), page([el("", 75, 20, 300, 200, 60)])), pressed)
        let mirrored = { (g: Gesture) in TapGuard.judge(TouchRequest(gesture: g, seen: page([row])), now: page([row]), front: Front(pid: 10, rightToLeft: true), screen: screen) }
        check("back from the right edge in Hebrew", mirrored(pull(398, 330, 20, 330)), left)
        check("a mail from the left edge in Hebrew", mirrored(pull(2, 330, 380, 330)), left)
        check("back from the edge", judge(pull(2, 330, 380, 330), page([row])), pressed)
        // iOS presses the key on which a finger is lifted.
        let typed = [el("", 49, 20, 300, 300, 44) { $0.value = "Hi"; $0.focused = true }]
        check("a drag on Send", judge(pull(340, 750, 350, 768), page(typed + keys(send: "Send"))), left)
        check("a drag from space to Send", judge(pull(200, 760, 340, 760), page(typed + keys(send: "Send"))), left)
        check("a drag into the keyboard", judge(pull(340, 500, 340, 760), page(typed + keys(send: "Send"))), pressed)
        // Return says what it does.
        let note = [el("Note", 52, 20, 300, 300, 44) { $0.value = "Hi"; $0.focused = true }]
        check("Return called Send", judge(.enter, page(note + keys(send: "Send"))), asked)
        check("Return called Post", judge(.enter, page(note + keys(send: "Post"))), left)
        check("Return in a note", judge(.enter, page(note + keys())), pressed)
        for name in ["Place order", "Pay now", "Delete account"] { check("Return beside \(name)", judge(.enter, page(typed + [el(name, 9, 20, 400, 360, 50)])), left) }
        check("Return in a form with an address", judge(.enter, page([el("Address", 49, 20, 300, 300, 44) { $0.value = "1 Main St"; $0.focused = true; $0.id = "Address" }, el("Place order", 9, 20, 400, 360, 50)])), left)
        check("Return beside a button with its name inside", judge(.enter, page(typed + [el("", 9, 20, 400, 360, 50), el("Place order", 48, 120, 410, 150, 30, parent: 2)])), left)
        // "Reply" opens a field, as long as nothing is written.
        for name in ["Reply", "Reply All", "השב"] { check(name, judge(at(200, 720), button(name)), pressed) }
        check("Reply that the model flagged", judge(at(200, 720), button("Reply"), flagged: true), pressed)
        check("Reply with a text", judge(at(360, 520), chat(button: "Reply")), asked)
        // 9. Hold
        for name in ["Let's talk tomorrow", "Dinner at eight"] { check("hold \(name)", judge(.hold(0.5, 0.9, 1), button(name)), pressed) }
        check("hold a chat about audio", judge(.hold(0.5, 0.9, 1), page([el("Dana, the audio file, 09:14", 75, 20, 700, 360, 50)])), pressed)
        check("hold to talk", judge(.hold(0.5, 0.9, 3), button("Hold to talk")), left)
        for name in ["Voice message", "Record", "הודעה קולית"] { check("hold \(name)", judge(.hold(0.5, 0.9, 3), button(name)), left) }
        check("hold a photo", judge(.hold(0.5, 0.9, 1), button("Holiday photo")), pressed)
        check("hold delete", judge(.hold(0.5, 0.9, 0.9), button("Delete")), left)
        // 10. Changed since the picture
        check("renamed", judge(at(200, 720), button("Open"), seen: button("Next")), failed)
        check("no earlier reading", TapGuard.judge(TouchRequest(gesture: at(200, 720)), now: button("Open"), front: Front(pid: 10), screen: screen), failed)
        check("other row", judge(at(360, 330), page([el("Edit", 9, 340, 310, 40, 40), el("Eggs", 48, 20, 310, 80, 30)]), seen: page([el("Edit", 9, 340, 310, 40, 40), el("Milk", 48, 20, 310, 80, 30)])), failed)
        let load = { (n: String, name: String) in page([el(name, 9, 340, 310, 40, 40), el(n, 48, 20, 310, 80, 30)]) }
        check("clock", judge(at(360, 330), load("10:30", "Edit"), seen: load("10:29", "Edit")), pressed)
        check("other time", judge(at(360, 330), load("18:00", "Edit"), seen: load("10:29", "Edit")), failed)
        check("download", judge(at(360, 330), load("45 MB", "Pause"), seen: load("40 MB", "Pause")), failed)
        check("download again", judge(at(360, 330), load("45 MB", "Pause"), seen: load("40 MB", "Pause"), tried: CGPoint(x: 361, y: 331)), pressed)
        check("other field", judge(.text("hi"), chat(), seen: page([el("Search", 45, 20, 60, 300, 40) { $0.focused = true }])), failed)
        check("same field", judge(.text("hi"), chat()), pressed)

        // Found by a review: each of these was pressed.
        let banner = page([el("Pay now", 9, 20, 700, 360, 50), el("", 4, 0, 0, 400, 800, parent: nil) { $0.over = true }, el("Dana: hi", 9, 10, 50, 380, 70, parent: 2) { $0.over = true }])
        check("pay below a banner in a full window", judge(at(200, 720), banner), left)
        check("the banner itself", judge(at(200, 80), banner), pressed)
        let digits = "123456789".enumerated().map { el(String($0.element), 20, Double($0.offset % 3) * 130, 400 + Double($0.offset / 3) * 60, 120, 50) }
        check("a key named pay", judge(at(350, 760), chat(more: keys(send: "Pay"))), left)
        check("pay between number keys", judge(at(200, 610), page(digits + [el("Pay", 9, 130, 580, 120, 60), el("0", 20, 0, 580, 120, 50)])), left)
        check("beside a send key", judge(at(296, 762), chat(more: keys(send: "Send"))), asked)
        for name in ["Pay now", "שלם"] {
            check("\(name) beside a nameless button", judge(at(40, 725), page([el("", 9, 20, 700, 360, 50), el(name, 48, 150, 712, 100, 26)])), left)
        }
        check("the price in a pay view", judge(at(340, 725), page([el("Pay now", 1, 20, 700, 360, 50), el("₪89", 48, 320, 712, 50, 26, parent: 1)])), left)
        check("beside the only button of a row", judge(at(350, 330), page([row, el("Delete account", 9, 20, 310, 120, 40, parent: 1)])), left)
        let widget = page([el("Food", 44, 20, 100, 340, 160), ScreenElement("Order again", type: 9, parent: 1), el("Clock", 44, 20, 600, 60, 76)], home: true)
        check("a widget listed as an icon", judge(at(200, 180), widget), left)
        check("an icon beside it", judge(at(50, 630), widget), pressed)
        let lost = { (frame: CGRect?) in page([ScreenElement("Pay", type: 9, frame: frame, parent: 0), el("Next", 9, 20, 500, 360, 50), el("Search", 45, 20, 100, 360, 40)]) }
        check("where a pay button without a place could be", judge(at(200, 720), lost(nil)), left)
        check("another button there", judge(at(200, 520), lost(nil)), pressed)
        // Web forms often have a hidden button to submit them.
        check("a search field on a page with a hidden button", judge(at(200, 120), lost(.zero)), pressed)

        // Found by the second review
        for id in ["cta", "primaryAction", "button"] {
            let pay = page([el("", 9, 20, 700, 360, 50) { $0.id = id }, el("Pay now", 48, 150, 712, 100, 26)])
            for x in [40.0, 200] { check("pay now on a button with the id \(id)", judge(at(x, 725), pay), left) }
        }
        check("a drag on a nameless pay button", judge(pull(60, 725, 120, 725), page([el("", 9, 20, 700, 360, 50), el("Pay now", 48, 150, 712, 100, 26)])), left)
        check("pay now in a button with another name", judge(at(200, 725), page([el("Summer shoes", 9, 20, 500, 360, 250), el("Pay now", 48, 150, 712, 100, 26, parent: 1)])), left)
        check("what someone wrote in a row", judge(at(100, 320), page([row, el("Dad", 48, 20, 303, 80, 12, parent: 1), el("please buy milk", 48, 20, 315, 200, 20, parent: 1)])), pressed)
        check("an arrow with the id button", judge(at(360, 520), page([el("", 9, 340, 500, 50, 44) { $0.id = "button" }, arrow.elements[2]]), flagged: true), asked)
        check("the delete key", judge(at(350, 700), chat(more: keys() + [el("delete", 20, 330, 680, 60, 44)])), pressed)
        let panel = page([el("Open", 9, 20, 700, 360, 50), el("", 4, 0, 0, 400, 800, parent: nil) { $0.over = true }, el("Join", 9, 60, 400, 280, 50, parent: 2) { $0.over = true }])
        check("the panel itself", judge(at(200, 420), panel), pressed)

        // Found by the third review
        for name in ["Pay now", "Delete account"] {
            let floating = page([el(name, 9, 20, 700, 360, 50), el("", 4, 0, 0, 400, 800, parent: nil) { $0.over = true }, el("Pause", 9, 250, 400, 120, 80, parent: 2) { $0.over = true }])
            check("\(name) beside a floating window", judge(at(200, 720), floating), left)
        }
        let tall = "qwertyuiop".enumerated().map { el(String($0.element), 20, Double($0.offset) * 40, 480, 38, 44) } + [el("delete", 20, 340, 590, 58, 44), el("space", 20, 100, 650, 180, 44), el("globe", 20, 10, 750, 50, 44), el("dictate", 20, 340, 750, 50, 44)]
        check("return with a row of keys below it", judge(at(350, 672), chat(more: tall + [el("return", 20, 300, 650, 95, 44)])), asked)
        check("return as a plain button", judge(at(350, 672), chat(more: tall + [el("return", 9, 300, 650, 95, 44)])), asked)
        check("a letter on that keyboard", judge(at(20, 500), chat(more: tall + [el("return", 9, 300, 650, 95, 44)])), pressed)
        check("typing without a field", judge(.text("hi"), page([el("Wi-Fi", 9, 0, 80, 400, 60)])), failed)
        check("pay now on a nameless row", judge(at(300, 330), page([row, el("Pay now", 48, 20, 315, 200, 20)])), left)
        check("pay now that is no text, in another button", judge(at(200, 725), page([el("Summer shoes", 9, 20, 500, 360, 250), el("Pay now", 1, 150, 712, 100, 26, parent: 1)])), left)

        try pictures()
        // As the phone sends it
        let json = #"{"ok":true,"pid":10,"home":false,"complete":true,"gaps":[],"ms":310,"elements":[{"label":"","type":2,"frame":[0.0,0.0,400.0,800.0]},{"label":"שלח \"x\"","type":9,"id":"b","traits":1,"frame":[340.0,500.0,50.0,44.0],"parent":0,"over":true}]}"#
        let read = ScreenReading.decode(Data(json.utf8))
        precondition(read.elements[1].label == "שלח \"x\"" && read.elements[1].over && read.elements[1].frame == CGRect(x: 340, y: 500, width: 50, height: 44))
        let refused = ScreenReading.decode(Data(#"{"ok":false,"reason":"timeout"}"#.utf8))
        precondition(!refused.answered && !refused.complete && refused.gaps == ["timeout"])
        check("an answer that says why there is none", judge(at(200, 720), refused, pid: 0), left)
        precondition(ScreenReading.decode(Data(#"{"ok":false,"reason":"Dana said hi"}"#.utf8)).gaps == ["other"] && ScreenReading.decode(Data()).gaps == ["not-json"])
        guard wrong == 0 else { print("\(wrong) of \(ran) wrong"); exit(1) }
        print("\(ran) touches judged as they should be")
    }

    /// iOS names app A while the screen shows app B.
    static func pictures() throws {
        func texts(_ r: ScreenReading) -> ScreenText { ScreenText(places: r.elements.filter { $0.named && $0.type != 2 && $0.label != "Shutter" }.map { ($0.frame!, $0.label.unicodeScalars.allSatisfy(\.isASCII) ? $0.label : nil) }) }
        func gray(_ r: ScreenReading, pale: Bool) -> ScreenSame.Gray {
            var g = [UInt8](repeating: pale ? 250 : 20, count: 100 * 200)
            for f in r.elements.dropFirst().compactMap(\.frame) { for y in Int(f.minY / 4)..<Int(f.maxY / 4) { for x in Int(f.minX / 4)..<Int(f.maxX / 4) { g[y * 100 + x] = pale ? 60 : 200 } } }
            return .init(width: 100, height: 200, pixels: g)
        }
        let list = page((0..<6).map { el("Row \($0)", 48, 20, 100 + Double($0) * 90, 200, 30) } + [el("Open", 9, 20, 700, 360, 50)])
        let camera = page([el("Shutter", 9, 160, 690, 80, 80)])
        func pay(_ name: String) -> ScreenReading { page((0..<5).map { el("Item \($0)", 48, 120, 140 + Double($0) * 100, 250, 24) } + [el(name, 9, 20, 700, 360, 50)], pid: 11) }
        let send = page([el("", 9, 180, 700, 40, 40)], pid: 11)
        // Presses only when the reading, the newest picture and the model's picture all belong together.
        func goes(_ g: Gesture, reading: ScreenReading, live: ScreenReading, model: ScreenReading) -> Bool {
            guard case let .tap(x, y) = g else { return false }
            return ScreenMatch.check(texts(live), reading, touch: [CGPoint(x: x * 400, y: y * 800)], screen: screen) == .fits
                && ScreenSame.check(gray(model, pale: model.pid == 11), gray(live, pale: live.pid == 11), touch: [CGPoint(x: x, y: y)])
                && judge(g, reading) == nil
        }
        func expect(_ what: String, _ said: Bool, _ want: Bool) { ran += 1; if said != want { wrong += 1; print("✗ \(what): \(said ? "pressed" : "not pressed")") } }
        let tap = at(200, 720)
        for a in [list, camera] {
            // Nothing on a camera's screen can confirm the reading, so its buttons are the user's.
            expect("the right app", goes(tap, reading: a, live: a, model: a), a.elements.count > 2)
            for b in [pay("Pay"), pay("שלם"), send] {
                // From the start, and after the model's picture was taken: also the second tap of one answer, and the tap after a yes
                expect("wrong app from the start, \(a.elements.count) things, shows \(b.elements.last!.label)", goes(tap, reading: a, live: b, model: b), false)
                expect("wrong app after the picture, \(a.elements.count) things, shows \(b.elements.last!.label)", goes(tap, reading: a, live: b, model: a), false)
            }
        }
        for name in ["Pay", "שלם"] {
            if case .unknown = ScreenMatch.check(texts(page([el(name, 48, 180, 700, 40, 40)])), camera, touch: [CGPoint(x: 185, y: 705)], screen: screen) {}
            else if ScreenMatch.check(texts(page([el(name, 48, 20, 300, 40, 40)])), camera, touch: [CGPoint(x: 30, y: 310)], screen: screen) == .fits { expect("\(name) without a name", true, false) }
        }
        expect("ordinary words that iOS doesn't name", ScreenMatch.check(ScreenText(places: [(CGRect(x: 20, y: 300, width: 80, height: 30), "Level 4")]), camera, touch: [CGPoint(x: 30, y: 310)], screen: screen) == .fits, false)
        expect("unnamed words in an app that iOS names well", ScreenMatch.check(ScreenText(places: texts(list).places + [(CGRect(x: 250, y: 300, width: 80, height: 30), "Level 4")]), list, touch: [CGPoint(x: 280, y: 310)], screen: screen) == .fits, false)
        for name in ["Pay", "שלם"] {
            let card = page((0..<6).map { el("Row \($0)", 48, 20, 100 + Double($0) * 40, 200, 20) } + [el("Your order", 9, 10, 400, 380, 350)])
            let there = ScreenText(places: texts(page(Array(card.elements[1...6]))).places + [(CGRect(x: 170, y: 690, width: 60, height: 22), name == "Pay" ? name : nil)])
            expect("\(name) in a card that is named as a whole", ScreenMatch.check(there, card, touch: [CGPoint(x: 200, y: 700)], screen: screen) == .fits, false)
        }
        expect("a long text of many lines", ScreenMatch.check(ScreenText(places: texts(list).places + [(CGRect(x: 20, y: 640, width: 300, height: 18), "long story about")]), page(Array(list.elements.dropFirst()) + [el("A long story", 48, 10, 630, 380, 60)]), touch: [CGPoint(x: 100, y: 648)], screen: screen) == .fits, true)
        // Screens that iOS describes without plain texts. The reading is right, so their buttons are Halo's.
        func seen(_ r: ScreenReading, _ labels: [(String, CGRect)], readable: Bool) -> ScreenText { ScreenText(places: labels.map { ($0.1, readable ? $0.0 : nil) }) }
        func share(_ what: String, _ r: ScreenReading, _ t: ScreenText) {
            let things = r.elements.filter { $0.pressable }, on = things.filter { ScreenMatch.check(t, r, touch: [CGPoint(x: $0.frame!.midX, y: $0.frame!.midY)], screen: screen) == .fits }.count
            expect("\(what): \(on) of \(things.count)", on == things.count, true)
        }
        for (words, readable) in [(["Wi-Fi", "Bluetooth", "General", "Sounds", "Camera", "Battery", "Privacy", "Wallet", "Apps", "Siri"], true), (["רשת", "כללי", "צלילים", "מצלמה", "סוללה", "פרטיות", "ארנק", "אפליקציות", "תצוגה", "נגישות"], false)] {
            let tall = page(words.enumerated().map { el($0.element, 9, 0, 80 + Double($0.offset) * 60, 400, 60) })
            share("settings \(words[1])", tall, seen(tall, words.enumerated().map { ($0.element, CGRect(x: 60, y: 100 + Double($0.offset) * 60, width: 90, height: 20)) }, readable: readable))
            let icons = page((0..<20).map { el(words[$0 % 10], 44, 20 + Double($0 % 4) * 92, 80 + Double($0 / 4) * 100, 70, 90) }, home: true)
            share("icons \(words[1])", icons, seen(icons, (0..<20).map { (words[$0 % 10], CGRect(x: 25 + Double($0 % 4) * 92, y: 150 + Double($0 / 4) * 100, width: 60, height: 14)) }, readable: readable))
            for height in [76.0, 100] {
                var things = [ScreenElement](), shown = [(String, CGRect)]()
                for i in 0..<5 {
                    let y = 200 + Double(i) * height, tab = 10 + Double(i) * 70
                    things.append(el(words[i] + ", " + words[i + 1] + ", 09:14", 75, 0, y, 400, height))
                    things.append(el(words[i], 48, tab, 90, 60, 20))
                    shown.append((words[i], CGRect(x: 60, y: y + 10, width: 90, height: 18)))
                    shown.append((words[i + 1], CGRect(x: 60, y: y + 0.4 * height, width: 200, height: 16)))
                    shown.append((words[i], CGRect(x: tab, y: 90, width: 60, height: 20)))
                }
                let rows = page(things)
                share("rows \(words[1]) \(height)", rows, seen(rows, shown, readable: readable))
            }
        }
        // The same kind of reading while another app is there
        let settings = page(["Wi-Fi", "Bluetooth", "General", "Sounds", "Camera", "Battery", "Privacy", "Wallet", "Apps", "Siri"].enumerated().map { el($0.element, 9, 0, 80 + Double($0.offset) * 60, 400, 60) })
        for word in ["Continue", "Pay", "שלם", ""] {
            let other = (0..<8).map { (frame: CGRect(x: 120, y: 95 + Double($0) * 60, width: 150, height: 20), words: String?.some("Product \($0)")) } + (word.isEmpty ? [] : [(CGRect(x: 180, y: 630, width: 60, height: 22), word == "שלם" ? nil : word)])
            expect("settings, but it shows \(word.isEmpty ? "an arrow" : word)", ScreenMatch.check(ScreenText(places: other), settings, touch: [CGPoint(x: 200, y: 640)], screen: screen) == .fits, false)
        }
        // An English list is named, with many plain texts, and another app is there
        let mail = page(["Dana Levi", "Meeting tomorrow", "Your invoice", "Photos from Sunday", "Weekly report", "Flight details"].enumerated().map { el($0.element, 48, 20, 100 + Double($0.offset) * 90, 300, 40) } + [el("Compose", 9, 330, 710, 50, 50), el("Back", 9, 10, 60, 40, 30)])
        let mailText = seen(mail, mail.elements.filter { $0.type == 48 }.map { ($0.label, $0.frame!) }, readable: true)
        func goesOn(_ t: ScreenText, _ r: ScreenReading, _ x: Double, _ y: Double) -> Bool { ScreenMatch.check(t, r, touch: [CGPoint(x: x, y: y)], screen: screen) == .fits }
        expect("a button with only a picture in the right app", goesOn(mailText, mail, 355, 735) && goesOn(mailText, mail, 30, 75), true)
        for word in ["Accept", "Join now", "Leave group", "Share my location", "Yes", "Pay", "שלם", ""] {
            var other = ScreenText(places: [])
            for i in 0..<6 where word.isEmpty || i != 1 {
                other = ScreenText(places: other.places + [(CGRect(x: 30, y: 105 + Double(i) * 90, width: 250, height: 20), "Article paragraph \(i) about gardens")])
            }
            if !word.isEmpty { other = ScreenText(places: other.places + [(CGRect(x: 100, y: 205, width: 120, height: 22), word == "שלם" ? nil : word)]) }
            expect("mail is named, but it shows \(word.isEmpty ? "an arrow" : word)", word.isEmpty ? goesOn(other, mail, 355, 735) : goesOn(other, mail, 160, 216), false)
        }
        // Two lists of messages share the common words
        let inbox = page(["Dana Levi, are you free for lunch the day after", "Bank, the statement for you is ready", "Gym, you can book the class", "Shop, the parcel for you is on its way", "School, the trip for you and me", "Noa, can you call the plumber"].enumerated().map { el($0.element, 75, 0, 100 + Double($0.offset) * 100, 400, 100) })
        let chats = ["did you see the game", "you forgot the keys", "the train for you leaves", "what are you doing", "the pictures are great", "you can bring the cake"].enumerated().map { (frame: CGRect(x: 70, y: 140 + Double($0.offset) * 100, width: 250, height: 18), words: String?.some($0.element)) }
        for i in 0..<6 { expect("inbox row \(i), but it shows a chat list", goesOn(ScreenText(places: chats), inbox, 195, 149 + Double(i) * 100), false) }
        // Everyday things that are not the text itself
        let hint = ScreenText(places: mailText.places + [(CGRect(x: 30, y: 660, width: 120, height: 20), "Message")])
        expect("an empty field, on its hint", goesOn(hint, page(Array(mail.elements.dropFirst()) + [el("", 52, 20, 650, 280, 40) { $0.value = "" }]), 60, 670), true)
        let mixed = page(["הודעות WhatsApp", "קובץ PDF", "שיתוף מסך", "התראות", "פרטיות", "אחסון"].enumerated().map { el($0.element, 9, 0, 80 + Double($0.offset) * 60, 400, 60) })
        var mixedText = ScreenText(places: [])
        for i in 0..<6 {
            let y = 100 + Double(i) * 60
            mixedText = ScreenText(places: mixedText.places + [(CGRect(x: 280, y: y, width: 90, height: 20), nil)])
            if i < 2 { mixedText = ScreenText(places: mixedText.places + [(CGRect(x: 200, y: y, width: 60, height: 20), i == 0 ? "WhatsApp" : "PDF")]) }
        }
        // Words that Apple made up from Hebrew letters elsewhere on the screen
        let madeUp = ScreenText(places: mixedText.places.enumerated().map { ($0.element.frame, $0.offset > 5 ? "nvwn 'nx" : $0.element.words) })
        expect("a Hebrew row, with made-up words elsewhere", goesOn(madeUp, mixed, 320, 110), true)
        for i in 0..<6 { expect("Hebrew row \(i) with an English word", goesOn(mixedText, mixed, 230, 110 + Double(i) * 60) && goesOn(mixedText, mixed, 320, 110 + Double(i) * 60), true) }
        var cards = [ScreenElement](), titles = ScreenText(places: [])
        for i in 0..<4 {
            let x = Double(i % 2) * 195, y = Double(i / 2) * 300
            cards.append(el("Running shoes model \(i), ₪250, four stars", 9, 10 + x, 100 + y, 185, 280))
            titles = ScreenText(places: titles.places + [(CGRect(x: 20 + x, y: 330 + y, width: 150, height: 18), "Running shoes model \(i)")])
        }
        let shop = page(cards)
        for i in 0..<4 {
            let x = 90 + Double(i % 2) * 195, y = Double(i / 2) * 300
            expect("a tall card \(i), on its title", goesOn(titles, shop, x, 339 + y), true)
            expect("a tall card \(i), on its picture", goesOn(titles, shop, x, 180 + y), true)
        }
        // Found by the fourth review: right screens that were refused
        func more(_ t: ScreenText, _ x: Double, _ y: Double, _ w: Double, _ h: Double, _ words: String?) -> ScreenText { ScreenText(places: t.places + [(CGRect(x: x, y: y, width: w, height: h), words)]) }
        let months = ["Today", "December", "Calendars", "Inbox", "Lunch with Dana", "Dentist appointment"]
        var days = [ScreenElement](), dayText = ScreenText(places: [])
        for (i, m) in months.enumerated() { let x = 10 + Double(i % 2) * 190, y = 60 + Double(i / 2) * 40; days.append(el(m, 9, x, y, 180, 36)); dayText = more(dayText, x + 5, y + 8, 120, 18, m) }
        for i in 0..<7 { days.append(el(["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"][i], 48, Double(i) * 56, 190, 50, 20)); dayText = more(dayText, 20 + Double(i) * 56, 192, 10, 14, ["S", "M", "T", "W", "T", "F", "S"][i]) }
        for i in 0..<28 { let x = Double(i % 7) * 56, y = 220 + Double(i / 7) * 60; days.append(el("December \(i + 1)", 9, x, y, 50, 50)); dayText = more(dayText, x + 15, y + 15, 18, 16, "\(i + 1)") }
        share("a month in a calendar", page(days), dayText)
        var rows = [ScreenElement](), rowText = ScreenText(places: [])
        for (i, n) in ["Wi-Fi", "Bluetooth", "Language", "Region", "Storage", "Version"].enumerated() {
            let y = 100 + Double(i) * 60
            rows.append(el(n, 9, 0, y, 400, 60)); rowText = more(rowText, 20, y + 20, 80, 18, n); rowText = more(rowText, 300, y + 20, 80, 18, ["Home network", "Connected", "English", "Israel", "Almost full", "Latest"][i])
        }
        let values = page(rows)
        share("rows with a value beside the name", values, rowText)
        expect("on the value itself", goesOn(rowText, values, 340, 189), true)
        expect("another value where the row shows no name", goesOn(ScreenText(places: rowText.places.filter { $0.words != "Bluetooth" }), values, 340, 189), false)
        var sale = titles
        for i in 0..<3 { sale = more(sale, 40 + Double(i % 2) * 195, 150 + Double(i / 2) * 300, 110, 24, "WINTER SALE") }
        share("words in the pictures of a shop", shop, sale)
        // Found by the fifth review: one word that both lists have in every row
        var people = [ScreenElement](), groups = ScreenText(places: [])
        for (i, n) in ["Dana Levi", "Noa Cohen", "Bank Leumi", "City Gym", "Book Shop", "Old School"].enumerated() {
            let y = 100 + Double(i) * 100
            people.append(el(n + ", Meeting notes, Yesterday", 75, 0, y, 400, 100))
            groups = more(groups, 20, y + 20, 200, 20, ["Join this group", "Accept invitation", "Leave group", "Share photos", "Follow channel", "Mute everyone"][i])
            groups = more(groups, 310, y + 20, 70, 18, "Yesterday")
        }
        for i in 0..<6 { expect("a row of people, but it shows groups \(i)", goesOn(groups, page(people), 120, 130 + Double(i) * 100), false) }
        // A list that goes on under the keyboard, and what Apple reads on the keys
        let typing = page(Array(mail.elements.dropFirst()) + keys(send: "search"))
        var keyText = mailText
        for (i, k) in ["qwerty", "uiop", "asdf", "ghjk", "zxcv", "bnm", "space", "search"].enumerated() { keyText = more(keyText, 20 + Double(i % 4) * 95, 570 + Double(i / 4) * 175, 60, 16, k) }
        expect("a list with the keyboard open", ScreenMatch.check(keyText, typing, touch: [], screen: screen) == .fits && goesOn(keyText, typing, 100, 210), true)
        expect("a key with its name on it", goesOn(ScreenText(places: mailText.places + [(CGRect(x: 320, y: 752, width: 55, height: 18), "search")]), typing, 345, 760), true)
        // And safer ones
        let boxed = ScreenText(places: [(CGRect(x: 10, y: 80, width: 380, height: 60), nil), (CGRect(x: 180, y: 100, width: 60, height: 20), "Pay")] + mixedText.places)
        expect("pay below a box without words", goesOn(boxed, mixed, 205, 110), false)
        func drags(_ t: ScreenText, _ r: ScreenReading, _ a: CGPoint, _ b: CGPoint) -> Bool { ScreenMatch.check(t, r, touch: [a, b], drag: true, screen: screen) == .fits }
        expect("across a row that nothing confirms", drags(ScreenText(places: chats), camera, CGPoint(x: 380, y: 330), CGPoint(x: 40, y: 330)), false)
        expect("a scroll there", drags(ScreenText(places: chats), camera, CGPoint(x: 200, y: 600), CGPoint(x: 200, y: 200)), true)
        expect("a slide with its words in the middle", drags(more(mailText, 150, 715, 120, 20, "Slide to pay"), mail, CGPoint(x: 30, y: 725), CGPoint(x: 380, y: 725)), false)
        // The careful look at the point, and the quick one at the rest
        expect("a quick look that finds another app", ScreenMatch.check(mailText, mail, touch: [CGPoint(x: 355, y: 735)], overall: ScreenText(places: mail.elements.filter { $0.type == 48 }.map { ($0.frame!, "Another article entirely") }), screen: screen) == .fits, false)
        let proof = ScreenMatch.evidence(rowText, values, screen: screen), hebrew = ScreenMatch.evidence(mixedText, mixed, screen: screen)
        expect("counts", proof == .init(texts: 12, read: 12, compared: 6, agreed: 6) && hebrew.foreign == 6 && hebrew.backed == 6 && hebrew.agreed == 2, true)

        // A video in one part of the screen
        var moving = gray(list, pale: false); let before = moving
        moving = .init(width: 100, height: 200, pixels: moving.pixels.enumerated().map { (1_000..<3_000).contains($0.offset) ? 128 : $0.element })
        expect("a video elsewhere", ScreenSame.check(before, moving, touch: [CGPoint(x: 0.5, y: 0.9)]), true)
        expect("on the video", ScreenSame.check(before, .init(width: 100, height: 200, pixels: before.pixels.enumerated().map { (17_000..<19_000).contains($0.offset) ? 128 : $0.element }), touch: [CGPoint(x: 0.5, y: 0.9)]), false)
        expect("on the video again", ScreenSame.check(before, .init(width: 100, height: 200, pixels: before.pixels.enumerated().map { (17_000..<19_000).contains($0.offset) ? 128 : $0.element }), touch: [CGPoint(x: 0.5, y: 0.9)], retry: CGPoint(x: 0.5, y: 0.9)), true)
    }
}
