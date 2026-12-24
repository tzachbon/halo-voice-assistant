import Foundation

/// Where text is in a picture. `words` is nil unless Apple can read the script and is sure of it.
struct ScreenText: Sendable { let places: [(frame: CGRect, words: String?)] }

/// Whether a picture and a reading show the same screen. iOS sometimes keeps naming the app that was there before, and then only the picture knows.
enum ScreenMatch {
    enum Result: Equatable { case fits, other, unknown(String) }
    /// How much of the text that iOS names has to be in the picture. T1a sets these on the phone.
    static let share = 0.6, few = 4
    /// How many texts outside all named things a nearly empty reading may have.
    static let stray = 3

    /// `touch` is empty for typing, and for a picture that only goes to the model.
    static func check(_ text: ScreenText, _ reading: ScreenReading, touch: [CGPoint], screen: CGSize) -> Result {
        let whole = CGRect(origin: .zero, size: screen), room = screen.width * screen.height
        let named = reading.elements.filter { e in
            guard let f = e.frame, e.named || !(e.value ?? "").isEmpty else { return false }
            return f.width * f.height < room * 0.6
        }
        // A button can have a name and show only a picture, so plain texts are what has to be there.
        let shown = named.filter { e in e.type == 48 && !e.key && e.frame!.width >= 8 && e.frame!.height >= 8 && whole.insetBy(dx: 0, dy: 60).contains(e.frame!) }
        func holds(_ frame: CGRect, _ place: CGRect) -> Bool { frame.insetBy(dx: -4, dy: -4).contains(CGPoint(x: place.midX, y: place.midY)) || place.contains(CGPoint(x: frame.midX, y: frame.midY)) }
        let sparse = shown.count < few
        let found = shown.filter { e in text.places.contains { holds(e.frame!, $0.frame) } }.count
        if !sparse, Double(found) < Double(shown.count) * share { return .other }
        let loose = text.places.filter { place in place.frame.midY > 60 && !named.contains { holds($0.frame!, place.frame) } }
        for p in touch {
            let at = text.places.first { $0.frame.insetBy(dx: -4, dy: -4).contains(p) }
            // What Apple reads there says the most, whatever iOS names.
            if let words = at?.words {
                if ButtonWords.of(words) || ButtonWords.grants(words) {
                    guard named.contains(where: { $0.frame!.insetBy(dx: -4, dy: -4).contains(p) && ButtonWords.words($0.label) == ButtonWords.words(words) }) else { return .unknown("iOS names something else there") }
                }
                if sparse { continue }
            }
            // ponytail: a camera, a game or a map has no text that could confirm the reading, so its buttons are the user's.
            // T1a counts what that costs on the phone.
            if sparse, found == 0 || loose.count > stray { return .unknown("nothing on this screen confirms what iOS names") }
            // A card with one name for all of it doesn't say what each text on it does.
            if let at, !named.contains(where: { e in holds(e.frame!, at.frame) && (e.type == 48 || e.frame!.height <= max(at.frame.height * 4, 70)) }) { return .unknown("iOS doesn't name what is written there") }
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
