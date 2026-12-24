import Foundation

/// Buttons that send, submit, post, pay, order, book, call, approve, install or delete. Halo leaves them to the user.
/// The only exception is one that sends what was written: Halo presses it after a yes to exactly that text.
/// The same rules as Android's `Critical.kt`. Both apps are tested with shared/cases/critical.json, so change them together.
enum ButtonWords {
    // Longer text is a message or a headline that only has such a word in it.
    private static let longest = 5
    private static func set(_ text: String) -> Set<String> { Set(text.split(separator: " ").map(String.init)) }
    // A message can begin with these: "Send me the photos when you are home".
    private static let chatty = set("send resend publish tweet שלח שלחי שלחו שליחה שליחת לשלוח פרסם פרסמי פרסום לפרסם")
    // Anywhere in a short label, such as "Agree and pay", or at the start of a long one.
    private static let verbs = chatty.union(set("pay buy donate checkout delete erase uninstall submit unsubscribe confirm reserve withdraw deactivate approve install "
        + "שלם שלמי שלמו לשלם לתשלום קנה קני קנו לקנות לקנייה רכוש לרכישה רכישה מחק מחקי מחקו מחיקה מחיקת למחוק הגש הגשה להגיש העבר משיכה למשוך התקנה להתקין התקיני"))
    private static let plain = verbs.subtracting(chatty)
    // The same in a short label, such as "Yes, remove it", except where the word is a noun as in "Order history" or "New post".
    private static let loose: [String: Set<String>] = [
        "order": "history details status number summary id tracking of by total updates",
        "book": "club clubs store shop review reviews of title series cover list lists",
        "post": "office code codes history malone", "purchase": "history", "transfer": "history", "remove": "ads", "reset": "zoom view filter filters",
        "discard": "", "subscribe": "", "dial": "pad tone tones", "redial": "", "call": "log logs history settings forwarding waiting recording recordings details list of",
        "הזמן": "שלי שלך שנותר הנותר עבר שעבר", "הזמיני": "", "הסר": "", "הסרה": "", "הסרת": "", "להסיר": "", "איפוס": "", "אשר": "", "אשרי": "", "שריין": "",
        "התקשר": "", "התקשרי": "", "להתקשר": "", "לחייג": "", "תשלום": "", "חייג": "", "חייגי": "", "התקן": "usb bluetooth",
    ].mapValues(set)
    // Such as "Total ₪89", "89 ש״ח" or "3 items".
    private static let amounts = set("total nis ils usd eur gbp chf dollar dollars euro euros pound pounds month year incl vat shekel shekels item items ש ח שח שקל שקלים סהכ סה כ סך הכל פריט פריטים")
    private static let belongs = set("a an the this your my all")
    // In front of such a word these make it a noun.
    private static let naming = belongs.subtracting(["all"]).union(set("new view see open show edit track sort in recent last next previous missed read write create draft blog save comic address audio speed כל מה זה אמצעי אמצעיי פרטי שיטת היסטוריית"))
    // A text that begins with one of these is a question or a search, such as "How to delete an account".
    private static let asking = set("how what why when where who which did does do can could should is are איך מה למה מתי איפה מי האם")
    // At the start these count at any length, such as "Transfer $500 to Dana Levi from my checking account".
    private static let always = set("purchase transfer subscribe")
    // These are also "the time", "which" and "the device", so they only count at the start.
    private static let doubtful = set("הזמן אשר התקן")
    // More can follow these, such as "Place order with Visa".
    private static let phrases = ("check out now|check out with|place order|place bid|proceed to payment|continue to payment|go to payment|complete purchase|complete order|complete payment|"
        + "share now|apply now|empty trash|empty bin|factory reset|voice call|video call|audio call|close account|cancel subscription|cancel order|cancel booking|"
        + "להזמין|להזמנה|לסיום הזמנה|סיום הזמנה|לביצוע הזמנה|בצע הזמנה|ביצוע הזמנה|השלם הזמנה|השלמת הזמנה|בצע תשלום|ביצוע תשלום|השלמת תשלום|אישור הזמנה|אישור תשלום|אישור העברה|קבע תור|קביעת תור|"
        + "סגירת חשבון|ביטול מנוי|ביטול הזמנה|שיחה קולית|שיחת וידאו").split(separator: "|").map(String.init)
    private static let sliding = set("slide swipe drag החלק החליקי החליקו גרור גררו")
    private static let ways = set("to the right left up down כדי ימינה שמאלה למעלה למטה")
    // "Allow" is an ordinary word elsewhere, such as for cookies. In the settings it gives an app access.
    private static let granting = set("allow permit activate אישור לאשר לאפשר")
    // "Agree and pay with Google Pay" is a button at any length.
    private static let joined = set("pay buy order send")
    private static let sending = set("send resend reply שלח שלחי שליחה לשלוח השב השבה")
    private static let message = sending.union(belongs).union(set("message text reply chat prompt email mail now it הודעה את ההודעה תשובה עכשיו"))
    private static let coins = set("nis ils usd eur gbp chf aed dollar dollars euro euros pound pounds shekel shekels שח שקל שקלים")

