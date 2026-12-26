import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// The real RouterCall with a scripted server, made-up speech and a made-up phone.
// These take the place of Apple's parts and the network.
final class CGImage: Sendable {}
struct FoldPose { let folds = false }
@MainActor final class PhoneCapture {
    var latestFrame: CGImage? = CGImage(), lastFrameAt = LinkBox.clock, pose: FoldPose?
}
enum LinkBox { static var clock: Double { ProcessInfo.processInfo.systemUptime } }
enum ScreenFrame { static func hasContrast(_ image: CGImage) -> Bool { true } }
enum ScreenPatch {
    static func change(_ old: CGImage, _ new: CGImage, x: Double, y: Double) -> Double? { 0 }
    static func outline(_ image: CGImage) -> [UInt8] { [1] }
    static func differs(_ old: [UInt8], _ new: [UInt8]) -> Bool { old != new }
    static func photo(_ image: CGImage, tall: Int) -> (data: Data, width: Int, height: Int)? { (Data([1]), 100, 200) }
}
enum SpeechChoice { static var aloud = false }
enum SessionStep { case failed, success, review }
final class GlideAccount {}
struct GlideError: Error { let message: String; static func account(_ message: String) -> Self { Self(message: message) } }
struct FlightFault: Error, Equatable {
    let message: String
    static func session(_ message: String) -> Self { Self(message: message) }
    static func service(_ message: String, by: String = "") -> Self { Self(message: message) }
    static func account(_ message: String, at: String = "") -> Self { Self(message: message) }
    func traced(_ note: String) -> Self { self }
}
enum ServerKey { static func read(_ kind: OwnServer.Kind) -> String { "" } }
final class StayPut: NSObject, URLSessionTaskDelegate {}
final class LiveVoice: VoiceInput, @unchecked Sendable {
    init(rate: Int) {}
    var send: ((Data) -> Void)?, enabled = false, lastLoud = 0.0, deliveredFrames: UInt = 0, droppedFrames: UInt = 0
    func pushPCM(_ pcm: Data) {}
    func stop() {}
}
@MainActor final class PhoneEars {
    struct Words { let text: String; let final: Bool; let finished: Double; let began: Double }
    static var now: PhoneEars?
    let words = AsyncThrowingStream<Words, Error>.makeStream()
    var heard: AsyncThrowingStream<Words, Error> { words.stream }
    let mayRetry = true
    init(loud: @escaping () -> Double) { Self.now = self }
    func start() async throws {}
    nonisolated func send(_ sound: Data) {}
    func close() { words.continuation.finish() }
}
@MainActor enum ServerLink {
    /// Each request takes the next answer: the lines of a stream, or a status.
    enum Answer { case lines([String]), status(Int) }
    static var script = [Answer](), requests = [[String: Any]]()
    nonisolated static func request(_ address: String, _ path: String, key: String, body: [String: Any]? = nil, timeout: Double = 8) throws -> URLRequest {
        guard let body else { throw URLError(.badURL) }
        var request = URLRequest(url: URL(string: address + path)!)
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return request
    }
    static func answer(_ request: URLRequest, by http: URLSession, each: (ServerAnswer) -> Void) async throws -> ServerAnswer {
        requests.append(try JSONSerialization.jsonObject(with: request.httpBody!) as! [String: Any])
        guard !script.isEmpty else { try await Task.sleep(for: .seconds(60)); throw URLError(.timedOut) }
        switch script.removeFirst() {
        case .status(let status): throw ServerAnswer.Trouble(status: status)
        case .lines(let lines):
            var answer = ServerAnswer()
            for line in lines { try answer.take(line); each(answer) }
            try answer.finish()
            each(answer)
            return answer
        }
    }
}

