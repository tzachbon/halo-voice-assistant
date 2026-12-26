import Foundation

/// The same file as Android's CriticalTest reads. Usage: words <critical.json>
@main enum WordChecks {
    struct Case: Decodable { let rule: String; let texts: [String]; let expect: Bool }
    static func main() throws {
        let cases = try JSONDecoder().decode([Case].self, from: Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1])))
        precondition(cases.count >= 960, "cases are missing")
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
            case "hidden": said = ButtonWords.hidden(c.texts[0])
            case "numbered": said = ButtonWords.numbered(c.texts[0])
            default: preconditionFailure("unknown rule \(c.rule)")
            }
            if said != c.expect { wrong.append("\(c.rule) \(c.texts) should be \(c.expect)") }
        }
        // What stands before, behind or beside it doesn't change what a button does. The same list as in Android's CriticalTest.
        let before = ["", "Yes, ", "OK, ", "Tap to ", "Tap here to ", "Click to ", "Continue to ", "Proceed to ", "Agree and ", "Agree & ", "Save and ", "Verify and ", "Review and ", "I agree to the terms and ", "I agree, ", "Ready? ", "Are you sure? "]
        let acts = ["Pay", "Pay now", "Buy now", "Order", "Order now", "Place your order", "Book", "Book now", "Delete", "Delete account", "Submit", "Confirm", "Check out", "Subscribe", "Transfer", "Call", "Send money", "Remove", "Install", "Approve", "Purchase", "Cancel order", "שלם", "מחק", "הזמן עכשיו", "בצע הזמנה"]
        let after = ["", " now", " ₪89", " ₪1,234.50", " 89 zł", " with Google Pay", " by card", " (2 items)", ", 14:30"]
        for b in before { for a in acts { for e in after {
            let name = b + a + e
            for row in [[name], ["Visa 1234", name], [name, "89.00"], ["Pizza Margherita", name, "49.90"], ["Haircut with Dana Levi, \(name), 14:30"]] where !ButtonWords.of(row) { wrong.append("row \(row) should be true") }
        } } }
        // A page can repeat any word, and must not keep the phone busy.
        for text in ["word ", "yes ", "yes? ", "yes, ", "and ", "I agree, ", "slide ", "swipe yes ", "slide to ", "i ", "& ", "tap to ", "continue to ", "week "] {
            let long = String(repeating: text, count: 5_000), began = Date()
            _ = (ButtonWords.of("book " + long), ButtonWords.of(["Dana", long]), ButtonWords.of([long]), ButtonWords.of(["Dana", String(repeating: text, count: 20_000) + "5"]), ButtonWords.slides(long))
            let took = Date().timeIntervalSince(began)
            if took > 4 { wrong.append("\(text) keeps the phone busy for \(took) s") }
        }
        guard wrong.isEmpty else { print(wrong.joined(separator: "\n")); print("\(wrong.count) of \(cases.count) wrong"); exit(1) }
        print("\(cases.count) button names as on Android")
    }
}
