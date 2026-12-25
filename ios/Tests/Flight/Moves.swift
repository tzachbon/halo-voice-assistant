// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import Foundation

/// What a model asks for, turned into gestures. No model, network or phone.
@main enum MoveChecks {
    static func main() {
        func read(_ name: String, _ json: String, _ size: (Double, Double) = (588, 1280)) -> PhoneMove { .read(name, json, size: size) }
        // Pixels of the picture become fractions of the screen, and nothing lands outside it.
        precondition(read("tap", #"{"target":"4","x":294,"y":640}"#) == .tap(0.5, 0.5))
        for bad in [#"{"x":600,"y":10}"#, #"{"x":-1,"y":10}"#, #"{"x":10}"#, "nonsense"] {
            guard case .refused = read("tap", bad) else { preconditionFailure(bad) }
        }
        precondition(read("tap", #"{"x":294,"y":640,"then":[{"target":"5","x":147,"y":320}]}"#) == .taps([CGPoint(x: 0.5, y: 0.5), CGPoint(x: 0.25, y: 0.25)]))
        guard case .refused = read("tap", #"{"x":294,"y":640,"then":[{"x":900,"y":320}]}"#) else { preconditionFailure() }
        precondition(read("press_and_hold", #"{"target":"Mail","x":294,"y":640}"#) == .hold(0.5, 0.5, Gesture.press) && read("press_and_hold", #"{"x":294,"y":640,"seconds":3}"#) == .hold(0.5, 0.5, 3))
        // To see what is further down, the finger moves up.
        guard case .gestures(let down) = read("scroll", #"{"direction":"down","amount":"page"}"#), case .drag(_, let from, _, let to, _) = down[0], from > to else { preconditionFailure() }
        // Everything a model can ask for is a gesture the phone takes.
        for (name, json) in [("scroll", #"{"direction":"left","amount":"half"}"#), ("press", #"{"button":"back"}"#), ("press", #"{"button":"delete","times":3}"#),
                             ("open_app", #"{"name":"App Store"}"#), ("drag", #"{"from_x":10,"from_y":10,"to_x":500,"to_y":10}"#), ("scroll", #"{"direction":"up","amount":"page","y":1279}"#)] {
            guard case .gestures(let steps) = read(name, json) else { preconditionFailure(name) }
            precondition(steps.allSatisfy(FlightPolicy.supports), "\(name) \(json)")
        }
        // Long and curly text goes in pieces the keyboard has.
        guard case .gestures(let typed) = read("type_text", "{\"text\":\"\u{201C}Caf\u{E9}\u{201D} " + String(repeating: "a", count: 300) + "\",\"submit\":true}") else { preconditionFailure() }
        precondition(typed.count == 4 && typed.last == .enter && typed.allSatisfy(FlightPolicy.supports))
        guard case .refused = read("type_text", #"{"text":"日本"}"#) else { preconditionFailure() }
        let us = TypingLayout.selected(TypingLayout.defaultID)
        let turkishQ = TypingLayout.selected("tr-t-k0-osx-qwerty-var")
        let phrase = "İstanbul, Iğdır, Çeşme, Özgür, ŞÜKRÜ! 50 ₺"
        precondition(PhoneMove.typing(phrase.decomposedStringWithCanonicalMapping, layout: turkishQ) == [.text(phrase)])
        precondition(PhoneMove.typing("Çay\r\n“İyi”", layout: turkishQ) == [.text("Çay"), .enter, .text("\"İyi\"")])
        precondition(PhoneMove.typing("Café", layout: us) == [.text("Café")])
        precondition(PhoneMove.typing("Çay🧭", layout: turkishQ) == nil)
        precondition(PhoneMove.typing("عربي", layout: .selected("ar-t-k0-osx")) == [.text("عربي")])
        precondition(PhoneMove.typing("Привет", layout: .selected("ru-t-k0-osx")) == [.text("Привет")])
        precondition(PhoneMove.typing("hello", layout: .screen) == nil)
        precondition(PhoneMove.critical(#"{"x":1,"critical":true}"#) && !PhoneMove.critical(#"{"x":1,"critical":"true"}"#) && !PhoneMove.critical("{"))
        precondition(!PhoneMove.tools(pixels: false, layout: .screen).contains { $0["name"] as? String == "type_text" })
        precondition(us.refusal("Şükrü ş").contains("US keyboard doesn't have Ş ş."))
        let prefix = String(repeating: "a", count: 119)
        let chunks = PhoneMove.typing(prefix + "ışık", layout: turkishQ)
        precondition(chunks == [.text(prefix), .text("ışık")])
        precondition(chunks!.allSatisfy { FlightPolicy.supports($0, layout: turkishQ) })
        precondition(PhoneMove.typing(String(repeating: "ü", count: 2001), layout: turkishQ) == nil)
        // A model once ended a call because it was done.
        precondition(PhoneMove.farewell("goodbye", heard: "Okay, goodbye."))
        precondition(!PhoneMove.farewell("Open Calculator", heard: "Open Calculator and work out 47 times 36."))
        precondition(!PhoneMove.farewell("", heard: "Goodbye") && !PhoneMove.farewell("end the call", heard: "Open Maps"))
        // Only a whole sentence is done without a model.
        precondition(PhoneMove.instant("Open the Camera app, please.") == .open("camera") && PhoneMove.instant("Go home.") == .home)
        for longer in ["Open Calculator and work out 47 times 36.", "Open the last photo in my library", "Go home and rest", "Home", "Open"] { precondition(PhoneMove.instant(longer) == nil, longer) }
        // An app named first can open before the sentence ends.
        precondition(PhoneMove.opening("Open Notes and") == "notes" && PhoneMove.opening("In the Maps app, how long") == "maps")
        for early in ["Open Notes", "Open the last photo in my library and", "In a minute remind me", "What's in Maps, and"] { precondition(PhoneMove.opening(early) == nil, early) }
        print("Passed model steps, typing, goodbyes and instant commands")
    }
}
