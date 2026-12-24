import Foundation

/// The same file as Android's CriticalTest reads. Usage: words <critical.json>
@main enum WordChecks {
    struct Case: Decodable { let rule: String; let texts: [String]; let expect: Bool }
    static func main() throws {
        let cases = try JSONDecoder().decode([Case].self, from: Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1])))
        precondition(cases.count >= 374, "cases are missing")
        var wrong = [String]()
        for c in cases {
            let said: Bool
            switch c.rule {
            case "of": said = ButtonWords.of(c.texts[0])
            case "row": said = ButtonWords.of(c.texts)
            case "grants": said = ButtonWords.grants(c.texts[0])
            case "slides": said = ButtonWords.slides(c.texts[0])
            case "sends": said = ButtonWords.sends(c.texts[0])
            case "writes": said = ButtonWords.writes(c.texts[0])
            case "money": said = ButtonWords.money(c.texts[0])
            default: preconditionFailure("unknown rule \(c.rule)")
            }
            if said != c.expect { wrong.append("\(c.rule) \(c.texts) should be \(c.expect)") }
        }
        let began = Date()
        _ = ButtonWords.of("book " + String(repeating: "word ", count: 20_000))
        precondition(Date().timeIntervalSince(began) < 1, "a very long text keeps the phone busy")
        guard wrong.isEmpty else { print(wrong.joined(separator: "\n")); print("\(wrong.count) of \(cases.count) wrong"); exit(1) }
        print("\(cases.count) button names as on Android")
    }
}
