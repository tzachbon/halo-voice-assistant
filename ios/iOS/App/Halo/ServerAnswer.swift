import Foundation

/// One answer of an OpenAI-compatible server, put together from the lines it
/// sends. Servers differ in the details, and a step must never get lost, run
/// twice or mix with another.
struct ServerAnswer {
    struct Step: Equatable {
        var id = "", name = "", arguments = ""
        /// All of its arguments have arrived.
        var whole: Bool { arguments.hasSuffix("}") && (try? JSONSerialization.jsonObject(with: Data(arguments.utf8))) is [String: Any] }
    }
    /// The server's status, or nil for an answer with nothing in it.
    struct Trouble: Error, Equatable { let status: Int? }

    private(set) var text = "", thoughts = "", steps = [Step]()
    /// It reached the limit before it was done.
    private(set) var cut = false
    /// The server said that this is all.
    private(set) var ended = false
    /// Which step a server means with its number. Some leave the number out or begin at 1.
    private var places = [Int: Int]()
    /// What isn't part of a stream, from a server that sends one whole answer.
    private var loose = ""
    var isEmpty: Bool { steps.isEmpty && text.allSatisfy(\.isWhitespace) }

    mutating func take(_ line: String) throws {
        guard line.hasPrefix("data:") else {
            if ![":", "event:", "id:", "retry:"].contains(where: line.hasPrefix), loose.utf8.count < 1_048_576 { loose += line + "\n" }
            return
        }
        let data = line.dropFirst(5).trimmingCharacters(in: .whitespaces)
        if data == "[DONE]" { ended = true; return }
        guard let event = try? JSONSerialization.jsonObject(with: Data(data.utf8)) as? [String: Any] else { return }
        try read(event)
    }
    /// After the last line.
    mutating func finish() throws {
        guard isEmpty, !ended, let whole = try? JSONSerialization.jsonObject(with: Data(loose.utf8)) as? [String: Any] else { return }
        try read(whole)
    }

    private mutating func read(_ event: [String: Any]) throws {
        if let error = event["error"], !(error is NSNull) {
            let code = (error as? [String: Any])?["code"], status = code as? Int ?? (code as? String).flatMap(Int.init) ?? 500
            throw Trouble(status: (400...599).contains(status) ? status : 500)
        }
        guard let choice = (event["choices"] as? [[String: Any]])?.first else { return }
        let part = choice["delta"] as? [String: Any] ?? choice["message"] as? [String: Any] ?? [:]
        // Why it will not do something is an answer too.
        text += part["content"] as? String ?? part["refusal"] as? String ?? ""
        thoughts += part["reasoning_content"] as? String ?? ""
        for call in part["tool_calls"] as? [[String: Any]] ?? [] { add(call) }
        if let reason = choice["finish_reason"] as? String {
            ended = true
            if reason == "length" { cut = true }
        }
    }
    private mutating func add(_ call: [String: Any]) {
        let number = call["index"] as? Int, id = call["id"] as? String ?? ""
        let function = call["function"] as? [String: Any], name = function?["name"] as? String ?? ""
        var place = number == nil ? steps.indices.last : places[number!]
        if let at = place {
            let known = steps[at]
            // A name with another ID is another step. Without IDs, a name after a whole step is one too,
            // unless it is only repeated with an empty end.
            let more = (function?["arguments"] as? String)?.allSatisfy(\.isWhitespace) == false || function?["arguments"] is [String: Any]
            if !name.isEmpty, !id.isEmpty && !known.id.isEmpty && id != known.id || id.isEmpty && known.whole && (number == nil || more) { place = nil }
        }
        if place == nil {
            guard steps.count < 64 else { return }
            steps.append(Step())
            place = steps.count - 1
        }
        let at = place!
        if let number { places[number] = at }
        if steps[at].id.isEmpty { steps[at].id = id }
        // Some repeat the name with every piece.
        if steps[at].name != name { steps[at].name += name }
        if let arguments = function?["arguments"] as? String { steps[at].arguments += arguments }
        else if let object = function?["arguments"] as? [String: Any], let data = try? JSONSerialization.data(withJSONObject: object) {
            steps[at].arguments += String(decoding: data, as: UTF8.self)
        }
    }

    /// What goes into the conversation: the answer, then one result for each of
    /// its steps. A strict server refuses every later request without that.
    /// `results` has fewer than there are steps when the answer broke off.
    func messages(_ results: [String], made: inout Int) -> [[String: Any]] {
        var used = Set<String>(), ids = [String]()
        for step in steps {
            var id = step.id
            if id.isEmpty || !used.insert(id).inserted { made += 1; id = "halo_\(made)" }
            ids.append(id)
        }
        var answer: [String: Any] = ["role": "assistant", "content": text.trimmingCharacters(in: .whitespacesAndNewlines), "tool_calls": steps.indices.map { i in
            // Some servers refuse every later request that repeats broken arguments.
            ["id": ids[i], "type": "function", "function": ["name": steps[i].name, "arguments": steps[i].whole ? steps[i].arguments : "{}"]] as [String: Any]
        }]
        // Some thinking models refuse the next request without it.
        if !thoughts.isEmpty { answer["reasoning_content"] = thoughts }
        return [answer] + steps.indices.map { i in
            ["role": "tool", "tool_call_id": ids[i], "content": i < results.count ? results[i] : "failed. Not done, because the answer broke off. Look at the new screen first."]
        }
    }
    /// Old requests go first. The request that is being worked on always stays,
    /// and a result never goes without its step.
    static func trimmed(_ history: [[String: Any]], to most: Int = 90) -> [[String: Any]] {
        func role(_ message: [String: Any]?) -> String? { message?["role"] as? String }
        guard history.count > most, let request = history.lastIndex(where: { role($0) == "user" }) else { return history }
        var rest = Array(history.suffix(most))
        if request < history.count - most {
            while role(rest.first) == "tool" { rest.removeFirst() }
            return [history[request]] + rest
        }
        while let first = rest.first, role(first) != "user" { rest.removeFirst() }
        return rest
    }
}
