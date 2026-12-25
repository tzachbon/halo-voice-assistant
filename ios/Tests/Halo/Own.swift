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
        print("Passed the rules for the user's own server, memory and workflows")
    }
}
