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

    /// What picture and reading have in common, as counts. T1a writes them down, because `few` and `share` depend on them.
    struct Evidence: Equatable, Sendable {
        /// Texts in the picture, those that were read, those that iOS says something about, and those that agree with it
        var texts = 0, read = 0, compared = 0, agreed = 0
        /// Read where iOS names nothing, and read where iOS has only names that Apple can't read
        var unnamed = 0, odd = 0
        /// Things with a name that Apple can't read, and those with some text at their place
        var foreign = 0, backed = 0
        var other: Bool { compared >= few && Double(agreed) < Double(compared) * share }
        /// ponytail: Apple reads no Hebrew, so there only the places count. Another Hebrew list behind a stale name looks the same.
        /// To be settled in T4 with what T1a measures.
        var sure: Bool { !other && (agreed >= few || backed >= few && Double(backed) >= Double(foreign) * share && agreed * 2 >= compared) }
    }
    private static func name(_ e: ScreenElement) -> String { e.label + " " + (e.value ?? "") }
    /// Whether the thing shows what it is called. A word from the middle, such as "Yesterday", can be in any list.
    private static func shows(_ e: ScreenElement, _ words: String) -> Bool { agrees(words, TapGuard.pieces(e.label).first ?? "") }
    private static func holds(_ frame: CGRect, _ place: CGRect) -> Bool {
        frame.insetBy(dx: -4, dy: -4).contains(CGPoint(x: place.midX, y: place.midY)) || place.contains(CGPoint(x: frame.midX, y: frame.midY))
    }
    private static func named(_ reading: ScreenReading, _ screen: CGSize) -> [ScreenElement] {
        let whole = CGRect(origin: .zero, size: screen), room = screen.width * screen.height
        return reading.elements.filter { e in e.placed && !e.key && (e.named || e.field) && e.frame!.width * e.frame!.height < room * 0.6 && whole.intersects(e.frame!) }
    }
    static func evidence(_ text: ScreenText, _ reading: ScreenReading, screen: CGSize) -> Evidence {
        let named = named(reading, screen), keys = TapGuard.keyboard(reading)
        var out = Evidence()
        out.texts = text.places.count
        for (i, place) in text.places.enumerated() {
            // The keys say nothing about the app, and single letters such as the weekdays are in every calendar.
            guard let words = place.words, letters(ButtonWords.words(words)).contains(where: { $0.count > 1 }), !(keys?.contains(CGPoint(x: place.frame.midX, y: place.frame.midY)) ?? false) else { continue }
            out.read += 1
            // An empty field shows a hint that has no name.
            let there = named.filter { holds($0.frame!, place.frame) && ($0.named || !($0.value ?? "").isEmpty) }
            if there.isEmpty { out.unnamed += 1; continue }
            let same = there.contains { agrees(words, name($0)) }
            // Apple makes up Latin words from Hebrew ones, so there a difference says nothing.
            if !same, there.contains(where: { !latin(name($0)) }) { out.odd += 1; continue }
            // The value beside a label, or words in the picture on a card. The rest of the thing says what it is called.
            if !same, there.contains(where: { e in text.places.enumerated().contains { j, t in
                j != i && e.frame!.contains(CGPoint(x: t.frame.midX, y: t.frame.midY)) && e.frame!.contains(CGPoint(x: place.frame.midX, y: place.frame.midY)) && t.words.map { shows(e, $0) } ?? false
            } }) { continue }
            out.compared += 1
            if same { out.agreed += 1 }
        }
        let foreign = named.filter { $0.named && !latin($0.label) && ($0.pressable || $0.type == 48) }
        out.foreign = foreign.count
        out.backed = foreign.filter { e in text.places.contains { holds(e.frame!, $0.frame) } }.count
        return out
    }

    /// `touch` is empty for a picture that only goes to the model. For typing it is the middle of the field. `drag`: the points are where a finger moves, and presses nothing.
    /// `overall`: another look at the same picture, for the question whether this is the right screen at all.
    static func check(_ text: ScreenText, _ reading: ScreenReading, touch: [CGPoint], drag: Bool = false, overall: ScreenText? = nil, screen: CGSize) -> Result {
        // 1. Is this the screen that iOS names? The words all over it say so.
        let evidence = evidence(overall ?? text, reading, screen: screen), sure = evidence.sure
        if evidence.other { return .other }
        if touch.isEmpty { return sure ? .fits : .unknown(unconfirmed) }

        // 2. Is the thing at the point the one that iOS names?
        let named = named(reading, screen), keys = reading.elements.filter { $0.key && $0.placed }
        if drag {
            for p in touch where text.places.contains(where: { $0.frame.minY - 4 <= p.y && p.y <= $0.frame.maxY + 4 && $0.words.map(ButtonWords.slides) ?? false }) { return .unknown("this slide is the user's") }
            // Across a row it can delete something, so there it has to be the right screen.
            let sideways = touch.count == 2 && abs(touch[0].x - touch[1].x) > abs(touch[0].y - touch[1].y)
            return sideways && !sure ? .unknown(unconfirmed) : .fits
        }
        for p in touch {
            let here = text.places.filter { $0.frame.insetBy(dx: -4, dy: -4).contains(p) }
            if let at = here.first(where: { $0.words != nil }) ?? here.first {
                let there = (named + keys).filter { holds($0.frame!, at.frame) }
                if there.isEmpty { return .unknown("iOS doesn't name what is written there") }
                if let words = at.words {
                    if ButtonWords.of(words) || ButtonWords.grants(words) {
                        let read = ButtonWords.words(words)
                        guard there.contains(where: { e in ButtonWords.words(e.label) == read || e.cell && TapGuard.pieces(e.label).contains { ButtonWords.words($0) == read }
                            // What Halo typed, such as "book a hotel"
                            || e.field && e.frame!.contains(p) && agrees(words, e.value ?? "") }) else { return .unknown("iOS names something else there") }
                    } else if !letters(ButtonWords.words(words)).isEmpty {
                        let hint = sure && there.contains { $0.field && $0.frame!.contains(p) }
                        // The value beside a label belongs to the row, when the row shows its own name.
                        let beside = sure && there.contains { e in e.pressable && e.frame!.contains(p) && text.places.contains { t in e.frame!.contains(CGPoint(x: t.frame.midX, y: t.frame.midY)) && t.words.map { shows(e, $0) } ?? false } }
                        guard hint || beside || there.contains(where: { agrees(words, name($0)) }) else { return .unknown("iOS names something else there") }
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
    static let unconfirmed = "nothing on this screen confirms what iOS names"
}
extension ScreenMatch.Result {
    /// Why not, in fixed words. Nil when it fits.
    var why: String? {
        switch self { case .fits: return nil; case .other: return "picture and reading differ"; case .unknown(let why): return why }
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
