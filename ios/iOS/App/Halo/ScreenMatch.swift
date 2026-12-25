import Foundation

/// Where text is in a picture. `words` is nil unless Apple can read the script and is sure of it.
struct ScreenText: Sendable { let places: [(frame: CGRect, words: String?)] }

/// Whether a picture and a reading show the same screen. iOS sometimes keeps naming the app that was there before, and then only the picture knows.
enum ScreenMatch {
    enum Result: Equatable { case fits, other, unknown(String) }
    /// How many texts have to say what iOS names there, and which part of all that can be compared. T1a checks these on the phone.
    static let few = 4, share = 0.6
    private static func letters(_ words: [String]) -> [String] { words.filter { $0.contains(where: \.isLetter) } }
    /// Whether Apple can read all of it
    private static func latin(_ text: String) -> Bool { text.unicodeScalars.allSatisfy { !$0.properties.isAlphabetic || $0.value < 0x250 } }
    /// Whether what was read is part of a name. Short words such as "you" are in every app, so they only count when there is nothing else.
    static func agrees(_ read: String, _ name: String) -> Bool {
        let all = letters(ButtonWords.words(read)), long = all.filter { $0.count > 3 }, words = long.isEmpty ? all : long, names = ButtonWords.words(name)
        let same = words.filter { w in names.contains { $0 == w || min($0.count, w.count) > 3 && ($0.hasPrefix(w) || w.hasPrefix($0)) } }
        return !same.isEmpty && same.count * 2 >= words.count
    }

    /// `touch` is empty for a picture that only goes to the model. For typing it is the middle of the field. `drag`: the points are where a finger moves, and presses nothing.
    static func check(_ text: ScreenText, _ reading: ScreenReading, touch: [CGPoint], drag: Bool = false, screen: CGSize) -> Result {
        let room = screen.width * screen.height, whole = CGRect(origin: .zero, size: screen)
        let named = reading.elements.filter { e in e.placed && !e.key && (e.named || e.field) && e.frame!.width * e.frame!.height < room * 0.6 && whole.intersects(e.frame!) }
        func name(_ e: ScreenElement) -> String { e.label + " " + (e.value ?? "") }
        func holds(_ frame: CGRect, _ place: CGRect) -> Bool { frame.insetBy(dx: -4, dy: -4).contains(CGPoint(x: place.midX, y: place.midY)) || place.contains(CGPoint(x: frame.midX, y: frame.midY)) }
        func around(_ place: CGRect) -> [ScreenElement] { named.filter { holds($0.frame!, place) } }

        // 1. Is this the screen that iOS names? The words all over it say so.
        var compared = 0, agreed = 0
        for place in text.places {
            guard let words = place.words, !letters(ButtonWords.words(words)).isEmpty else { continue }
            // An empty field shows a hint that has no name.
            let there = around(place.frame).filter { $0.named || !($0.value ?? "").isEmpty }
            if there.isEmpty { continue }
            let same = there.contains { agrees(words, name($0)) }
            // Apple makes up Latin words from Hebrew ones, so there a difference says nothing.
            if !same, there.contains(where: { !latin(name($0)) }) { continue }
            compared += 1
            if same { agreed += 1 }
        }
        if compared >= few, Double(agreed) < Double(compared) * share { return .other }
        var sure = agreed >= few
        if !sure {
            // ponytail: Apple reads no Hebrew, so there only the places count. Another Hebrew list behind a stale name looks the same.
            // To be settled in T4 with what T1a measures.
            let foreign = named.filter { $0.named && !latin($0.label) && ($0.pressable || $0.type == 48) }
            let backed = foreign.filter { e in text.places.contains { holds(e.frame!, $0.frame) } }.count
            sure = backed >= few && Double(backed) >= Double(foreign.count) * share && agreed * 2 >= compared
        }
        if touch.isEmpty { return sure ? .fits : .unknown(unconfirmed) }

        // 2. Is the thing at the point the one that iOS names?
        for p in touch {
            let at = text.places.first { $0.frame.insetBy(dx: -4, dy: -4).contains(p) }
            if drag {
                if let words = at?.words, ButtonWords.slides(words) { return .unknown("this slide is the user's") }
                continue
            }
            if let at {
                let there = around(at.frame)
                if there.isEmpty { return .unknown("iOS doesn't name what is written there") }
                if let words = at.words {
                    if ButtonWords.of(words) || ButtonWords.grants(words) {
                        let read = ButtonWords.words(words)
                        guard there.contains(where: { e in ButtonWords.words(e.label) == read || e.cell && TapGuard.pieces(e.label).contains { ButtonWords.words($0) == read } }) else { return .unknown("iOS names something else there") }
                    } else if !letters(ButtonWords.words(words)).isEmpty {
                        let hint = sure && there.contains { $0.field && $0.frame!.contains(p) }
                        guard hint || there.contains(where: { agrees(words, name($0)) }) else { return .unknown("iOS names something else there") }
                        continue
                    }
                } else if !there.contains(where: { !latin(name($0)) || $0.field && sure }) {
                    // Apple can read what iOS names, and did not find it there.
                    return .unknown("iOS names something else there")
                }
            }
            if sure { continue }
            // Nothing else confirms the reading, as in a camera or a game. Then the button has to show its own name.
            // ponytail: one that shows only a picture is the user's here. T1a counts what that costs.
            let targets = named.filter { ($0.pressable || $0.field) && $0.frame!.contains(p) }
            guard let target = targets.min(by: { $0.frame!.width * $0.frame!.height < $1.frame!.width * $1.frame!.height }),
                  text.places.contains(where: { t in t.words.map { agrees($0, name(target)) } ?? false && target.frame!.contains(CGPoint(x: t.frame.midX, y: t.frame.midY)) }) else { return .unknown(unconfirmed) }
        }
        return .fits
    }
    private static let unconfirmed = "nothing on this screen confirms what iOS names"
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