@main @MainActor enum CallChecks {
    static func step(_ name: String, _ arguments: String, id: String) -> ServerLink.Answer {
        let call: [String: Any] = ["index": 0, "id": id, "function": ["name": name, "arguments": arguments]]
        let event = try! JSONSerialization.data(withJSONObject: ["choices": [["delta": ["tool_calls": [call]], "finish_reason": "tool_calls"]]])
        return .lines(["data: " + String(decoding: event, as: UTF8.self), "data: [DONE]"])
    }
    static func text(_ words: String, end: String = "stop") -> ServerLink.Answer {
        .lines(["data: {\"choices\":[{\"delta\":{\"content\":\"\(words)\"},\"finish_reason\":\"\(end)\"}]}", "data: [DONE]"])
    }
    static func until(_ what: String, _ done: () -> Bool) async {
        let limit = LinkBox.clock + 15
        while !done() {
            precondition(LinkBox.clock < limit, "Never happened: \(what)")
            try? await Task.sleep(for: .milliseconds(5))
        }
    }
    /// What the model reads about a step in its next request.
    static func result(_ id: String, in request: [String: Any]) -> String {
        let messages = request["messages"] as! [[String: Any]]
        let asked = messages.contains { ($0["tool_calls"] as? [[String: Any]] ?? []).contains { $0["id"] as? String == id } }
        let results = messages.filter { $0["tool_call_id"] as? String == id }
        precondition(asked && results.count == 1, "\(id) needs one step and one result")
        return results[0]["content"] as! String
    }

    @MainActor final class Session {
        let call: RouterCall, capture = PhoneCapture()
        var said = [String](), sent = [Gesture](), faults = [FlightFault?](), asks = [OwnerAsk](), closed = 0
        /// How long the phone needs for a step, and what is in front of it meanwhile.
        var slow = 0.0
        /// How long Halo's check takes before a step leaves, one after the other
        var checks = [Double]()
        /// What Halo's check says about the next steps, and what the model called them
        var stops = [String?](), flags = [Bool]()
        var line: Task<Error?, Never>!
        init(_ script: [ServerLink.Answer], connected: @escaping () throws -> Void = {}) async {
            ServerLink.script = script
            ServerLink.requests = []
            call = RouterCall(server: OwnServer(address: "https://example.com/v1", model: "m"))
            call.valid = { true }
            call.clear = { true }
            // As FlightLive does it: the step is on its way, and only then it notices that the request is over.
            call.perform = { [unowned self] gesture in
                flags.append(call.flagged)
                if !stops.isEmpty, let why = stops.removeFirst() { throw TouchStop(why: why) }
                if !checks.isEmpty { try? await Task.sleep(for: .seconds(checks.removeFirst())); try Task.checkCancellation() }
                sent.append(gesture)
                call.issuedAt = LinkBox.clock
                if slow > 0 { try? await Task.sleep(for: .seconds(slow)) }
                try Task.checkCancellation()
                return true
            }
            call.onAnswer = { [unowned self] in said.append($0) }
            call.onError = { [unowned self] in faults.append($0) }
            call.onAsk = { [unowned self] in asks.append($0); return true }
            call.onAsked = { [unowned self] _ in closed += 1 }
            var open = false
            call.onConnected = { try connected(); open = true }
            line = Task { [call, capture] in do { try await call.connect(account: GlideAccount(), capture: capture, earlier: nil); return nil } catch { return error } }
            for _ in 0..<200 where !open { try? await Task.sleep(for: .milliseconds(5)) }
            capture.lastFrameAt = LinkBox.clock
        }
        func hear(_ words: String, began: Double = LinkBox.clock) { PhoneEars.now!.words.continuation.yield(.init(text: words, final: true, finished: 1, began: began)) }
        func stop() async { call.close(); _ = await line.value }
    }

