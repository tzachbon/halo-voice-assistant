import Foundation

/// Where text is in a picture. `words` is nil unless Apple can read the script and is sure of it.
struct ScreenText: Sendable { let places: [(frame: CGRect, words: String?)] }

/// Whether a picture and a reading show the same screen. iOS sometimes keeps naming the app that was there before, and then only the picture knows.
enum ScreenMatch {
    enum Result: Equatable { case fits, other, unknown(String) }
    /// How much of the text that iOS names has to be in the picture. T1a sets these on the phone.
    static let share = 0.6, few = 4
    private static func latin(_ text: String) -> Bool { text.unicodeScalars.contains { $0.properties.isAlphabetic && $0.value < 0x250 } }

    /// `touch` is empty for typing, and for a picture that only goes to the model. `drag`: the points are where a finger moves, and presses nothing.
    static func check(_ text: ScreenText, _ reading: ScreenReading, touch: [CGPoint], drag: Bool = false, screen: CGSize) -> Result {
        let whole = CGRect(origin: .zero, size: screen), room = screen.width * screen.height
        let named = reading.elements.filter { e in
            guard e.placed, let f = e.frame, e.named || !(e.value ?? "").isEmpty else { return false }
            return f.width * f.height < room * 0.6
        }
        func holds(_ frame: CGRect, _ place: CGRect) -> Bool { frame.insetBy(dx: -4, dy: -4).contains(CGPoint(x: place.midX, y: place.midY)) || place.contains(CGPoint(x: frame.midX, y: frame.midY)) }
        // A button can have a name and show only a picture, so plain texts are what has to be there.
        let plain = named.filter { e in e.type == 48 && !e.key && e.frame!.width >= 8 && e.frame!.height >= 8 && whole.insetBy(dx: 0, dy: 60).contains(e.frame!) }
        let found = plain.filter { e in text.places.contains { holds(e.frame!, $0.frame) } }.count
        // Many apps name whole rows and have few plain texts. Then the place itself has to show what iOS names there.
        let sparse = plain.count < few
        if !sparse, Double(found) < Double(plain.count) * share { return .other }
        for p in touch {
            let at = text.places.first { $0.frame.insetBy(dx: -4, dy: -4).contains(p) }
            if drag {
                if let words = at?.words, ButtonWords.slides(words) { return .unknown("this slide is the user's") }
                continue
            }
            // What Apple reads there says the most, whatever iOS names.
            if let words = at?.words, ButtonWords.of(words) || ButtonWords.grants(words) {
                let read = ButtonWords.words(words)
                guard named.contains(where: { e in
                    e.frame!.insetBy(dx: -4, dy: -4).contains(p) && (ButtonWords.words(e.label) == read || e.cell && TapGuard.pieces(e.label).contains { ButtonWords.words($0) == read })
                }) else { return .unknown("iOS names something else there") }
            }
            guard sparse else {
                // A card with one name for all of it doesn't say what each text on it does. A row of a list does.
                if let at, !named.contains(where: { e in holds(e.frame!, at.frame) && (e.type == 48 || e.frame!.height <= max(at.frame.height * 4, e.cell ? 160 : 70)) }) { return .unknown("iOS doesn't name what is written there") }
                continue
            }
            let targets = named.filter { ($0.pressable || $0.field) && !$0.key && $0.frame!.contains(p) }
            guard let target = targets.min(by: { $0.frame!.width * $0.frame!.height < $1.frame!.width * $1.frame!.height }) else {
                // Nothing is named there. Ordinary words are enough, as in a game.
                if at?.words == nil { return .unknown("nothing on this screen confirms what iOS names") }
                continue
            }
            let inside = text.places.filter { target.frame!.contains(CGPoint(x: $0.frame.midX, y: $0.frame.midY)) }
            // ponytail: a button that shows only a picture, as in a camera, is the user's here. T1a counts what that costs.
            guard !inside.isEmpty else { return .unknown("nothing on this screen confirms what iOS names") }
            let name = target.label + " " + (target.value ?? ""), wanted = ButtonWords.words(name)
            let read = inside.compactMap(\.words).flatMap(ButtonWords.words).filter { $0.contains(where: \.isLetter) }
            if !read.isEmpty {
                guard read.contains(where: { word in wanted.contains { $0 == word || word.count > 3 && ($0.hasPrefix(word) || word.hasPrefix($0) && $0.count > 3) } }) else { return .unknown("iOS names something else there") }
            } else if latin(name) {
                // Apple can read this script, and did not find it.
                return .unknown("nothing on this screen confirms what iOS names")
            } else {
                // ponytail: nobody can read Hebrew here, so only the places count. Another Hebrew list behind a stale name looks the same.
                // To be settled in T4 with what T1a measures.
                let things = named.filter { ($0.pressable || $0.type == 48) && !$0.key && whole.contains($0.frame!) }
                let backed = things.filter { e in text.places.contains { holds(e.frame!, $0.frame) } }.count
                guard backed >= few, Double(backed) >= Double(things.count) * share else { return .unknown("nothing on this screen confirms what iOS names") }
            }
        }
        return .fits
    }
}

/// Whether the screen is still the one in the model's picture. Needs nothing from iOS, so it also notices another app behind a stale name.
/// Port of `ServerModel.same` on Android.
enum ScreenSame {
    /// A small gray copy of a picture
    struct Gray: Sendable { let width: Int, height: Int; let pixels: [UInt8] }
    static func changed(_ a: Gray, _ b: Gray, _ box: CGRect, over limit: Int = 24) -> Double {
        guard a.width == b.width, a.height == b.height else { return 1 }
        let xs = max(0, Int(box.minX))..<max(1, min(a.width, Int(box.maxX.rounded(.up)))), ys = max(0, Int(box.minY))..<max(1, min(a.height, Int(box.maxY.rounded(.up))))
        guard !xs.isEmpty, !ys.isEmpty else { return 0 }
        var n = 0
        for y in ys { for x in xs where abs(Int(a.pixels[y * a.width + x]) - Int(b.pixels[y * a.width + x])) > limit { n += 1 } }
        return Double(n) / Double(xs.count * ys.count)
    }
    /// `touch` in fractions of the screen. `retry` is the place of the last try that failed here, and only counts for an ordinary button.
    static func check(_ seen: Gray, _ now: Gray, touch: [CGPoint], retry: CGPoint? = nil) -> Bool {
        // The status bar changes by itself.
        let top = Double(now.height) * 0.07, w = Double(now.width), h = Double(now.height)
        guard changed(seen, now, CGRect(x: 0, y: top, width: w, height: h - top)) <= 0.15 else { return false }
        return touch.allSatisfy { p in
            if let retry, hypot(retry.x - p.x, retry.y - p.y) < 0.03 { return true }
            return changed(seen, now, CGRect(x: (p.x - 0.07) * w, y: (p.y - 0.03) * h, width: w * 0.14, height: h * 0.06)) <= 0.2
        }
    }
}
