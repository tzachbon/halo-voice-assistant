// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import CoreGraphics
import Foundation

/// A call without one live model. This iPhone turns the owner's voice into text,
/// and a vision model on their own server does the steps. Each step sees only the
/// newest screen, so an old one can't mislead it.
@MainActor final class RouterCall: PhoneCall {
    private let microphone = LiveVoice(rate: 16_000)
    var voice: any VoiceInput { microphone }
    private(set) var counters = [String: Int]()
    private(set) var errors = 0
    private(set) var mayRejoin = true
    private let server: OwnServer
    init(server: OwnServer) { self.server = server }
    /// What the user saved. Read once, so one session keeps to it.
    private let memory = HaloMemory.saved().briefing
    /// Set once the server refused the extra settings.
    private var plain = false
    private var made = 0

    var valid: (() -> Bool)?
    var clear: (() -> Bool)?
    var perform: ((Gesture) async throws -> Bool)?
    var onConnected: (() async throws -> Void)?
    var onAnswer: ((String) -> Void)?
    var onAsk: ((OwnerAsk) async -> Bool)?
    var onAsked: ((OwnerAsk) -> Void)?
    var onStep: ((SessionStep) -> Void)?
    var onFrame: (() -> Void)?
    var onError: ((FlightFault?) -> Void)?
    var onHangup: (() -> Void)?
    var onTrouble: ((String) -> Void)?

    private var key = ""
    private var capture: PhoneCapture?
    private var ears: PhoneEars?
    private var active = false
    private var now: Double { LinkBox.clock }
    var alive: Bool { active && valid?() == true }
    private let http: URLSession = {
        let setup = URLSessionConfiguration.ephemeral
        setup.timeoutIntervalForRequest = 30
        setup.httpMaximumConnectionsPerHost = 4
        return URLSession(configuration: setup, delegate: StayPut(), delegateQueue: nil)
    }()

    /// The app or screen in front, as FlightLive counts them.
    private var view: UInt64 = 0
    private var shown: (image: CGImage, view: UInt64, size: (Double, Double))?
    private var excused = false
    private var changedAt = 0.0, seenAt = 0.0, seen = [UInt8]()
    /// Tests with a slow camera wait longer.
    var slack = 1.0
    private var pump: Task<Void, Never>?
    private var line = CallLine()
    private var asked: (id: UUID, yes: Bool?)?

    /// Everything said and done, in words. Pictures are never kept.
    private(set) var history = [[String: Any]]()
    private var work: Task<Void, Never>?
    private var workedAt = 0.0, ignored = false, strikes = 0
    /// Speech that wasn't meant for it doesn't count.
    var busyAt: Double { work == nil ? workedAt : now }
    /// A request that started before the owner's pause was long enough to be sure.
    private var early: (words: String, gate: Gate)?
    private var quietAt = 0.0
    /// An app its owner named while still talking.
    private var ahead: (app: String, done: Task<Bool, Never>)?

    // MARK: Line

    func connect(account: GlideAccount, capture: PhoneCapture, earlier: String?) async throws {
        guard server.ready else { throw GlideError.account("Connect your server first.") }
        key = ServerKey.read(.answers)
        self.capture = capture
        history.removeAll { $0["role"] as? String == "system" }
        var greeted = false, failures = 0
        // Only listening needs a lasting line. If it drops, the work goes on.
        while true {
            let ears = PhoneEars(loud: { [microphone] in microphone.lastLoud })
            self.ears = ears
            do {
                try await ears.start()
                failures = 0
                microphone.send = { [weak ears] in ears?.send($0) }
                if !greeted {
                    greeted = true
                    active = true
                    warm()
                    pump = Task { [weak self] in
                        while !Task.isCancelled {
                            try? await Task.sleep(for: .milliseconds(20))
                            await self?.follow()
                        }
                    }
                    try await onConnected?()
                }
                for try await words in ears.heard {
                    guard active else { return }
                    listen(words)
                }
                // It ends without an error when it was closed or cancelled.
                try Task.checkCancellation()
                guard active else { return }
                throw URLError(.cannotDecodeContentData)
            } catch {
                ears.close()
                if !active, greeted { return }
                if error is CancellationError || error is GlideError { throw error }
                failures += 1
                errors += 1
                if let fault = error as? FlightFault {
                    if !greeted || failures > 4 { mayRejoin = ears.mayRetry; throw fault }
                } else if !greeted, failures > 1 { throw FlightFault.session("This iPhone couldn’t start turning your voice into text.").traced("\((error as NSError).domain) \((error as NSError).code)") }
                onTrouble?("ears \(failures)")
                try await Task.sleep(for: .milliseconds(200 * failures * failures))
            }
        }
    }