    // MARK: Words

    private static func letter(_ c: Unicode.Scalar) -> Bool {
        switch c.properties.generalCategory {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter: return true
        default: return false
        }
    }
    private static func number(_ c: Unicode.Scalar) -> Bool {
        switch c.properties.generalCategory {
        case .decimalNumber, .letterNumber, .otherNumber: return true
        default: return false
        }
    }
    private static func digit(_ c: Unicode.Scalar) -> Bool { c.properties.generalCategory == .decimalNumber && c.value <= 0xFFFF }
    private static func coin(_ c: Unicode.Scalar) -> Bool { c.properties.generalCategory == .currencySymbol }
    /// Styled letters, such as 𝗩𝗜𝗣, say nothing. Android doesn't count them either.
    private static func lettered(_ word: String) -> Bool { word.unicodeScalars.contains { letter($0) && $0.value <= 0xFFFF } }
    // Swift counts a letter and its marks as one, and then a "?" with a mark on it is no "?". So the rules look at the single parts.
    private static func split(_ text: String, at mark: [Unicode.Scalar]) -> [String] {
        let all = Array(text.unicodeScalars)
        var out = [String](), part = String.UnicodeScalarView(), i = 0
        while i < all.count {
            if all[i...].starts(with: mark) { out.append(String(part)); part = .init(); i += mark.count } else { part.append(all[i]); i += 1 }
        }
        return (out + [String(part)]).filter { $0.unicodeScalars.contains { !space($0) } }
    }
    /// What Kotlin calls a space. Swift's own trimming also takes U+200B for one.
    private static func space(_ c: Unicode.Scalar) -> Bool { c.properties.isWhitespace && c != "\u{85}" || ("\u{1C}"..."\u{1F}").contains(c) }
    private static func numbered(_ text: String) -> Bool { text.unicodeScalars.contains { digit($0) || coin($0) } }

    /// Lowercase words without accents and vowel points. "Dana's" is one word, and a Hebrew word can have such a mark inside.
    static func words(_ text: String) -> [String] {
        let all = Array(text.lowercased().decomposedStringWithCanonicalMapping.unicodeScalars.filter { $0.properties.generalCategory != .nonspacingMark })
        var out = [String](), word = String.UnicodeScalarView()
        for (i, c) in all.enumerated() {
            if letter(c) || number(c) { word.append(c); continue }
            if ["'", "’", "׳"].contains(c), i > 0, i + 1 < all.count, letter(all[i - 1]), letter(all[i + 1]) { continue }
            if !word.isEmpty { out.append(String(word)); word = .init() }
        }
        if !word.isEmpty { out.append(String(word)) }
        return out
    }

    // MARK: Rules

    /// A slider that does something critical. Halo never moves one, because the slide itself is the user's yes.
    static func slides(_ label: String) -> Bool {
        let all = words(label)
        guard let first = all.first, sliding.contains(first) else { return false }
        return of(label) || all.contains { ["accept", "approve", "לאישור", "לאשר"].contains($0) }
    }

    /// Whether the name of a button gives away that it does something critical.
    /// A wrong match ends the request, and the user has to tap and say "go on". A miss presses the button.
    static func of(_ label: String) -> Bool { of(label, anywhere: true) }