    static func main() async {
        // A step, then the answer.
        var test = await Session([step("type_text", #"{"text":"hello"}"#, id: "a"), step("reply", #"{"text":"Done."}"#, id: "b")])
        test.hear("Write hello")
        await until("an answer") { test.said == ["Done."] }
        precondition(test.sent == [.text("hello")] && result("a", in: ServerLink.requests[1]).hasPrefix("ok."))
        await test.stop()

        // The user speaks while a step is on its way. It's not reported as if it never happened.
        for (name, arguments) in [("tap", #"{"x":50,"y":50}"#), ("type_text", #"{"text":"hello"}"#), ("open_app", #"{"name":"Notes"}"#)] {
            test = await Session([step(name, arguments, id: "a"), text("OK")])
            test.slow = 0.3
            test.hear("Do the first thing")
            await until("the step") { test.sent.count == 1 }
            test.hear("And then the second")
            await until("the next answer") { test.said == ["OK"] }
            let note = result("a", in: ServerLink.requests.last!)
            precondition(note.contains("may have happened"), "\(name): \(note)")
            precondition(test.sent.count == 1)
            await test.stop()
        }

        // The second tap was still being checked, so it surely didn't happen.
        test = await Session([step("tap", #"{"x":50,"y":50,"then":[{"x":50,"y":90}]}"#, id: "a"), text("OK")])
        test.checks = [0, 0.4]
        test.hear("Tap both")
        await until("the first tap") { test.sent.count == 1 }
        try? await Task.sleep(for: .milliseconds(100))
        test.hear("Never mind that one")
        await until("the next answer") { test.said == ["OK"] }
        precondition(test.sent.count == 1 && !result("a", in: ServerLink.requests.last!).contains("may have happened"), result("a", in: ServerLink.requests.last!))
        await test.stop()

        // A question answered in words is neither a yes nor a no.
        test = await Session([step("confirm", #"{"question":"Send it?"}"#, id: "a"), text("OK")])
        test.hear("Send it to Sam")
        await until("a question") { test.asks.count == 1 }
        test.hear("Yes, but change the time")
        await until("the next answer") { test.said == ["OK"] }
        precondition(result("a", in: ServerLink.requests.last!).contains("answered in words") && test.closed == 1)
        await test.stop()

        // What Halo's check stops goes back to the model with the reason, and the session goes on.
        test = await Session([step("tap", #"{"x":50,"y":50,"critical":true}"#, id: "a"), step("tap", #"{"x":50,"y":90}"#, id: "b"), text("OK")])
        test.stops = ["“Pay now” is the user's to press"]
        test.hear("Buy the shoes")
        await until("the answer") { test.said == ["OK"] }
        precondition(result("a", in: ServerLink.requests[1]) == "failed. Halo did not do it: “Pay now” is the user's to press.", result("a", in: ServerLink.requests[1]))
        precondition(test.sent.count == 1 && test.flags == [true, false] && test.faults.isEmpty)
        await test.stop()

        // A plain yes or no in words answers the question that is open.
        // Too early for an answer: these words began before anyone could know the question.
        test = await Session([step("confirm", #"{"question":"Share it?"}"#, id: "a"), text("OK")])
        test.hear("Share it with Sam")
        await until("a question") { test.asks.count == 1 }
        test.hear("OK")
        try? await Task.sleep(for: .milliseconds(200))
        precondition(test.closed == 0, "Words from before the question were a yes")
        // Nor is a yes while something else plays. A no always counts.
        try? await Task.sleep(for: .milliseconds(1000))
        test.call.noisy = { true }
        test.hear("Yes")
        await until("a word about it") { test.said.count == 1 }
        precondition(test.closed == 0 && test.said[0].contains("Allow"))
        test.hear("No")
        await until("the next answer") { test.said.last == "OK" }
        precondition(result("a", in: ServerLink.requests.last!).contains("says no"))
        await test.stop()

        for (words, note) in [("Yes, send it", "allows it"), ("No, don't", "says no")] {
            test = await Session([step("confirm", #"{"question":"Share it?"}"#, id: "a"), text("OK")])
            test.hear("Share it with Sam")
            await until("a question") { test.asks.count == 1 }
            try? await Task.sleep(for: .milliseconds(1100))
            test.hear(words)
            await until("the next answer") { test.said == ["OK"] }
            precondition(result("a", in: ServerLink.requests.last!).contains(note), words)
            await test.stop()
        }
        // The message that Halo reads out can be "Yes". That is not the user's yes.
        SpeechChoice.aloud = true
        test = await Session([step("confirm", #"{"question":"Send this: Yes"}"#, id: "a"), text("OK")])
        var reading = true
        test.call.talking = { reading }
        test.hear("Answer Sam")
        await until("a question") { test.asks.count == 1 }
        try? await Task.sleep(for: .milliseconds(200))
        test.hear("Yes")
        reading = false
        try? await Task.sleep(for: .milliseconds(300))
        precondition(test.closed == 0 && ServerLink.requests.count == 1, "Halo said yes to itself")
        try? await Task.sleep(for: .milliseconds(200))
        test.hear("Yes")
        await until("the next answer") { test.said == ["OK"] }
        precondition(result("a", in: ServerLink.requests.last!).contains("allows it"))
        await test.stop()
        SpeechChoice.aloud = false

        // Halo's own voice, with its last word heard wrong, doesn't close its question.
        SpeechChoice.aloud = true
        test = await Session([step("confirm", #"{"question":"Send the message to Sam Levy?"}"#, id: "a"), text("OK")])
        var speaking = true
        test.call.talking = { speaking }
        test.hear("Send it to Sam")
        await until("a question") { test.asks.count == 1 }
        try? await Task.sleep(for: .milliseconds(200))
        speaking = false
        (test.call.voice as! LiveVoice).lastLoud = LinkBox.clock
        test.hear("Is this OK? Send the message to Sam Levi", began: LinkBox.clock - 0.1)
        try? await Task.sleep(for: .milliseconds(200))
        precondition(test.closed == 0 && ServerLink.requests.count == 1, "Halo answered itself")
        test.call.answer(test.asks[0].id, true)
        await until("the next answer") { test.said == ["OK"] }
        precondition(result("a", in: ServerLink.requests.last!).contains("allows it"))
        await test.stop()
        SpeechChoice.aloud = false

        // Thoughts cut by the limit are asked again without it, and never read out.
        test = await Session([text("<think>The user wants", end: "length"), text("It's nine.")])
        test.hear("What time is it")
        await until("the real answer") { !test.said.isEmpty }
        precondition(test.said == ["It's nine."] && ServerLink.requests[0]["max_tokens"] != nil && ServerLink.requests[1]["max_tokens"] == nil)
        await test.stop()

        // Nothing in the answer ends the request. The session goes on.
        test = await Session([text(""), text(""), text("Hi.")])
        test.hear("Hm hm hm")
        await until("a word about it") { test.said.count == 1 }
        test.hear("Hello there")
        await until("the next answer") { test.said.last == "Hi." }
        precondition(test.faults.isEmpty)
        await test.stop()

        // A refused key ends it with the reason.
        test = await Session([.status(401)])
        test.hear("Hello there")
        await until("a fault") { test.faults.count == 1 }
        precondition(test.faults[0]!.message.contains("API key") && !test.call.mayRejoin)
        await test.stop()

        // After Stop nothing starts anymore.
        test = await Session([.lines([]), step("tap", #"{"x":50,"y":50}"#, id: "a")])
        test.hear("Tap it")
        test.call.close()
        try? await Task.sleep(for: .milliseconds(300))
        precondition(test.sent.isEmpty && ServerLink.requests.isEmpty, "Something ran after Stop")

        // What went wrong at the start is the reason, and not that it can't listen.
        test = await Session([], connected: { throw FlightFault.session("No Home Screen") })
        var reason: Error?
        Task { [test] in reason = await test.line.value }
        await until("the end") { reason != nil }
        precondition((reason as? FlightFault)?.message == "No Home Screen")

        // Listening that fails is started again, also when Apple calls it a cancellation.
        test = await Session([text("Hi.")])
        let first = PhoneEars.now!
        first.words.continuation.finish(throwing: CancellationError())
        await until("new ears") { PhoneEars.now !== first }
        try? await Task.sleep(for: .milliseconds(50))
        test.hear("Hello there")
        await until("an answer after that") { test.said == ["Hi."] }
        await test.stop()
        print("Passed whole requests: steps, interruptions, questions, its own voice, bad answers and Stop")
    }
}