    func close() {
        active = false
        microphone.stop()
        pump?.cancel(); pump = nil
        work?.cancel(); work = nil
        early?.gate.shut(); early = nil
        ears?.close(); ears = nil
        capture = nil
        shown = nil
        http.invalidateAndCancel()
    }
    func resume(after previous: any PhoneCall) { history = (previous as? RouterCall)?.history ?? [] }

    // MARK: From FlightLive

    func arm() {
        guard alive else { return }
        microphone.enabled = true
    }
    func changeView(_ revision: UInt64, after time: Double) { view = revision }
    func fence() {}
    func say(_ text: String) -> Bool {
        let words = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard active, !words.isEmpty, words.utf8.count <= 4000 else { return false }
        quietAt = now
        begin(words, gate: Gate(open: true))
        return true
    }
    func answer(_ id: UUID, _ yes: Bool) {
        guard asked?.id == id, asked?.yes == nil else { return }
        asked?.yes = yes
    }

    // MARK: Listening

    private func listen(_ heard: PhoneEars.Words) {
        let words = heard.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard words.contains(where: { $0.isLetter || $0.isNumber }) else { return }
        if echoes(words) {
            if heard.final { counters["echo", default: 0] += 1; early?.gate.shut(); early = nil }
            return
        }
        if heard.final {
            defer { ahead = nil }
            counters["heard", default: 0] += 1
            quietAt = microphone.lastLoud
            if !quick.isEmpty, quick == Self.plain(words) {
                quick = ""
            } else if let early, Self.plain(early.words) == Self.plain(words) {
                self.early = nil
                line.moved()
                early.gate.pass()
            } else {
                quick = ""
                early?.gate.shut(); early = nil
                if !instantly(words) { line.moved(); begin(words, gate: Gate(open: true)) }
            }
        } else if work == nil || early != nil, Self.plain(early?.words ?? "") != Self.plain(words) {
            // Still talking: what was started for half a sentence is dropped.
            if let early { early.gate.shut(); self.early = nil; work?.cancel(); work = nil }
            if ahead == nil, work == nil, let app = PhoneMove.opening(words) { open(ahead: app) }
            guard heard.finished >= 0.55, quick != Self.plain(words) else { return }
            quietAt = microphone.lastLoud
            if instantly(words) { quick = Self.plain(words); return }
            let gate = Gate(open: false)
            early = (words, gate)
            begin(words, gate: gate, keep: true)
        }
    }
    /// Replies are read out loud, and the shared microphone hears them too.
    private var spoken = [(words: Set<String>, until: Double)]()
    private func echoes(_ heard: String) -> Bool {
        spoken.removeAll { $0.until < now }
        let words = Self.words(heard)
        guard words.count >= 2 else { return false }
        return spoken.contains { reply in words.filter(reply.words.contains).count * 4 >= words.count * 3 }
    }
    private static func words(_ text: String) -> [String] {
        text.lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init)
    }
    private static func plain(_ text: String) -> String { String(text.lowercased().filter { $0.isLetter || $0.isNumber }) }

    private func begin(_ words: String, gate: Gate, keep: Bool = false) {
        if !keep { early = nil }
        work?.cancel()
        let before = work
        work = Task { [weak self] in
            await before?.value
            guard !Task.isCancelled else { return }
            guard let self else { return }
            ignored = false
            await serve(words, gate: gate)
            if !Task.isCancelled, !ignored { workedAt = now }
            if !Task.isCancelled { work = nil }
        }
    }

    /// "In Safari, look up…" can open Safari before the sentence ends. Opening
    /// an app changes nothing, and a name that isn't an app does nothing.
    private func open(ahead app: String) {
        counters["ahead", default: 0] += 1
        ahead = (app, Task { [weak self] in
            await self?.deliver([.open(app)]) == true
        })
    }
    /// "Open Maps" or "go home" needs no model. Only a whole sentence counts,
    /// and not as the answer to a question.
    private func instantly(_ words: String) -> Bool {
        guard !line.waiting, let gesture = PhoneMove.instant(words) else { return false }
        counters["instant", default: 0] += 1
        work?.cancel()
        let before = work
        work = Task { [weak self] in
            await before?.value
            guard let self, !Task.isCancelled else { return }
            let ok = await deliver([gesture])
            if ok {
                history.append(["role": "user", "content": "The owner says: " + words + "\n(Halo already did that by itself.)"])
                history.append(["role": "assistant", "content": "OK."])
                onStep?(.success)
            } else if !Task.isCancelled { await serve(words, gate: Gate(open: true)) }
            if !Task.isCancelled { workedAt = now; work = nil }
        }
        return true
    }
    private var quick = ""

    // MARK: Working

    private struct Step { var id = ""; var name = ""; var arguments = ""; var done = false }
    private struct Outcome { let step: Step; let ok: Bool; let note: String }

    private func serve(_ words: String, gate: Gate) async {
        if quietAt == 0 { quietAt = now }
        var opened = ""
        if let ahead, await ahead.done.value { opened = "\n(You already opened \(ahead.app) while they were talking.)" }
        let request: [String: Any] = ["role": "user", "content": "The owner says: " + words + opened]
        var kept = false, finished = false
        defer {
            // A request the owner talked over is closed, so it isn't taken up again.
            if kept, !finished { history.append(["role": "assistant", "content": "I stopped there, because the owner said something new."]) }
        }
        func keep() { if !kept { kept = true; history.append(request) } }
        var talked = false
        var actedAt: Double?, restarts = 0
        for turn in 0..<50 {
            guard active, !Task.isCancelled else { return }
            // After one start-over the screen has to rest, or a long animation
            // would cost a request for every frame.
            if turn > 0 || now - changedAt < 0.13 { await settle(since: changedAt - 0.001, least: 0, most: restarts > 0 ? 1.5 : 0.5, rest: restarts > 0 ? 0.22 : 0.12) }
            guard let picture = await picture(after: actedAt) else { try? await Task.sleep(for: .milliseconds(100)); continue }
            var steps = [Step](), outcomes = [Outcome](), text = "", thoughts = ""
            var moved = 0.0, jumped = false, patience = 0.0, over = false
            func act(_ index: Int) async -> Bool {
                guard !steps[index].done else { return true }
                steps[index].done = true
                // Without an ID the result can't be matched, and some servers then refuse every later request.
                if steps[index].id.isEmpty { made += 1; steps[index].id = "halo_\(made)" }
                // Nothing touches the phone until the owner has really finished.
                guard await gate.wait(), active, !Task.isCancelled else { return false }
                keep()
                let step = steps[index]
                if outcomes.contains(where: { !$0.ok }) || jumped {
                    outcomes.append(Outcome(step: step, ok: false, note: "Not done yet. Look at the new screen first."))
                    return true
                }
                let result = await carryOut(step, words: words, first: index == 0, moved: &moved, jumped: &jumped, patience: &patience, over: &over)
                guard !Task.isCancelled else { return false }
                outcomes.append(result)
                return true
            }
            do {
                for try await piece in try ask(history + (kept ? [] : [request]) + [picture], watch: restarts == 0) {
                    if let words = piece.text { text += words }
                    thoughts += piece.thoughts ?? ""
                    for call in piece.calls {
                        while steps.count <= call.index { steps.append(Step()) }
                        // A new step means the one before is complete.
                        for index in 0..<call.index { guard await act(index) else { return } }
                        if let id = call.id, !id.isEmpty { steps[call.index].id = id }
                        steps[call.index].name += call.name ?? ""
                        steps[call.index].arguments += call.arguments ?? ""
                        if steps[call.index].arguments.hasSuffix("}"),
                           (try? JSONSerialization.jsonObject(with: Data(steps[call.index].arguments.utf8))) != nil {
                            guard await act(call.index) else { return }
                        }
                    }
                }
                for index in steps.indices { guard await act(index) else { return } }
            } catch is CancellationError { return } catch is Moved {
                // The screen went on changing after the picture. Nothing was done yet.
                restarts += 1
                counters["restarted", default: 0] += 1
                actedAt = nil
                continue
            } catch {
                guard active, !Task.isCancelled else { return }
                errors += 1
                strikes += 1
                counters["hands-failed", default: 0] += 1
                let refusal = error as? Refusal
                // Some models refuse the extra settings, or use the limit up before they answer.
                if let refusal, [400, 422].contains(refusal.status), !plain { plain = true; continue }
                onTrouble?("hands \(refusal?.status ?? (error as NSError).code)")
                // Worth asking again. A refused key or used-up credit isn't.
                if let refusal, [401, 402, 403, 404].contains(refusal.status) || strikes > 8 { mayRejoin = false; onError?(refusal.fault); return }
                try? await Task.sleep(for: .milliseconds(300))
                if steps.isEmpty { continue }
            }
            restarts = 0
            strikes = 0
            guard await gate.wait(), active, !Task.isCancelled else { return }
            keep()
            let said = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if steps.isEmpty {
                // Plain words are an answer too.
                history.append(["role": "assistant", "content": said.isEmpty ? "Done." : said])
                if !said.isEmpty, !talked { tell(said) }
                finished = true
                return
            }
            var answer: [String: Any] = ["role": "assistant", "content": said, "tool_calls": steps.map {
                // Some servers refuse every later request that repeats broken arguments.
                let valid = (try? JSONSerialization.jsonObject(with: Data($0.arguments.utf8))) != nil
                return ["id": $0.id, "type": "function", "function": ["name": $0.name, "arguments": valid ? $0.arguments : "{}"]] as [String: Any]
            }]
            // Some thinking models refuse the next request without it.
            if !thoughts.isEmpty { answer["reasoning_content"] = thoughts }
            history.append(answer)
            for outcome in outcomes {
                if outcome.step.name == "reply" { talked = true }
                history.append(["role": "tool", "tool_call_id": outcome.step.id, "content": (outcome.ok ? "ok. " : "failed. ") + outcome.note])
            }
            if history.count > 160 { trim() }
            // An answer ends the request. A word on the way, sent with other steps, doesn't.
            if over, moved == 0 { finished = true; return }
            if moved > 0 {
                onStep?(outcomes.allSatisfy(\.ok) ? .success : .failed)
                // The model needs about a second, and a screen that is still moving
                // starts it over. So ask early rather than wait for certainty.
                await settle(since: moved, least: jumped ? 0.3 : 0.12, most: jumped ? 2.2 : 1.2)
            }
            if patience > 0 { await change(within: patience) }
            actedAt = moved > 0 ? moved : nil
        }
        finished = true
        tell("That took too many steps, so I stopped.")
    }
    /// Old requests go first, and a result never without its step.
    private func trim() {
        var rest = Array(history.suffix(90))
        while let first = rest.first, first["role"] as? String != "user" { rest.removeFirst() }
        history = rest
    }
    private func tell(_ words: String) {
        line.said(words, question: words.hasSuffix("?"))
        if SpeechChoice.aloud {
            let said = Self.words(words)
            spoken.append((Set(said), now + 5 + 0.5 * Double(said.count)))
        }
        onAnswer?(String(words.prefix(2048)))
    }

    private func carryOut(_ step: Step, words: String, first: Bool, moved: inout Double, jumped: inout Bool, patience: inout Double, over: inout Bool) async -> Outcome {
        let known = ["tap", "press_and_hold", "scroll", "type_text", "open_app", "press", "drag", "wait", "reply", "confirm", "hang_up", "ignore"].contains(step.name)
        counters[known ? step.name : "other", default: 0] += 1
        func outcome(_ ok: Bool, _ note: String = "") -> Outcome { Outcome(step: step, ok: ok, note: note) }
        switch PhoneMove.read(step.name, step.arguments.isEmpty ? "{}" : step.arguments, size: server.pixels ? shown?.size ?? (1000, 1000) : (1000, 1000)) {
        case .refused(let why): return outcome(false, why)
        case .ignore: over = true; ignored = true; return outcome(true)
        case .reply(let text):
            tell(text)
            over = true
            return outcome(true, "The owner got it.")
        case .confirm(let question):
            return outcome(true, await consent(question) ? "The owner allows it." : "The owner says no. Don't do it.")
        case .hangUp(let quoted):
            if PhoneMove.farewell(quoted, heard: words), line.mayHangUp() { over = true; onHangup?(); return outcome(true) }
            return outcome(false, "The owner didn't ask to end the call.")
        case .look(let seconds): patience = seconds; return outcome(true)
        case .tap(let x, let y):
            if let why = outdated(x, y, first: first) { counters["moved", default: 0] += 1; return outcome(false, why) }
            moved = now
            return await deliver([.tap(x, y)]) ? outcome(true) : outcome(false, "The tap didn't arrive.")
        case .hold(let x, let y, let seconds):
            if let why = outdated(x, y, first: first) { counters["moved", default: 0] += 1; return outcome(false, why) }
            moved = now
            return await deliver([.hold(x, y, seconds)]) ? outcome(true) : outcome(false, "It didn't arrive.")
        case .taps(let points):
            for (index, point) in points.enumerated() {
                if let why = outdated(point.x, point.y, first: first && index == 0) {
                    counters["moved", default: 0] += 1
                    return outcome(false, index == 0 ? why : "Only the first \(index) taps were done. " + why)
                }
                moved = now
                guard await deliver([.tap(point.x, point.y)]) else { return outcome(false, "Only the first \(index) taps arrived.") }
            }
            return outcome(true)
        case .gestures(let gestures):
            var at = now
            if gestures.contains(where: \.navigation) { jumped = true }
            let ok = await deliver(gestures) { at = $0 }
            moved = at
            return ok ? outcome(true) : outcome(false, step.name == "open_app" ? "No app opened under that name. Try search." : "It didn't arrive.")
        }
    }

    private func deliver(_ gestures: [Gesture], each: (Double) -> Void = { _ in }) async -> Bool {
        for gesture in gestures {
            // Nothing was sent yet, so waiting for a repair is safe.
            if !gesture.navigation {
                let limit = now + 6
                while alive, clear?() == false, now < limit, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(60)) }
            }
            each(now)
            guard gesture.valid, alive, !Task.isCancelled, let perform else { return false }
            guard (try? await perform(gesture)) == true else { counters["undelivered", default: 0] += 1; return false }
        }
        return true
    }

    /// A tap was chosen on one picture. If that part of the screen looks
    /// different now, the tap would land on something else.
    private func outdated(_ x: Double, _ y: Double, first: Bool) -> String? {
        guard let shown, let current = capture?.latestFrame else { return "There is no picture of the screen yet." }
        if shown.view != view { return "Another app or page came to the front. Look at the new screen." }
        guard !excused, let change = ScreenPatch.change(shown.image, current, x: x, y: y) else { excused = false; return nil }
        // A pressed key lights up for a moment, so later taps allow for more.
        guard change > (first ? 34 : 70) else { return nil }
        // Something that keeps moving can't block the same tap twice.
        excused = true
        return "The screen changed there before the tap. Look at the new screen."
    }

    private func consent(_ question: String) async -> Bool {
        let request = OwnerAsk(["text": question])
        asked = (request.id, nil)
        defer { asked = nil; onAsked?(request) }
        guard await onAsk?(request) == true else { return false }
        let end = now + 90
        while asked?.yes == nil, now < end, active, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(40)) }
        return asked?.yes == true && active
    }

    // MARK: Screen

    private func follow() async {
        guard let capture, capture.lastFrameAt != seenAt, let image = capture.latestFrame else { return }
        let at = capture.lastFrameAt, before = seen
        seenAt = at
        let next = await Task.detached(priority: .userInitiated) { ScreenPatch.outline(image) }.value
        guard !next.isEmpty else { return }
        // The screen arrives, even while nobody asks for anything.
        onFrame?()
        // iOS draws a pulsing dot while the screen is shared, so a new frame alone says nothing.
        if ScreenPatch.differs(before, next) { changedAt = at; seen = next }
    }
    private func settle(since: Double, least: Double, most: Double, rest: Double = 0.12) async {
        while active, !Task.isCancelled {
            let spent = now - since
            if spent >= most * slack { return }
            // A frame from before the step says nothing about after it.
            let still = now - changedAt >= rest && seenAt > since
            // Nothing moved at all: it may only be slow to start.
            if spent >= least, still, changedAt >= since || spent >= least + 0.25 { return }
            try? await Task.sleep(for: .milliseconds(12))
        }
    }
    /// Waits for a loading page to show something new.
    private func change(within seconds: Double) async {
        let start = now
        while active, !Task.isCancelled, now - start < seconds {
            if changedAt > start { await settle(since: changedAt, least: 0.15, most: 1); return }
            try? await Task.sleep(for: .milliseconds(30))
        }
    }
    /// `step` is when the last step was sent, if the picture is to show its result.
    private func picture(after step: Double? = nil) async -> [String: Any]? {
        guard let capture, let image = capture.latestFrame, ScreenFrame.hasContrast(image) else { return nil }
        let view = view
        guard let photo = await Task.detached(priority: .userInitiated, operation: { ScreenPatch.photo(image, tall: 1024) }).value else { return nil }
        shown = (image, view, (Double(photo.width), Double(photo.height)))
        counters["pictures", default: 0] += 1
        return ["role": "user", "content": [
            ["type": "text", "text": (server.pixels ? "The screen now, \(photo.width) by \(photo.height) pixels" : "The screen now")
                + (step.map { changedAt < $0 } == true ? ". Nothing on it changed since your last step, so it may still be loading:" : ":")],
            ["type": "image_url", "image_url": ["url": "data:image/jpeg;base64," + photo.data.base64EncodedString()]],
        ] as [[String: Any]]]
    }

    // MARK: Model

    private struct Piece { struct Call { let index: Int; let id: String?; let name: String?; let arguments: String? }; var text: String?; var thoughts: String?; var calls = [Call]() }

    /// The screen changed after the picture, before the first step was chosen.
    private struct Moved: Error {}

    /// With `watch`, a screen that moves on ends this with `Moved`, so a new
    /// picture can go out at once instead of an answer to an old one.
    private func ask(_ messages: [[String: Any]], watch: Bool) throws -> AsyncThrowingStream<Piece, Error> {
        var request = try ServerLink.request(server.address, "/chat/completions", key: key,
                                             body: server.body(messages, plain: plain, folds: capture?.pose?.folds == true, memory: memory), timeout: 30)
        request.networkServiceType = .responsiveData
        let looked = seen, started = now, sent = request
        return AsyncThrowingStream { feed in
            var chosen = false
            let reader = Task { @MainActor [weak self] in
                do {
                    guard let (bytes, response) = try await self?.http.bytes(for: sent) else { feed.finish(); return }
                    let status = (response as? HTTPURLResponse)?.statusCode ?? 0
                    // What it says can repeat the request, so it is never kept.
                    guard status == 200 else { throw Refusal(status: status) }
                    for try await line in bytes.lines {
                        guard line.hasPrefix("data:"),
                              let event = (try? JSONSerialization.jsonObject(with: Data(line.dropFirst(5).utf8))) as? [String: Any] else { continue }
                        if let error = event["error"] as? [String: Any] { throw Refusal(status: error["code"] as? Int ?? 500) }
                        let choice = (event["choices"] as? [[String: Any]])?.first, delta = choice?["delta"] as? [String: Any]
                        var piece = Piece(text: delta?["content"] as? String, thoughts: delta?["reasoning_content"] as? String)
                        piece.calls = (delta?["tool_calls"] as? [[String: Any]] ?? []).filter { (0..<64).contains($0["index"] as? Int ?? 0) }.map {
                            let function = $0["function"] as? [String: Any]
                            return .init(index: $0["index"] as? Int ?? 0, id: $0["id"] as? String, name: function?["name"] as? String, arguments: function?["arguments"] as? String)
                        }
                        if !piece.calls.isEmpty || piece.text?.isEmpty == false { chosen = true }
                        // The limit went to its thoughts.
                        if choice?["finish_reason"] as? String == "length", !chosen, self?.plain == false { throw Refusal(status: 422) }
                        feed.yield(piece)
                    }
                    feed.finish()
                } catch { feed.finish(throwing: error) }
            }
            let guardian = Task { @MainActor [weak self] in
                while watch, !chosen, !Task.isCancelled, let self {
                    if changedAt > started - 0.05, now - changedAt >= 0.09, ScreenPatch.differs(looked, seen) { feed.finish(throwing: Moved()); return }
                    try? await Task.sleep(for: .milliseconds(25))
                }
            }
            feed.onTermination = { _ in reader.cancel(); guardian.cancel() }
        }
    }
    struct Refusal: Error {
        let status: Int
        var fault: FlightFault {
            switch status {
            case 401, 403: .account("Your server didn’t accept the API key.", at: "your server")
            case 402: .service("Your server says its credit has run out.", by: "your server")
            case 404: .service("Your server doesn’t know this address or model.", by: "your server")
            case 429: .service("Your server is busy, or its limit is reached.", by: "your server")
            default: FlightFault.service("Your server couldn’t do that step.", by: "your server").traced("HTTP \(status)")
            }
        }
    }
    /// Opens the connection before the first request needs it.
    private func warm() {
        guard let request = try? ServerLink.request(server.address, "/models", key: key) else { return }
        let http = http
        Task.detached { _ = try? await http.data(for: request) }
    }
}

/// Holds back the first step until its owner has really finished talking.
@MainActor final class Gate {
    private var state: Bool?
    private var waiting = [CheckedContinuation<Bool, Never>]()
    init(open: Bool) { state = open ? true : nil }
    func pass() { end(true) }
    func shut() { end(false) }
    private func end(_ value: Bool) {
        guard state == nil else { return }
        state = value
        waiting.forEach { $0.resume(returning: value) }
        waiting.removeAll()
    }
    func wait() async -> Bool {
        if let state { return state }
        return await withCheckedContinuation { waiting.append($0) }
    }
}