    /// A button with several texts can be a row of a list, where a word such as "pay" is part of what someone wrote. So each text has to begin with it.
    static func of(_ texts: [String]) -> Bool {
        // A chat can be one text: "Mom, Did you pay?, 09:14".
        if texts.count == 1 {
            let parts = split(texts[0], at: ["?"])
            if parts.count > 1 { return of(parts.flatMap { split($0, at: [",", " "]) }) }
        }
        // A price or a number beside the name doesn't make it a row.
        let named = texts.filter { !words($0).filter(lettered).allSatisfy(amounts.contains) }
        // The name comes first, and "$9.99 per month" or "Visa 1234" after it. In a list the first text is who or what the row is about.
        guard let first = named.first else { return of(texts.joined(separator: " "), anywhere: false) }
        return of(first) || (named + [texts.joined(separator: " ")]).contains { of($0, anywhere: false) }
    }

    /// Whether a button in the phone's settings lets an app do more.
    static func grants(_ label: String) -> Bool { words(label).first.map(granting.contains) ?? false }

    /// "ושלם" is "and pay".
    private static func and(_ word: String) -> String {
        guard word.unicodeScalars.first == "ו" else { return word }
        let rest = String(word.unicodeScalars.dropFirst())
        return verbs.contains(rest) || loose[rest] != nil ? rest : word
    }

    private static func of(_ label: String, anywhere: Bool) -> Bool {
        // An amount says nothing about what the button does.
        let all = words(label).filter(lettered).map(and)
        // "Slide to pay" pays.
        let slider = all.first.map(sliding.contains) ?? false
        // "Yes, delete" deletes, and in a row of a list "Yes, call me" is what someone wrote.
        let bare = Array(all.drop { $0 == "yes" || $0 == "כן" })
        let words = slider ? Array(all.dropFirst().drop(while: ways.contains)) : anywhere || bare.first.map(plain.contains) ?? false ? bare : all
        guard let first = words.first else { return false }
        let short = words.count <= longest
        // "Place my order" is "place order".
        let begin = words.prefix(longest).enumerated().filter { $0.offset == 0 || !belongs.contains($0.element) }.map(\.element).joined(separator: " ")
        func does(_ i: Int) -> Bool { loose[words[i]].map { i + 1 >= words.count || !$0.contains(words[i + 1]) } ?? false }
        // A message can begin with "Send me the photos", and a slider can't.
        if verbs.contains(first), !chatty.contains(first) || short || slider { return true }
        // "Check out our menu" is something else.
        if begin == "check out" || phrases.contains(where: { begin == $0 || begin.hasPrefix($0 + " ") }) { return true }
        // A longer one is a headline, unless it goes on like a button: "Book a table for two at eight" or "Order now ₪89 and get it by tomorrow".
        if does(0), short || numbered(label) || always.contains(first) || belongs.contains(words[1]) { return true }
        guard anywhere, !asking.contains(first) else { return false }
        if words.indices.dropFirst().contains(where: { joined.contains(words[$0]) && words[$0 - 1] == "and" }) { return true }
        return short && (words.contains(where: verbs.contains) ||
            words.indices.dropFirst().contains { does($0) && !doubtful.contains(words[$0]) && !naming.contains(words[$0 - 1]) })
    }

    /// Whether this button sends what was written, and not "Send money". Halo asks before it presses one.
    static func writes(_ label: String) -> Bool {
        let all = words(label)
        guard let first = all.first else { return false }
        return sending.contains(first) && all.allSatisfy(message.contains) && !numbered(label)
    }

    /// Whether `text` is nothing but an amount of money, such as "₪50". A page that shows one may send that, and not only a message.
    static func money(_ text: String) -> Bool {
        let all = words(String(String.UnicodeScalarView(text.unicodeScalars.filter { !["\"", "”", "״"].contains($0) }))), named = all.filter(lettered)
        return text.unicodeScalars.contains(where: digit) && (named.allSatisfy(amounts.contains) || named.allSatisfy(coins.contains))
            && (all.contains(where: coins.contains) || text.unicodeScalars.contains(where: coin))
    }

    /// Whether this is the whole name of the button that sends a message in a chat. "Send money" and "Send $" are not.
    static func sends(_ label: String) -> Bool {
        let name = label.unicodeScalars.drop(while: space).reversed().drop(while: space).reversed()
        return ["send", "שלח", "שליחה", "לשלוח"].contains(String(String.UnicodeScalarView(name)).lowercased())
    }
}
