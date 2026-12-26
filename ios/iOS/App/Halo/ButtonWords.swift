import Foundation

/// Buttons that send, submit, post, pay, order, book, call, approve, install or delete. Halo leaves them to the user.
/// The only exception is one that sends what was written: Halo presses it after a yes to exactly that text.
/// The same rules as Android's `Critical.kt`. Both apps are tested with shared/cases/critical.json, so change them together.
enum ButtonWords {
    // Longer text is a message or a headline that only has such a word in it.
    private static let longest = 5
    private static func set(_ text: String) -> Set<String> { Set(text.split(separator: " ").map(String.init)) }
    // A message can begin with these: "Send me the photos when you are home".
    private static let chatty = set("send resend publish tweet שלח שלחי שלחו שליחה שליחת לשלוח פרסם פרסמי פרסמו פרסום לפרסם")
    // Anywhere in a short label, such as "Agree and pay", or at the start of a long one.
    private static let verbs = chatty.union(set("repost retweet pay buy preorder donate checkout delete erase uninstall submit unsubscribe confirm reserve withdraw deactivate approve install הגישו העבירו התקינו רכשו שלם שלמי שלמו לשלם לתשלום קנה קני קנו לקנות לקנייה רכוש לרכוש "
        + "לרכישה רכישה מחק מחקי מחקו מחיקה מחיקת למחוק הגש הגשה להגיש העבר להעביר משיכה למשוך התקנה להתקין התקיני"))
    private static let plain = verbs.subtracting(chatty)
    // The same in a short label, such as "Yes, remove it", except where the word is a noun as in "Order history" or "New post".
    private static let loose: [String: Set<String>] = [
        "order": "history details status number summary id tracking of total updates", "book": "club clubs store shop review reviews of title series cover list lists",
        "post": "office code codes history malone", "purchase": "history", "transfer": "history", "remove": "ads", "reset": "zoom view filter filters", "discard": "", "subscribe": "",
        "dial": "pad tone tones", "redial": "", "call": "log logs history settings forwarding waiting recording recordings details list of", "הזמן": "שלי שלך שנותר הנותר עבר שעבר", "הזמיני": "",
        "הזמינו": "", "התקשרו": "", "חייגו": "", "הסירו": "", "אשרו": "", "שריינו": "", "לקופה": "", "הסר": "", "הסרה": "", "הסרת": "", "להסיר": "", "איפוס": "", "אשר": "", "אשרי": "", "שריין": "",
        "התקשר": "", "התקשרי": "", "להתקשר": "", "לחייג": "", "תשלום": "", "הרכישה": "שלי שלך", "קנייה": "שלי שלך", "הקנייה": "שלי שלך", "העברה": "שלי שלך", "ההעברה": "שלי שלך", "חייג": "",
        "חייגי": "", "התקן": "usb bluetooth",
    ].mapValues(set)
    // Such as "Total ₪89", "89 ש״ח" or "3 items".
    private static let amounts = set("total subtotal grand nis ils usd eur gbp chf dollar dollars euro euros pound pounds month year incl vat shekel shekels item items ש ח שח שקל שקלים סהכ סה כ סך הכל פריט פריטים")
    private static let belongs = set("a an the this your my all")
    // In front of such a word these make it a noun.
    private static let naming = belongs.subtracting(["all"]).union(set("new view see open show edit track sort in recent last next previous missed read write create draft blog save comic address audio speed כל מה זה אמצעי אמצעיי פרטי שיטת היסטוריית"))
    // A text that begins with one of these is a question or a search, such as "How to delete an account".
    private static let asking = set("how what why when where who which did does do can could should is are איך מה למה מתי איפה מי האם")
    // At the start these count at any length, such as "Transfer $500 to Dana Levi from my checking account".
    private static let always = set("purchase transfer subscribe")
    private static let looking = set("our what whats how these new more some")
    // "Start your 7-day free trial" and "Proceed to secure payment".
    private static let between = set("day days week month secure item items file files photo photos video videos message messages conversation conversations chat chats email emails selected את")
    // With "the": "אישור ההזמנה".
    private static let known = set("ההזמנה ההזמנות התשלום המנוי המינוי החשבון התור ההעברה הרכישה הקנייה הכרטיס הכרטיסים הנסיעה הטיסה העסקה התרומה")
    // "Clear chat" deletes it, and "Clear search" doesn't.
    private static let talks = set("chat chats conversation conversations message messages history")
    // "Leave chat" ends it for you, and "Leave a message" writes one.
    private static let rooms = talks.subtracting(["message", "messages", "history"])
    // These are also "the time", "which" and "the device", so they only count at the start.
    private static let doubtful = set("הזמן אשר התקן")
    // One of the first and then one of the second is a button, and so are the phrases. More can follow, such as "Place order with Visa".
    private static let acting = set("make complete finish finalize finalise place submit request cancel renew schedule start accept end authorize authorise לבצע לבטל לאשר לסיים להשלים לקבוע לסגור לחדש בצע בצעי בצעו ביצוע לביצוע השלם השלימי השלימו השלמת להשלמת סיים "
        + "סיימי סיימו סיום לסיום אשר אשרי אשרו אישור לאישור בטל בטלי בטלו ביטול לביטול קבע קבעי קבעו קביעת לקביעת זימון לזימון סגור סגרי סגרו סגירת לסגירת חידוש לחידוש")
    private static let things = set("transfer transfers donation donations purchase purchases payment payments order orders booking bookings reservation reservations appointment appointments ride trip trips ticket tickets flight flights subscription subscriptions "
        + "membership premium trial renewal deposit withdrawal refund bid הזמנה הזמנות תשלום תשלומים העברה העברות רכישה רכישות קנייה תור תורים מנוי מנויים מינוי מינויים חשבון כרטיס כרטיסים נסיעה טיסה עסקה תרומה")
    private static let repeated = set("automatic auto recurring")
    private static let repeats = set("payment payments renewal renewals billing donation donations transfer transfers top reload refill deposit deposits invest investment")
    private static let signing = set("sign חתום חתמי חתמו חתימה לחתימה לחתום")
    private static let alsoSigning = set("וחתום וחתמי וחתמו")
    private static func thing(_ word: String) -> Bool { things.contains(word) || known.contains(word) && things.contains(String(word.dropFirst())) }
    private static let phrases = ("check out now|check out with|proceed to payment|continue to payment|go to payment|make call|place call|continue with paypal|continue with google pay|continue with apple pay|bid now|start call|"
        + "share now|apply now|move to trash|move to bin|move to recycle bin|השב לכולם|השיבי לכולם|want to delete|want to cancel|start free trial|empty trash|empty bin|factory reset|voice call|video call|"
        + "audio call|close account|מעבר לקופה|להזמין|להזמנה|שיחה קולית|שיחת וידאו|top up|add funds|sell now|rent now|rent movie|request car|cancel plan|format sd card|cancel account|get for|add protection|"
        + "report and block|format card|format drive|format usb|wipe|clear storage|clear data|cancel anyway|place bet|sell|rent|block|cash out|accept ride|leave group|exit group|leave channel|leave server|"
        + "place trade|cancel card|authorize|authorise|set up autopay|turn on autopay|turn on auto renew|turn on auto renewal|enable autopay|activate autopay|enroll in autopay|set up direct debit|go live|"
        + "start broadcast|share live location|unfriend|unmatch|enable auto renew|enable auto renewal|e sign|sign document|sign contract|sign agreement|sign now|release funds|move money|add money|request money|"
        + "wire money|renew now|ban user|invest|העברת כסף|העברת כספים|הזמנת|יציאה מהקבוצה|יציאה מקבוצה|תרום|תרמי|תרמו|חסום|חסמי|רוקן אשפה|רוקני אשפה|השבה לכולם").split(separator: "|").map(String.init)
    // "Rent is due tomorrow" is what someone wrote, "Block Blast!" is a game, and "הזמנת חברים" invites friends.
    private static let titles = "rent is|rent was|rent prices|block blast|הזמנת חברים|הזמנת משתתפים".split(separator: "|").map(String.init)
    // With a price, a button that begins with one of these costs money: "Unlock for $4.99", "Upgrade" with "$4.99/month" below it, or "Tip $5".
    private static let offering = set("get unlock join continue upgrade start try go renew extend activate deposit tip charge request download switch remove boost agree accept bid claim resubscribe recharge reload register שדרג שדרגי שדרגו לשדרג שדרוג המשך המשיכי "
        + "המשיכו הצטרף הצטרפי הצטרפו להצטרף")
    // In a shop, "Get it Monday" and "Join to save 10%" stand beside the price of every row. "Get full access" and "Get it now" buy something.
    private static let casual: Set<String> = ["get it", "join to"]
    private static let cancelling = set("cancel בטל ביטול לבטל")
    private static let sliding = set("slide swipe drag החלק החליקי החליקו גרור גררו")
    private static let touching = set("tap click press הקש הקישי לחץ לחצי")
    // "Slide 1 of 5: Order now" is a banner that is swiped to the next one.
    private static let page = regex(#"^\W*\w+ \d+ ?(?:of|/|מתוך) ?\d"#)
    private static let fillers = set("here to כאן כדי")
    private static let ways = set("to the right left up down כדי ימינה שמאלה למעלה למטה")
    // What can stand in front of what a button does: "Continue to order", "Agree and subscribe" or "Tap here to pay".
    private static let opening = set("agree confirm accept continue review proceed finish save verify sign tap click press go request אישור אשר המשך סיים סיום שמור")
    private static let leading = set("i lets yes ok okay sure really actually permanently כן אוקיי אוקי")
    private static let question = regex(#"\?"#), commas = regex(#"\?|, |\n"#), rows = regex(#"[,\n]"#), lines = regex(#"\r\n|\n|\r"#)
    // Where one part of a text ends, as in "This can't be undone. Delete" or "2 items · Pay".
    private static let ends = regex(#"[?\n]|[,.:!;] | [·•|–—-] "#)
    private static let paid = set("pay שלם שלמי שלמו לשלם")
    // "Allow" is an ordinary word elsewhere, such as for cookies. In the settings it gives an app access.
    private static let granting = set("allow permit activate אישור לאשר לאפשר")
    // "Agree and pay with Google Pay" is a button at any length.
    private static let joined = set("pay buy order send")
    // Not "Resend", which sends an older message and not what is written now.
    private static let sending = set("send reply שלח שלחי שליחה לשלוח השב השבה")
    // "Send all" is more than the text that Halo reads to the user.
    private static let message = sending.union(belongs.subtracting(["all"])).union(set("message text reply chat prompt email mail now it הודעה את ההודעה תשובה עכשיו"))
    private static let neutral = set("compose composer chat conversation message messages msg text input entry prompt arrow up view container layout wrapper bar box ic img")

    // MARK: Money

    private static let coins = set("dollar dollars euro euros pound pounds shekel shekels rupee rupees pesos rubles zloty שח שקל שקלים דולר דולרים יורו אירו לירות")
    private static let sums = set("total subtotal amount סכום סהכ")
    // The ones that countries use now, as Android lists them. Old ones, such as BRB, PLZ and BAD, are words that people write.
    private static let codes = set("AED AFN ALL AMD AOA ARS AUD AWG AZN BAM BBD BDT BHD BIF BMD BND BOB BRL BSD BTN BWP BYN BZD CAD CDF CHF CLP CNY COP CRC CUP CVE CZK DJF DKK DOP DZD EGP ERN ETB EUR FJD FKP GBP GEL GHS GIP GMD GNF GTQ GYD HKD HNL HTG HUF IDR ILS "
        + "INR IQD IRR ISK JMD JOD JPY KES KGS KHR KMF KPW KRW KWD KYD KZT LAK LBP LKR LRD LSL LYD MAD MDL MGA MKD MMK MNT MOP MRU MUR MVR MWK MXN MYR MZN NAD NGN NIO NOK NPR NZD OMR PAB PEN PGK PHP PKR PLN PYG QAR RON RSD RUB RWF SAR SBD "
        + "SCR SDG SEK SGD SHP SLE SOS SRD SSP STN SVC SYP SZL THB TJS TMT TND TOP TRY TTD TWD TZS UAH UGX USD UYU UZS VES VND VUV WST XAF XCD XCG XOF XPF YER ZAR ZMW ZWG NIS")
    // Words and names too, so these only count in capitals and beside a number: "TRY 50", and not "try 5 times" or "See you at 5, Ron".
    private static let doubled = set("ALL TRY TOP CUP PEN BOB RON MAD COP SOS ANG GEL MOP BAM STD DEM CHE ESP SIT XXX")
    // Other ways to write one. They only count beside a number, and the short ones only in these letters.
    private static let local = set("Kč TL Ft Rp RM kr Kr KR Rs руб Ksh KSh lei 元 円 원")
    private static let spoken = set("yen lira peso zł kč")
    private static let pieces = regex(#"\p{L}+|\d+"#), marks = regex(#"["”״\p{Cf}]"#)
    // The country in "US$4.99", "R$ 4,99" and "4,99 $US". Only these, because "Pay$5" pays.
    private static let country = regex(#"\b(?:US|CA|C|AU|A|NZ|HK|SG|S|MX|R|NT|CN|JP)(?= ?\p{Sc})|(?<=\p{Sc} ?)(?:US|CA)\b"#)
    private static let period = set("a per month year week day mo yr monthly yearly weekly mois לחודש לשנה לשבוע בחודש בשנה בשבוע")
    private static let cents = regex(#"\d[\d,.\s]*[.,]\d{2}"#), date = regex(#"\d{1,2}\.\d{1,2}\.\d{2}"#), time = regex(#"(?:[01]?\d|2[0-3])\.[0-5]\d"#)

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
    /// The parts between matches, without empty ones. Swift counts a letter and its marks as one, and then a "?" with a mark on it is no "?".
    /// So the rules look at the single parts.
    private static func cut(_ text: String, _ at: NSRegularExpression) -> [String] {
        let all = Array(text.utf16)
        var out = [String](), from = 0
        func add(_ to: Int) {
            let part = String(decoding: all[from..<to], as: UTF16.self)
            if !blank(part) { out.append(part) }
        }
        for m in at.matches(in: text, range: NSRange(location: 0, length: all.count)) { add(m.range.location); from = m.range.location + m.range.length }
        add(all.count)
        return out
    }
    private static func regex(_ pattern: String) -> NSRegularExpression { try! NSRegularExpression(pattern: pattern) }
    private static func has(_ text: String, _ r: NSRegularExpression) -> Bool { r.firstMatch(in: text, range: NSRange(location: 0, length: text.utf16.count)) != nil }
    private static func whole(_ text: String, _ r: NSRegularExpression) -> Bool {
        let all = NSRange(location: 0, length: text.utf16.count)
        return r.firstMatch(in: text, range: all)?.range == all
    }
    private static func swap(_ text: String, _ r: NSRegularExpression, _ by: String) -> String {
        r.stringByReplacingMatches(in: text, range: NSRange(location: 0, length: text.utf16.count), withTemplate: by)
    }
    private static func found(_ text: String, _ r: NSRegularExpression) -> [String] {
        let all = Array(text.utf16)
        return r.matches(in: text, range: NSRange(location: 0, length: all.count)).map { String(decoding: all[$0.range.location..<$0.range.location + $0.range.length], as: UTF16.self) }
    }
    private static func blank(_ text: String) -> Bool { text.unicodeScalars.allSatisfy(space) }
    private static func trim(_ text: String) -> String {
        String(String.UnicodeScalarView(text.unicodeScalars.drop(while: space).reversed().drop(while: space).reversed()))
    }
    /// What Kotlin calls a space. Swift's own trimming also takes U+200B for one.
    private static func space(_ c: Unicode.Scalar) -> Bool { c.properties.isWhitespace && c != "\u{85}" || ("\u{1C}"..."\u{1F}").contains(c) }
    private static func amount(_ text: String) -> Bool { text.unicodeScalars.contains { digit($0) || coin($0) } }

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
        guard let first = all.first, sliding.contains(first), !has(label, page) else { return false }
        return of([label]) || all.contains { ["accept", "approve", "לאישור", "לאשר"].contains($0) }
    }

    /// Whether the name of a button gives away that it does something critical.
    /// A wrong match ends the request, and the user has to tap and say "go on". A miss presses the button. So a chat row that is taken for a button is
    /// fine, and no rule may let a button go to avoid that.
    static func of(_ label: String) -> Bool { of(label, anywhere: true) }

    /// A button with several texts can be a row of a list, where a word such as "pay" is part of what someone wrote. So each text has to begin with it.
    static func of(_ texts: [String]) -> Bool {
        if texts.count == 1 {
            // A chat can be one text: "Mom, Did you pay?, 09:14".
            // Cut at more signs, the first part can lose the word that counts in it.
            let some = cut(texts[0], commas), parts = cut(texts[0], ends)
            if some.count > 1, has(texts[0], ends), of(some) { return true }
            // "Are you sure? Delete" and "Haircut with Dana, Tap to book, 14:30" say it in one of their parts.
            if parts.count > 1, of(parts) { return true }
        }
        let line = texts.joined(separator: " ")
        // A price or a number beside the name doesn't make it a row.
        let named = texts.filter { !sum($0) }
        // "$4.99" alone buys it in many stores, also when the sign or "per month" is a text of its own.
        if price(line) { return true }
        // The name comes first, and "$9.99 per month" or "Visa 1234" after it. In a list the first text is who or what the row is about.
        if let first = named.first, of(first) { return true }
        if (named + [swap(line, rows, " ")]).contains(where: begins) || named.contains(where: pays) { return true }
        // With a price it is a button and no chat: "Subtotal ₪89" and then "Agree and pay".
        // "12.30" beside a chat is a time.
        return texts.contains { sum($0) && money($0) && !whole(trim($0), time) } && named.contains { of($0) || offers(words($0)) }
    }
    private static func offers(_ all: [String]) -> Bool {
        guard let first = all.first, offering.contains(first) || all.prefix(2) == ["sign", "up"] else { return false }
        return all.count <= 2 || !casual.contains(all[0] + " " + all[1]) || all[2] == "now" || offering.contains(all[2])
    }
    /// Whether this is an amount and nothing else.
    private static func sum(_ text: String) -> Bool {
        let number = text.unicodeScalars.contains(where: digit)
        var all = found(swap(text, country, ""), pieces).filter(startsWithLetter)
        if all.prefix(2).map({ $0.lowercased() }) == ["order", "total"] { all.removeFirst() }
        return all.allSatisfy { amounts.contains($0.lowercased()) || number && period.contains($0.lowercased()) || currency($0) && (number || codes.contains($0)) }
    }
    private static func startsWithLetter(_ piece: String) -> Bool { piece.unicodeScalars.first.map { letter($0) && $0.value <= 0xFFFF } ?? false }

    /// Whether `text` begins with something critical, also after a question or an opening.
    private static func begins(_ text: String) -> Bool {
        func any(_ between: NSRegularExpression) -> Bool {
            let parts = cut(text, between)
            return parts.count > 1 && parts.contains(where: begins)
        }
        if any(question) || of(text, anywhere: false) { return true }
        var all = words(text.replacingOccurrences(of: "&", with: " and "))
        if all.count > 1, all[0] == "i", opening.contains(all[1]) { all.removeFirst() }
        guard let first = all.first else { return any(ends) }
        // "Yes, order now" or "Permanently delete", and not "Yes, call me".
        // All at once, because a page can repeat such a word thousands of times.
        let slider = sliding.contains(first)
        let rest = Array(all.drop { leading.contains($0) || slider && (sliding.contains($0) || ways.contains($0)) })
        if rest.count < all.count {
            if slider || first == "i" || first == "lets", any(ends) { return true }
            return !rest.isEmpty && !(rest.count > 1 && rest[1] == "me") && begins(rest.joined(separator: " "))
        }
        // "I agree, pay now".
        if any(ends) { return true }
        // "Proceed to secure checkout".
        if all.count <= longest, all.contains("checkout"), !asking.contains(first) { return true }
        guard opening.contains(first) else { return false }
        return all.indices.prefix(2 * longest).dropFirst().contains { i in
            let rest = all[i...], next = and(all[i])
            // "Go and buy milk" is what someone wrote.
            if all[i - 1] == "to" || all[i - 1] == "and" && first != "go", joined.contains(all[i]) || of(rest.joined(separator: " "), anywhere: false) { return true }
            return next != all[i] && of(([next] + rest.dropFirst()).joined(separator: " "), anywhere: false)
        }
    }
    /// "Check and pay by card" is a button wherever it stands. "Go and pay rent" can be either, so that is the user's.
    private static func pays(_ text: String) -> Bool {
        let all = words(text.replacingOccurrences(of: "&", with: " and "))
        guard let first = all.first, !asking.contains(first) else { return false }
        return all.indices.dropFirst().contains { i in
            let word = and(all[i])
            // "בריא ושלם" is "safe and sound".
            return all[i - 1] == "and" && paid.contains(all[i]) || word != all[i] && paid.contains(word) && !["בריא", "בריאה"].contains(all[i - 1])
        }
    }

    /// Whether a button in the phone's settings lets an app do more.
    static func grants(_ label: String) -> Bool { words(label).first.map(granting.contains) ?? false }

    /// "ושלם" is "and pay".
    private static func and(_ word: String) -> String {
        guard word.unicodeScalars.first == "ו" else { return word }
        let rest = String(String.UnicodeScalarView(word.unicodeScalars.dropFirst()))
        return verbs.contains(rest) || loose[rest] != nil ? rest : word
    }

    /// "Agree & pay" is "agree and pay", and "Complete & order" is close to "complete order".
    private static func of(_ label: String, anywhere: Bool) -> Bool {
        judge(label.replacingOccurrences(of: "&", with: " and "), anywhere)
            || label.unicodeScalars.contains("&") && judge(label.replacingOccurrences(of: "&", with: " "), anywhere)
    }
    private static func judge(_ label: String, _ anywhere: Bool) -> Bool {
        // An amount says nothing about what the button does.
        let all = words(label).filter(lettered).map(and)
        guard let front = all.first else { return false }
        // "Slide to pay" pays.
        let slider = sliding.contains(front)
        // "Yes, delete" deletes, and in a row of a list "Yes, call me" is what someone wrote.
        let bare = Array(all.drop { $0 == "yes" || $0 == "כן" }), words: [String]
        if slider { words = Array(all.dropFirst().drop(while: ways.contains)) }
        else if all.count > 1, touching.contains(front) { words = Array(all.dropFirst().drop(while: fillers.contains)) }
        else { words = anywhere || bare.first.map(plain.contains) ?? false || bare.count == 1 && loose[bare[0]] != nil ? bare : all }
        guard let first = words.first else { return false }
        let second = words.count > 1 ? words[1] : "", third = words.count > 2 ? words[2] : ""
        // "Log out & delete my account" says two things.
        let short = words.lazy.filter { $0 != "and" }.prefix(longest + 1).count <= longest
        // "Place my order" is "place order".
        let start = words.prefix(2 * longest).enumerated().filter { $0.offset == 0 || !belongs.contains($0.element) && !between.contains($0.element) }
            .prefix(longest).map { known.contains($0.element) ? String($0.element.dropFirst()) : $0.element }
        let begin = start.joined(separator: " ")
        func opens(_ phrase: String) -> Bool { begin == phrase || begin.hasPrefix(phrase + " ") }
        func does(_ i: Int) -> Bool { loose[words[i]].map { i + 1 >= words.count || !$0.contains(words[i + 1]) } ?? false }
        let amount = amount(label), later = words.indices.dropFirst()
        // A message can begin with "Send me the photos", and a slider can't.
        if verbs.contains(first), !chatty.contains(first) || short || slider || amount || second == "money" { return true }
        if amount, offering.contains(first) || opens("sign up"), money(label) { return true }
        // It sends later, without another question.
        if first == "schedule", words.contains("message") || words.contains("messages") { return true }
        // "Set up automatic payments" and "Enable recurring payments", but not "View automatic payments".
        if !naming.contains(first), !asking.contains(first), first != "manage", first != "learn",
           words.indices.prefix(2 * longest).dropFirst().contains(where: { $0 + 1 < words.count && repeated.contains(words[$0]) && words[$0 - 1] != "about" && repeats.contains(words[$0 + 1]) }) { return true }
        if short, later.contains(where: { words[$0 - 1] == "הוראת" && words[$0] == "קבע" }) { return true }
        // "Sign", "Adopt and sign" and "Sign here", but not "Sign in".
        if short, signing.contains(words[words.count - 1]) && (words.count == 1 || words[words.count - 2] == "and") || alsoSigning.contains(words[words.count - 1])
            || first == "sign" && ["and", "here", "with", "transaction"].contains(second) { return true }
        // Not "Start live chat" and "Start Live Caption".
        if first == "start", second == "live", !["chat", "caption", "captions", "view"].contains(third) { return true }
        // "Drag to reorder" sorts a list.
        if anywhere, !slider, first == "reorder" { return true }
        if first == "reply", second == "all" || second == "everyone" || third == "all" || third == "everyone" { return true }
        if first == "clear", words.contains(where: talks.contains) { return true }
        if first == "leave" || first == "exit", short, words.contains(where: rooms.contains) { return true }
        // "Check out our menu" is something else.
        if begin == "check out" || begin.hasPrefix("check out ") && short && !looking.contains(third) { return true }
        if phrases.contains(where: opens), !titles.contains(where: opens) { return true }
        // "Cancel trip", "Make a transfer" and "Cancel premium subscription".
        if acting.contains(first), short || cancelling.contains(first) ? words.dropFirst().contains(where: thing) : start.count > 1 && things.contains(start[1]) { return true }
        // "Cancel" alone closes a question, and "Yes, cancel" answers one.
        if ["cancel", "בטל", "לבטל"].contains(first), front == "yes" || front == "כן" { return true }
        // A longer one is a headline, unless it goes on like a button: "Book a table for two at eight" or "Order now ₪89 and get it by tomorrow".
        if does(0), short || amount || always.contains(first) || belongs.contains(second) { return true }
        guard anywhere, !asking.contains(front) else { return false }
        if later.contains(where: { joined.contains(words[$0]) && words[$0 - 1] == "and" }) { return true }
        return short && (words.contains(where: verbs.contains) || later.contains { does($0) && !doubtful.contains(words[$0]) && !naming.contains(words[$0 - 1]) })
    }

    /// Whether this button sends what was written, and not "Send money". Halo asks before it presses one.
    static func writes(_ label: String) -> Bool {
        let all = words(label)
        guard let first = all.first else { return false }
        return sending.contains(first) && all.allSatisfy(message.contains) && !amount(label)
    }

    /// Whether `word` is a currency, also in small letters.
    private static func code(_ word: String) -> Bool { codes.contains(word.uppercased()) && !doubled.contains(word.uppercased()) }
    /// The same for every way to write one beside a number.
    private static func currency(_ word: String) -> Bool {
        code(word) || doubled.contains(word) || local.contains(word) || spoken.contains(word.lowercased()) || coins.contains(word.lowercased())
    }

    /// Whether `text` names an amount of money, also inside a sentence such as "You send $50". A page that shows one may send that, and not only a message.
    /// The currency can also stand beside the number in a text of its own.
    static func money(_ text: String) -> Bool {
        let plain = trim(swap(text, marks, ""))
        if plain.unicodeScalars.contains(where: coin) || code(plain) || coins.contains(plain.lowercased()) { return true }
        guard plain.unicodeScalars.contains(where: digit) else { return false }
        let all = found(plain, pieces)
        func number(_ i: Int) -> Bool { all.indices.contains(i) && all[i].unicodeScalars.first.map(digit) ?? false }
        // What stands right before or after a number.
        return all.contains { coins.contains($0.lowercased()) || sums.contains($0.lowercased()) }
            || all.indices.contains { (number($0 - 1) || number($0 + 1)) && currency(all[$0]) } || whole(plain, cents) && !whole(plain, date)
    }

    /// Whether `text` is a price and nothing else, such as "$4.99/month". "TOP 10" is a list.
    private static func price(_ text: String) -> Bool {
        let plain = swap(swap(text, marks, ""), country, "")
        guard plain.unicodeScalars.contains(where: digit) else { return false }
        let all = found(plain, pieces).filter { startsWithLetter($0) && !period.contains($0.lowercased()) }
        return all.allSatisfy { currency($0) && !doubled.contains($0) } && (!all.isEmpty || plain.unicodeScalars.contains(where: coin))
    }

    /// Whether one of the fields in `typed` holds only a number, which can be an amount.
    static func numbered(_ typed: String) -> Bool { cut(typed, lines).contains { $0.unicodeScalars.contains(where: digit) && !lettered($0) } }

    /// Whether what an app calls a button inside, such as "compose send", says no more than that it sends. Anything unknown, such as "send crypto", is the user's.
    static func hidden(_ name: String) -> Bool { words(name).allSatisfy { sending.contains($0) || neutral.contains($0) } }

    /// Whether this is the whole name of the button that sends a message in a chat. "Send money" and "Send $" are not.
    static func sends(_ label: String) -> Bool { ["send", "שלח", "שליחה", "לשלוח"].contains(trim(label).lowercased()) }
}
