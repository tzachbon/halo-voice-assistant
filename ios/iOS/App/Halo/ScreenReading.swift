import Foundation

/// One thing on the screen, as iOS describes it. Never log it.
struct ScreenElement: Decodable, Equatable, Sendable {
    var label = "", id = ""
    /// Apple's XCUIElementType
    var type = 0
    var traits: UInt64 = 0
    /// In points of the upright screen. Nil when nobody knows where it is.
    var frame: CGRect?
    var parent: Int?
    /// What is in a text field. Nil for everything else, and always for a password.
    var value: String?
    var focused = false, secure = false
    /// Drawn by the system over the app, such as an alert.
    var over = false

    private enum Key: String, CodingKey { case label, id, type, traits, frame, parent, value, focused, secure, over }
    init(_ label: String = "", type: Int = 48, frame: CGRect? = nil, parent: Int? = nil) {
        self.label = label; self.type = type; self.frame = frame; self.parent = parent
    }
    init(from decoder: Decoder) throws {
        let box = try decoder.container(keyedBy: Key.self)
        label = try box.decodeIfPresent(String.self, forKey: .label) ?? ""
        id = try box.decodeIfPresent(String.self, forKey: .id) ?? ""
        type = try box.decode(Int.self, forKey: .type)
        traits = try box.decodeIfPresent(UInt64.self, forKey: .traits) ?? 0
        if let f = try box.decodeIfPresent([Double].self, forKey: .frame), f.count == 4 { frame = CGRect(x: f[0], y: f[1], width: f[2], height: f[3]) }
        parent = try box.decodeIfPresent(Int.self, forKey: .parent)
        value = try box.decodeIfPresent(String.self, forKey: .value)
        focused = try box.decodeIfPresent(Bool.self, forKey: .focused) ?? false
        secure = try box.decodeIfPresent(Bool.self, forKey: .secure) ?? false
        over = try box.decodeIfPresent(Bool.self, forKey: .over) ?? false
    }

    // The same numbers as `PRESSED` in Vendor/Context/src/guard.rs
    private static let pressed: Set<Int> = [9, 10, 12, 14, 15, 16, 17, 20, 33, 37, 40, 41, 42, 44, 54, 75, 79, 80]
    /// Button, link or key
    var pressable: Bool { Self.pressed.contains(type) || traits & 0b100011 != 0 }
    var key: Bool { type == 20 || traits & 0b100000 != 0 }
    var cell: Bool { type == 75 }
    var alert: Bool { type == 7 }
    var field: Bool { [45, 49, 50, 52].contains(type) || traits & (1 << 10 | 1 << 18) != 0 }
    var search: Bool { type == 45 || traits & 1 << 10 != 0 }
    var named: Bool { label.contains { !$0.isWhitespace } }
    /// Nobody can press what has no size, so its place is as good as unknown.
    var placed: Bool { frame.map { $0.width >= 1 && $0.height >= 1 } ?? false }
}

/// The screen at one moment.
struct ScreenReading: Decodable, Sendable {
    let pid: Int32
    /// The Home Screen is in front.
    var home = false
    /// False when something was cut off or could not be placed. Then Halo presses nothing.
    let complete: Bool
    /// Why not. Fixed words only.
    var gaps = [String]()
    var ms = 0
    let elements: [ScreenElement]

    /// False when iOS gave no answer. Then `gaps` holds the reason.
    var answered: Bool { pid > 0 }
    static func failed(_ why: String) -> ScreenReading {
        ScreenReading(pid: 0, complete: false, gaps: [why.count < 25 && why.allSatisfy { $0 == "-" || ("a"..."z").contains($0) } ? why : "other"], elements: [])
    }
    static func decode(_ json: Data) -> ScreenReading {
        struct Refusal: Decodable { let reason: String }
        if let reading = try? JSONDecoder().decode(Self.self, from: json) { return reading }
        return failed((try? JSONDecoder().decode(Refusal.self, from: json))?.reason ?? "not-json")
    }

    /// What a touch at this point can reach. An alert takes every touch, and a banner only the ones on it.
    func reachable(at p: CGPoint, screen: CGSize) -> [Int] {
        let over = elements.indices.filter { elements[$0].over }
        func full(_ i: Int) -> Bool { elements[i].frame.map { $0.width * $0.height > screen.width * screen.height * 0.9 } ?? false }
        // A window without a name that fills the screen is only what a banner stands in. With a button further down it is a panel.
        let panel = over.contains { i in elements[i].pressable && (elements[i].frame.map { $0.maxY > screen.height * 0.3 } ?? false) }
        let real = panel ? over : over.filter { elements[$0].named || elements[$0].pressable || !full($0) }
        if real.contains(where: { elements[$0].alert || full($0) || elements[$0].frame?.contains(p) ?? false }) { return over }
        return elements.indices.filter { !elements[$0].over }
    }
    func parents(of i: Int) -> Set<Int> {
        var all = Set<Int>(), next = elements[i].parent
        while let p = next, elements.indices.contains(p), all.insert(p).inserted { next = elements[p].parent }
        return all
    }
    /// The names inside an element, without those of buttons in it.
    func texts(in i: Int) -> [String] {
        elements.indices.filter { j in
            j != i && elements[j].named && !elements[j].pressable && parents(of: j).contains(i)
                && !parents(of: j).contains { $0 != i && elements[$0].pressable && parents(of: $0).contains(i) }
        }.map { elements[$0].label }
    }
    /// All names at the height of a point, such as the thing that a Delete button is about.
    func row(at p: CGPoint, screen: CGSize) -> [String] {
        reachable(at: p, screen: screen).filter { i in
            let e = elements[i]
            guard let f = e.frame, e.named, !e.key else { return false }
            return f.minY <= p.y && p.y < f.maxY && f.height < screen.height * 0.5
        }.map { elements[$0].label }
    }
}
