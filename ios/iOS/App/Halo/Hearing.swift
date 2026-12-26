import Foundation

/// Puts one spoken sentence together from Apple's results. Each is about a part
/// of the sound, in seconds, and takes the place of earlier ones about the same
/// part. Apple doesn't repeat a part that turned out right.
struct Sentence {
    private var parts = [(start: Double, end: Double, text: String, sure: Bool)]()
    /// Until where the sound was given away already.
    private var given = 0.0
    var text: String { parts.map(\.text).joined() }
    var end: Double { parts.last?.end ?? given }
    var sure: Bool { parts.allSatisfy(\.sure) }

    /// False for a late result about something that was given away.
    mutating func take(_ text: String, sure: Bool, from start: Double, to end: Double) -> Bool {
        guard start >= given - 0.001 else { return false }
        parts.removeAll { $0.start < end - 0.001 && start < $0.end - 0.001 || $0.start == start }
        parts.append((start, end, text, sure))
        parts.sort { $0.start < $1.start }
        return true
    }
    /// The words up to a moment. What comes after it is the next sentence.
    mutating func give(through limit: Double) -> String {
        let done = parts.filter { $0.start < limit }
        parts.removeAll { $0.start < limit }
        given = max(limit, done.last?.end ?? limit)
        return done.map(\.text).joined()
    }
}

/// Replies are read out loud, and the shared microphone hears them too.
struct Echo {
    private var replies = [(words: [String], at: Double)]()
    /// When Halo's voice was last heard.
    private var voiceAt = -1.0

    static func words(_ text: String) -> [String] { split(text).map { $0.lowercased() } }
    private static func split(_ text: String) -> [Substring] { text.split { !$0.isLetter && !$0.isNumber } }

    mutating func reply(_ text: String, at now: Double) { replies = replies.suffix(2) + [(Self.words(text), now)] }
    mutating func voice(at now: Double) { voiceAt = now }
    /// Whether words that began then can't be Halo's own. A message that is read out can be "Yes".
    func silent(since began: Double) -> Bool { began > voiceAt + 0.3 }
    /// Whether Halo has read the question that opened then. When its voice doesn't come at all, eight seconds are enough.
    func read(since opened: Double, at now: Double) -> Bool { voiceAt > opened || now > opened + 8 }

    /// What the user said, or nil when it was only Halo's own voice. `began` is
    /// when the first word was recognized, `loud` when the microphone last heard something. An answer often repeats the question's
    /// words, so after the voice has stopped nothing is an echo anymore.
    // ponytail: 0.3 s for a recognizer that lags behind. Measure it on an iPhone if echoes get through or quick answers get lost.
    func user(_ heard: String, began: Double, loud: Double) -> String? {
        let parts = Self.split(heard), words = parts.map { $0.lowercased() }
        for reply in replies where voiceAt > reply.at && began <= voiceAt + 0.3 {
            // One word is an echo only of a reply that says nothing else.
            if words.count < 2 { if words == reply.words { return nil }; continue }
            var left = reply.words, last = -1, same = 0
            for (i, word) in words.enumerated() { if let at = left.firstIndex(of: word) { left.remove(at: at); last = i; same += 1 } }
            // The reply is over and the user answered in the same breath. Without a sound after
            // Halo's voice, the rest is only its last word, heard wrong.
            if loud > voiceAt + 0.1, last < words.count - 1, same * 4 >= (last + 1) * 3, same * 4 >= reply.words.count * 3 { return String(heard[parts[last + 1].startIndex...]) }
            if same * 4 >= words.count * 3 { return nil }
        }
        return heard
    }
}
