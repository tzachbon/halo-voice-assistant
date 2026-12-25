import Foundation

/// The user's own server and what Halo remembers. No network.
@main enum OwnChecks {
    static func main() {
        func same<T: Equatable>(_ got: T, _ want: T, _ what: String) { precondition(got == want, "\(what): \(got)") }
        // The address, as in ServerChatTest.kt.
        same(OwnServer.clean(" https://example.com/v1/ "), "https://example.com/v1", "spaces")
        same(OwnServer.clean("https://example.com/v1/chat/completions"), "https://example.com/v1", "chat")
        same(OwnServer.clean("https://example.com/v1/audio/speech"), "https://example.com/v1", "speech")
        for bad in ["", "example.com/v1", "http://example.com/v1", "https://", "https://me:pw@example.com/v1", "https://example.com/v1?key=1", "https://example.com/#a", "file:///etc"] {
            same(OwnServer.clean(bad), nil, bad)
        }
        // A saved key stays with its server.
        precondition(OwnServer.same("https://example.com/v1", "https://EXAMPLE.com:443/other"))
        for other in ["https://example.org/v1", "https://example.com:8443/v1", "https://example.com.evil.org/v1", "", "https://"] {
            precondition(!OwnServer.same("https://example.com/v1", other), other)
        }
        precondition(!OwnServer.same("", ""))
        same(OwnServer.names(Data(#"{"data":[{"id":"b"},{"id":"a"},{"id":"b"},{"id":""},{}]}"#.utf8)), ["a", "b"], "models")
        same(OwnServer.names(Data("<html>".utf8)), nil, "no list")
        // Only sound in the format that was asked for is played.
        for good in ["audio/pcm", "audio/PCM; rate=24000", "application/octet-stream"] { precondition(OwnServer.isSound(good), good) }
        for bad in [nil, "", "text/html", "audio/mpeg", "audio/L16", "audio/pcm; rate=16000", "audio/pcm; channels=2"] { precondition(!OwnServer.isSound(bad), bad ?? "nil") }
        same(OwnServer.samples(Data([0, 0, 0, 0x80, 0xFF, 0x7F, 9])), [0, -1, Float(32_767) / 32_768], "samples")
        var server = OwnServer(address: "https://example.com/v1", model: "some-gpt-model")
        precondition(server.ready && server.chains && !server.speaks && !OwnServer().ready)
        server.voice = "a"
        precondition(server.speaks)
        server.on = false
        precondition(!server.speaks)
        precondition(server.options(plain: false)["max_tokens"] != nil && server.options(plain: true).keys.sorted() == ["model", "stream", "tool_choice"])

        // Memory
        var memory = HaloMemory()
        same(memory.briefing, "", "nothing saved")
        precondition(memory.write(name: "  Dana \n Levi ", lines: "Allergic to  peanuts\n\nAllergic to peanuts\nuses\u{200B} metric"))
        same(memory.name, "Dana Levi", "name")
        same(memory.notes, ["Allergic to peanuts", "uses metric"], "notes")
        precondition(!memory.write(name: "", lines: String(repeating: "a", count: HaloMemory.mostNotes) + "\nb") && memory.notes.count == 1)
        precondition(memory.write(name: "Dana", lines: "metric"))
        precondition(!memory.save(Workflow(title: " ", steps: "x")) && !memory.save(Workflow(title: "Lunch", steps: " \n")))
        var lunch = Workflow(title: "Lunch", steps: "Open the app")
        precondition(memory.save(lunch) && !memory.save(Workflow(title: "LUNCH", steps: "Other")))
        lunch.steps = "Open the other app"
        precondition(memory.save(lunch) && memory.workflows == [lunch])
        precondition(!memory.save(Workflow(title: "Long", steps: String(repeating: "a", count: HaloMemory.mostSteps))))
        for part in ["Dana", "- metric", "## Lunch\nOpen the other app"] { precondition(memory.briefing.contains(part), part) }
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("halo-\(UUID().uuidString)/memory.json")
        defer { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        same(HaloMemory.saved(in: file), HaloMemory(), "no file")
        precondition(memory.save(in: file) && HaloMemory.saved(in: file) == memory)
        // An older or newer version may have saved other fields. A file that can't be read is never replaced.
        try! Data(#"{"notes":["metric"]}"#.utf8).write(to: file)
        same(try! HaloMemory.load(from: file).notes, ["metric"], "a missing field")
        try! Data(#"{"notes":"#.utf8).write(to: file)
        precondition((try? HaloMemory.load(from: file)) == nil, "a broken file must not count as empty")
        same(try! JSONDecoder().decode(OwnServer.self, from: Data(#"{"address":"https://example.com","model":"m"}"#.utf8)), OwnServer(address: "https://example.com", model: "m"), "server")
        answers()
        print("Passed the rules for the user's own server, its answers, memory and workflows")
    }

    /// What real servers send, and what broken ones do.
    static func answers() {
        func read(_ lines: [String]) -> (ServerAnswer, ServerAnswer.Trouble?) {
            var answer = ServerAnswer()
            do { for line in lines { try answer.take(line) }; try answer.finish(); return (answer, nil) } catch { return (answer, error as? ServerAnswer.Trouble) }
        }
        func calls(_ json: String, end: String = "null") -> String { "data: {\"choices\":[{\"delta\":{\"tool_calls\":[\(json)]},\"finish_reason\":\(end)}]}" }
        func names(_ answer: ServerAnswer) -> [String] { answer.steps.map { $0.name + $0.arguments } }
        func check(_ got: [String], _ want: [String], _ what: String) { precondition(got == want, "\(what): \(got)") }
        let tap = #"tap{"x":1}"#, reply = #"reply{"text":"a"}"#

        // As OpenAI does it: the arguments come in pieces.
        var (answer, trouble) = read([
            calls(#"{"index":0,"id":"a","function":{"name":"tap","arguments":""}}"#), calls(#"{"index":0,"function":{"arguments":"{\"x\""}}"#),
            calls(#"{"index":0,"function":{"arguments":":1}"}}"#), calls(#"{"index":1,"id":"b","function":{"name":"reply","arguments":"{\"text\":\"a\"}"}}"#), "data: [DONE]"])
        check(names(answer), [tap, reply], "pieces")
        precondition(trouble == nil && answer.ended && answer.steps.map(\.id) == ["a", "b"])
        // Without numbers, with one number for all, and beginning at 1.
        for number in ["", #""index":0,"#] {
            answer = read([calls("{" + number + #""id":"a","function":{"name":"tap","arguments":"{\"x\":1}"}}"#), calls("{" + number + #""id":"b","function":{"name":"reply","arguments":"{\"text\":\"a\"}"}}"#)]).0
            check(names(answer), [tap, reply], "numbers: " + number)
        }
        answer = read([calls(#"{"index":1,"id":"a","function":{"name":"tap","arguments":"{\"x\":1}"}}"#), calls(#"{"index":2,"function":{"name":"reply","arguments":"{\"text\":\"a\"}"}}"#)]).0
        check(names(answer), [tap, reply], "beginning at 1")
        answer = read([calls(#"{"function":{"name":"tap","arguments":"{\"x\":1}"}}"#), calls(#"{"function":{"name":"reply","arguments":{"text":"a"}}}"#)]).0
        check(names(answer), [tap, reply], "no numbers and no IDs")
        // The name and a new ID with every piece.
        answer = read([calls(#"{"index":0,"id":"a","function":{"name":"tap","arguments":"{\"x\""}}"#), calls(#"{"index":0,"id":"z","function":{"arguments":":1}"}}"#)]).0
        check(names(answer), [tap], "changing IDs")
        // One whole answer, although a stream was asked for.
        answer = read(["{", #" "choices": [{"finish_reason": "stop", "message": {"content": "Hi", "tool_calls": [{"id": "a", "function": {"name": "tap", "arguments": "{\"x\":1}"}}]}}]"#, "}"]).0
        check([answer.text] + names(answer), ["Hi", tap], "not a stream")
        // Nothing in it, a refusal in words, and the limit.
        precondition(read(["data: [DONE]"]).0.isEmpty && read(["<html>"]).0.isEmpty && !read(["<html>"]).0.ended)
        answer = read([#"data: {"choices":[{"delta":{"refusal":"No."},"finish_reason":"length"}]}"#]).0
        precondition(answer.text == "No." && answer.cut)
        // An error in the middle keeps what came before.
        for (error, status) in [(#"{"code":429}"#, 429), (#"{"code":"400"}"#, 400), (#"{"code":"overloaded"}"#, 500), (#""busy""#, 500), (#"{"code":7}"#, 500)] {
            (answer, trouble) = read([calls(#"{"index":0,"id":"a","function":{"name":"tap","arguments":"{\"x\":1}"}}"#), "data: {\"error\":\(error)}"])
            precondition(trouble?.status == status && answer.steps.count == 1, error)
        }

        // Each step has exactly one result, also when the answer broke off, and no ID comes twice.
        var made = 0
        answer = read([calls(#"{"index":0,"id":"a","function":{"name":"tap","arguments":"{\"x\":1}"}}"#), calls(#"{"index":1,"id":"a","function":{"name":"type_text","arguments":"{\"text\":"}}"#), calls(#"{"index":2,"function":{"name":"reply","arguments":"{}"}}"#)]).0
        let sent = answer.messages(["ok. "], made: &made)
        let asked = (sent[0]["tool_calls"] as! [[String: Any]]).map { $0["id"] as! String }
        check(sent.dropFirst().map { $0["tool_call_id"] as! String }, asked, "results")
        precondition(asked.count == 3 && Set(asked).count == 3 && (sent[2]["content"] as! String).hasPrefix("failed."))
        check((sent[0]["tool_calls"] as! [[String: Any]]).map { ($0["function"] as! [String: Any])["arguments"] as! String }, [#"{"x":1}"#, "{}", "{}"], "broken arguments")

        // A long task keeps its request, and no result is left without its step.
        func message(_ role: String, _ i: Int) -> [String: Any] { ["role": role, "content": "\(i)"] }
        let long = [message("user", 0), message("assistant", 1), message("user", 2)] + (3..<200).map { message(($0 - 3) % 5 == 0 ? "assistant" : "tool", $0) }
        let rest = ServerAnswer.trimmed(long)
        precondition(rest[0]["content"] as? String == "2" && rest[1]["role"] as? String == "assistant" && rest.count <= 91)
        precondition(rest.last?["content"] as? String == "199" && ServerAnswer.trimmed(Array(long.prefix(50))).count == 50)
        let talk = (0..<200).map { message($0 % 2 == 0 ? "user" : "assistant", $0) }
        precondition(ServerAnswer.trimmed(talk).first?["role"] as? String == "user" && ServerAnswer.trimmed(talk).count == 90)
    }
}
