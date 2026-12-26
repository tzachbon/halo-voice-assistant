import Foundation

/// Whether spoken words are only a yes or only a no to Halo's question. Anything with more in it, such as "yes, but say seven",
/// is a new request. Port of `Consent.agrees` and `Consent.refuses` on Android, for sending.
// ponytail: a yes that names someone, as in "send it to Dana", counts as a new request, so Halo asks once more.
enum YesNo {
    private static let yes = "yes|yeah|yep|yup|sure|ok|okay|of course|absolutely|definitely|go ahead(?: and)?|(?:i )?(?:approve|approved|confirm|agree)|כן|בטח|ברור|אוקיי|אוקי|בסדר|סבבה|יאללה|קדימה|(?:אני )?(?:מאשר|מאשרת|מסכים|מסכימה)"
    private static let end = "(?:that ?s |thats )?(?:correct|right|exactly)|נכון|בדיוק"
    private static let act = "do (?:it|that)|go for it|send(?: (?:it|that|her|him|them|the message|the text))?|(?:text|message) (?:her|him|them)|(?:תשלח|תשלחי|שלח|שלחי|לשלוח)(?: (?:את זה|את ההודעה|לה|לו|להם))?"
    private static let polite = "please|thanks|thank you|now|right now|בבקשה|תודה רבה|תודה|עכשיו"
    private static let agreement = try! NSRegularExpression(pattern: "^(?:(?:please|בבקשה) )?(?:(?:\(yes)) )*(?:\(end)|(?:\(yes)|\(act))(?: (?:\(polite)))*)$")
    private static let no: Set<String> = ["no", "nope", "not", "dont", "don", "never", "nevermind", "forget", "stop", "cancel", "wait",
        "לא", "אל", "עזוב", "עזבי", "תעזוב", "תעזבי", "תשכח", "תשכחי", "עצור", "עצרי", "רגע", "בטל", "בטלי", "תבטל", "תבטלי"]
    private static let extra: Set<String> = ["please", "thanks", "thank", "you", "it", "that", "this", "mind", "t", "now", "do", "her", "him", "them", "yes", "yeah", "ok", "okay", "actually",
        "בבקשה", "תודה", "את", "זה", "עכשיו", "לה", "לו", "להם", "כן", "רבה", "send", "text", "message", "תשלח", "תשלחי", "לשלוח"]

    /// Nil when it is neither.
    static func answer(_ speech: String) -> Bool? {
        let words = ButtonWords.words(speech), line = words.joined(separator: " ")
        if words.contains(where: no.contains) { return words.allSatisfy { no.contains($0) || extra.contains($0) } ? false : nil }
        return agreement.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)) == nil ? nil : true
    }
}
